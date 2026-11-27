package com.example.spectrum

import android.content.Context
import android.media.AudioManager
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.util.Log
import android.view.SurfaceHolder
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * One thread owns EGL, GL resources, audio capture and all animation state, so there are no
 * data races. Sleeps (no GL, no audio) while the wallpaper is not visible, as the original did.
 *
 * Battery: with music the look and the frame rate are exactly as before (every screen refresh). While nothing plays
 * the idle ribbon is drawn at 30 fps (its animation is slow, the 60 Hz simulation steps are simply taken two at a
 * time), after 30 s of quiet at 15 fps with the audio capture released, and after 5 min not at all until Android says
 * music plays again ([RestGovernor]). A page change of the home screen wakes it for 3 seconds so the ribbon still turns.
 */
class RenderThread(
    private val context: Context,
    private val holder: SurfaceHolder
) : Thread("SpectrumRender") {

    private val lock = ReentrantLock()
    private val cond = lock.newCondition()
    @Volatile private var running = true
    @Volatile private var visible = false
    @Volatile private var targetRotation = 0f
    @Volatile private var pokeRequested = false

    fun setVisible(v: Boolean) = lock.withLock { visible = v; cond.signalAll() }
    fun setRotation(deg: Float) {
        if (deg == targetRotation) return
        targetRotation = deg
        pokeRequested = true                       // wake a resting or sleeping wallpaper so the ribbon turns
        lock.withLock { cond.signalAll() }
    }

    fun shutdown() {
        lock.withLock { running = false; cond.signalAll() }
        try { join(2000) } catch (ignored: InterruptedException) {}
    }

    override fun run() {
        var egl: Egl? = null
        var renderer: SpectrumRenderer? = null
        try {
            egl = Egl(holder)
            renderer = SpectrumRenderer(context).also { it.init() }
            loop(egl, renderer)
        } catch (t: Throwable) {
            Log.e(TAG, "render thread stopped: ${t.message}", t)
        } finally {
            capture?.release()
            try { renderer?.release() } catch (ignored: Throwable) {}
            egl?.release()
        }
    }

    private var capture: FftCapture? = null

    private fun captureSizeFor(auto: Boolean) = if (auto) Spectrum.AUTO_CAPTURE_SIZE else Spectrum.CAPTURE_SIZE

    private fun loop(egl: Egl, renderer: SpectrumRenderer) {
        var settings = TuningStore.read(context)
        var auto = settings.auto
        val autoAnalyzer = AutoAnalyzer(settings.tuning)
        val classicAnalyzer = SpectrumAnalyzer()
        var settingsCheckNs = System.nanoTime()
        val ribbon = RibbonState()
        var idle = true
        var waveCounter = 0
        var wasVisible = false
        var cap = FftCapture(context, captureSizeFor(auto))
        capture = cap
        var rotation = targetRotation
        var lastNs = System.nanoTime()
        var tickAcc = Spectrum.AUDIO_TICK_MS
        var simAcc = 0f
        val gov = RestGovernor()
        val audioMgr = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        var captureOn = false
        var musicPollNs = 0L

        while (running) {
            lock.withLock {
                while (running && !visible) {
                    if (wasVisible) { cap.release(); captureOn = false; wasVisible = false }
                    cond.await()
                }
            }
            if (!running) break
            if (!wasVisible) {
                cap.start()
                captureOn = true
                wasVisible = true
                gov.wake()
                lastNs = System.nanoTime()
                tickAcc = Spectrum.AUDIO_TICK_MS
            }

            val now = System.nanoTime()

            // Pick up changes from the settings screen twice a second (mode, sliders).
            if (now - settingsCheckNs > 500_000_000L) {
                settingsCheckNs = now
                val fresh = TuningStore.read(context)
                if (fresh.auto != auto) {
                    auto = fresh.auto
                    cap.release()
                    cap = FftCapture(context, captureSizeFor(auto))   // classic needs 512, auto 1024
                    capture = cap
                    if (captureOn) cap.start()
                }
                if (fresh != settings) { settings = fresh; autoAnalyzer.setTuning(fresh.tuning) }
            }
            val dtMs = ((now - lastNs) / 1_000_000f).coerceIn(0f, 100f)
            lastNs = now

            // power: the longer nothing plays, the less work is done (see RestGovernor)
            if (pokeRequested) { pokeRequested = false; gov.poke() }
            gov.update(dtMs / 1000.0, !idle)
            if (gov.shouldAskIfMusicPlays && now - musicPollNs > 500_000_000L) {
                musicPollNs = now
                if (audioMgr?.isMusicActive == true) gov.wake()      // music started: listen again, full rate
            }
            if (gov.captureWanted && !captureOn) {
                cap.start(); captureOn = true
            } else if (!gov.captureWanted && captureOn) {
                cap.release(); captureOn = false; idle = true
            }
            if (!gov.drawWanted) {
                // asleep: no drawing (the last picture stays on screen), look every half second whether music plays
                lock.withLock { if (running && visible && !pokeRequested) cond.await(500, TimeUnit.MILLISECONDS) }
                lastNs = System.nanoTime()
                continue
            }

            // Audio tick, every 20 ms (50 Hz) like the original updateWave().
            tickAcc += dtMs
            if (tickAcc >= Spectrum.AUDIO_TICK_MS) {
                tickAcc = if (tickAcc >= 2 * Spectrum.AUDIO_TICK_MS) 0f else tickAcc - Spectrum.AUDIO_TICK_MS
                val data = if (captureOn) cap.poll() else null
                if (data == null) {
                    idle = true
                } else {
                    idle = false
                    val analyzer: SpectrumSource = if (auto) autoAnalyzer else classicAnalyzer
                    analyzer.onFft(data, data.size, cap.samplingRateHz)
                    analyzer.writeColumns(ribbon.top, ribbon.bottom)
                }
                waveCounter++
            }

            // Fixed 60 Hz animation steps, independent of the display refresh rate (fix).
            simAcc += dtMs
            var steps = 0
            while (simAcc >= Spectrum.SIM_STEP_MS && steps < MAX_STEPS) {
                ribbon.step(idle, waveCounter)
                rotation += (targetRotation - rotation) * 0.25f
                simAcc -= Spectrum.SIM_STEP_MS
                steps++
            }
            if (steps == MAX_STEPS) simAcc = 0f

            val size = egl.size()
            if (size[0] > 0 && size[1] > 0) {
                renderer.draw(ribbon.top, ribbon.bottom, rotation, size[0], size[1])
            }
            if (!egl.swap()) break   // surface lost: stop, the service recreates the thread

            // with music: every screen refresh as before. Idle: 30 fps, resting: 15 fps (see RestGovernor)
            val limit = gov.fpsLimit(if (idle) 30 else 0)
            if (limit > 0) {
                val remainingNs = 1_000_000_000L / limit - (System.nanoTime() - now)
                if (remainingNs > 2_000_000L) {
                    try { sleep((remainingNs - 1_000_000L) / 1_000_000L) } catch (ignored: InterruptedException) {}
                }
            }
        }
    }

    private class Egl(holder: SurfaceHolder) {
        private val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        private val context: EGLContext
        private val surface: EGLSurface
        private val dims = IntArray(1)

        init {
            val version = IntArray(2)
            check(EGL14.eglInitialize(display, version, 0, version, 1)) { "eglInitialize failed" }
            val attribs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val num = IntArray(1)
            check(EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, num, 0) && num[0] > 0) {
                "no EGL config"
            }
            val config = configs[0]
            context = EGL14.eglCreateContext(
                display, config, EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0
            )
            surface = EGL14.eglCreateWindowSurface(
                display, config, holder.surface, intArrayOf(EGL14.EGL_NONE), 0
            )
            check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "eglMakeCurrent failed" }
            EGL14.eglSwapInterval(display, 1)
        }

        private val out = IntArray(2)
        fun size(): IntArray {
            EGL14.eglQuerySurface(display, surface, EGL14.EGL_WIDTH, dims, 0); out[0] = dims[0]
            EGL14.eglQuerySurface(display, surface, EGL14.EGL_HEIGHT, dims, 0); out[1] = dims[0]
            return out
        }

        fun swap(): Boolean = EGL14.eglSwapBuffers(display, surface)

        fun release() {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, context)
            EGL14.eglReleaseThread()
        }
    }

    private companion object {
        const val TAG = "SpectrumRender"
        /** Most 60 Hz simulation steps taken in one frame (4 at 15 fps would be exactly enough, so a little spare). */
        const val MAX_STEPS = 7
    }
}
