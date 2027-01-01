package com.example.spectrum

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.SurfaceHolder
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.abs

/**
 * One thread owns EGL, GL resources, audio capture and all animation state, so there are no
 * data races. Sleeps (no GL, no audio) while the wallpaper is not visible, as the original did.
 *
 * Battery & performance:
 *  - With music: renders up to the simulation rate (60 Hz) instead of drawing duplicate identical frames
 *    on 90/120/144 Hz displays; audio is still sampled every 20 ms (50 Hz).
 *  - Idle (<30 s quiet): 30 fps; resting (30 s–5 min quiet): 15 fps with audio capture released;
 *    sleeping (>5 min quiet): no drawing at all ([RestGovernor]).
 *  - Multi-step frames (30 fps / 15 fps) evaluate the idle ribbon wave once per rendered frame instead of
 *    computing throwaway intermediate sine waves.
 *  - Settings changes and audio playback restarts are event-driven (SharedPreferences listener +
 *    AudioPlaybackCallback) instead of constant polling.
 *  - A page change of the home screen wakes a resting/sleeping wallpaper for 3 s so the ribbon still turns.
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
    @Volatile private var settingsDirty = true
    @Volatile private var musicWakeRequested = false
    @Volatile private var surfaceW = 0
    @Volatile private var surfaceH = 0
    @Volatile private var surfaceDirty = true

    fun setVisible(v: Boolean) = lock.withLock { visible = v; cond.signalAll() }

    fun setSurfaceSize(width: Int, height: Int) {
        if (width == surfaceW && height == surfaceH) return
        surfaceW = width
        surfaceH = height
        surfaceDirty = true
        lock.withLock { cond.signalAll() }
    }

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
        val tuningPrefs = context.getSharedPreferences(TuningStore.FILE, Context.MODE_PRIVATE)
        val tuningListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            settingsDirty = true
            lock.withLock { cond.signalAll() }
        }
        tuningPrefs.registerOnSharedPreferenceChangeListener(tuningListener)
        try {
            egl = Egl(holder)
            renderer = SpectrumRenderer(context).also { it.init() }
            loop(egl, renderer)
        } catch (t: Throwable) {
            Log.e(TAG, "render thread stopped: ${t.message}", t)
        } finally {
            unregisterPlaybackCallback()
            tuningPrefs.unregisterOnSharedPreferenceChangeListener(tuningListener)
            capture?.release()
            try { renderer?.release() } catch (ignored: Throwable) {}
            egl?.release()
        }
    }

    private var capture: FftCapture? = null
    private var audioMgr: AudioManager? = null
    private var playbackCallback: AudioManager.AudioPlaybackCallback? = null
    private var callbackRegistered = false

    private fun registerPlaybackCallback() {
        if (callbackRegistered) return
        val am = audioMgr ?: return
        val cb = playbackCallback ?: object : AudioManager.AudioPlaybackCallback() {
            override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>) {
                if (am.isMusicActive) {
                    musicWakeRequested = true
                    lock.withLock { cond.signalAll() }
                }
            }
        }.also { playbackCallback = it }
        try {
            am.registerAudioPlaybackCallback(cb, Handler(Looper.getMainLooper()))
            callbackRegistered = true
        } catch (ignored: Throwable) {
            callbackRegistered = false
        }
    }

    private fun unregisterPlaybackCallback() {
        if (!callbackRegistered) return
        val am = audioMgr ?: return
        val cb = playbackCallback ?: return
        try { am.unregisterAudioPlaybackCallback(cb) } catch (ignored: Throwable) {}
        callbackRegistered = false
    }

    private fun captureSizeFor(auto: Boolean) = if (auto) Spectrum.AUTO_CAPTURE_SIZE else Spectrum.CAPTURE_SIZE

    private fun loop(egl: Egl, renderer: SpectrumRenderer) {
        var settings = TuningStore.read(context)
        var auto = settings.auto
        settingsDirty = false
        val autoAnalyzer = AutoAnalyzer(settings.tuning)
        val classicAnalyzer = SpectrumAnalyzer()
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
        var needsDraw = true
        var lastDrawNs = 0L
        val gov = RestGovernor()
        audioMgr = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        var captureOn = false
        var musicPollNs = 0L

        while (running) {
            lock.withLock {
                while (running && !visible) {
                    if (wasVisible) {
                        unregisterPlaybackCallback()
                        cap.release()
                        captureOn = false
                        wasVisible = false
                    }
                    cond.await()
                }
            }
            if (!running) break
            if (!wasVisible) {
                registerPlaybackCallback()
                cap.start()
                captureOn = true
                wasVisible = true
                gov.wake()
                lastNs = System.nanoTime()
                tickAcc = Spectrum.AUDIO_TICK_MS
                simAcc = Spectrum.SIM_STEP_MS
                needsDraw = true
            }

            val now = System.nanoTime()

            // Reload settings immediately only when SharedPreferences actually changed (no polling).
            if (settingsDirty) {
                settingsDirty = false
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

            // Power: the longer nothing plays, the less work is done (see RestGovernor).
            if (pokeRequested) { pokeRequested = false; gov.poke(); needsDraw = true }
            if (musicWakeRequested) {
                musicWakeRequested = false
                if (gov.shouldAskIfMusicPlays) { gov.wake(); needsDraw = true }
            }
            gov.update(dtMs / 1000.0, !idle)
            // Fallback poll (slower when AudioPlaybackCallback is active) in case an OEM skips callbacks.
            val pollIntervalNs = if (callbackRegistered) 2_000_000_000L else 500_000_000L
            if (gov.shouldAskIfMusicPlays && now - musicPollNs > pollIntervalNs) {
                musicPollNs = now
                if (audioMgr?.isMusicActive == true) { gov.wake(); needsDraw = true }
            }
            if (gov.captureWanted && !captureOn) {
                cap.start(); captureOn = true
            } else if (!gov.captureWanted && captureOn) {
                cap.release(); captureOn = false; idle = true
            }
            if (!gov.drawWanted) {
                // Asleep: no drawing (the last picture stays on screen); wake on music callback, poke, or timeout.
                val waitMs = if (callbackRegistered) 2000L else 500L
                awaitSignal(waitMs * 1_000_000L)
                lastNs = System.nanoTime()
                continue
            }

            // Audio tick, every 20 ms (50 Hz) like the original updateWave().
            var audioUpdated = false
            tickAcc += dtMs
            if (tickAcc >= Spectrum.AUDIO_TICK_MS) {
                tickAcc = if (tickAcc >= 2 * Spectrum.AUDIO_TICK_MS) 0f else tickAcc - Spectrum.AUDIO_TICK_MS
                val data = if (captureOn) cap.poll() else null
                if (data == null) {
                    if (!idle) { idle = true; audioUpdated = true }
                } else {
                    idle = false
                    val analyzer: SpectrumSource = if (auto) autoAnalyzer else classicAnalyzer
                    analyzer.onFft(data, data.size, cap.samplingRateHz)
                    analyzer.writeColumns(ribbon.top, ribbon.bottom)
                    audioUpdated = true
                }
                waveCounter++
            }

            // Fixed 60 Hz animation steps, independent of the display refresh rate.
            simAcc += dtMs
            var steps = 0
            while (simAcc >= Spectrum.SIM_STEP_MS && steps < MAX_STEPS) {
                simAcc -= Spectrum.SIM_STEP_MS
                steps++
            }
            if (steps == MAX_STEPS) simAcc = 0f

            val prevRot = rotation
            if (steps > 0) {
                ribbon.stepBatch(steps, idle, waveCounter)
                if (rotation != targetRotation) {
                    val keep = Math.pow(0.75, steps.toDouble()).toFloat()
                    rotation = targetRotation + (rotation - targetRotation) * keep
                    if (abs(targetRotation - rotation) < 0.001f) rotation = targetRotation
                }
            }
            val rotChanged = rotation != prevRot
            val simChanged = steps > 0 && (idle || ribbon.isFadingIn)
            if (surfaceDirty) { surfaceDirty = false; needsDraw = true }
            if (audioUpdated || simChanged || rotChanged) needsDraw = true

            val limit = gov.fpsLimit(if (idle) 30 else 0)
            // Nothing new to display yet (e.g., extra vsyncs on 60/90/120/144 Hz displays between 50 Hz audio ticks
            // or 60 Hz sim steps): sleep precisely until the next event that can change the picture.
            if (!needsDraw) {
                val nextTickNs = ((Spectrum.AUDIO_TICK_MS - tickAcc).coerceAtLeast(0.2f) * 1_000_000f).toLong()
                val simMatters = idle || ribbon.isFadingIn || rotation != targetRotation
                val eventWaitNs = if (simMatters) {
                    val nextSimNs = ((Spectrum.SIM_STEP_MS - simAcc).coerceAtLeast(0.2f) * 1_000_000f).toLong()
                    minOf(nextSimNs, nextTickNs)
                } else nextTickNs
                val waitNs = if (limit > 0) {
                    val frameWait = (1_000_000_000L / limit) - (System.nanoTime() - lastDrawNs)
                    maxOf(eventWaitNs, frameWait)
                } else eventWaitNs
                if (waitNs > 150_000L) awaitSignal(waitNs - 100_000L)
                continue
            }

            var w = surfaceW
            var h = surfaceH
            if (w <= 0 || h <= 0) {
                val size = egl.size()
                w = size[0]
                h = size[1]
            }
            if (w > 0 && h > 0) {
                renderer.draw(ribbon.top, ribbon.bottom, rotation, w, h)
                needsDraw = false
                lastDrawNs = System.nanoTime()
            }
            if (!egl.swap()) break   // surface lost: stop, the service recreates the thread

            // Idle: 30 fps, resting: 15 fps (see RestGovernor). Active skips duplicate frames above via needsDraw.
            if (limit > 0) {
                val remainingNs = 1_000_000_000L / limit - (System.nanoTime() - now)
                if (remainingNs > 2_000_000L) {
                    awaitSignal(remainingNs - 1_000_000L)
                }
            }
        }
    }

    /** Interruptible wait so hide, shutdown, page-scroll poke, settings, or music start wake immediately. */
    private fun awaitSignal(nanos: Long) {
        if (nanos <= 0L) return
        lock.withLock {
            if (running && visible && !pokeRequested && !musicWakeRequested && !settingsDirty && !surfaceDirty) {
                try { cond.awaitNanos(nanos) } catch (ignored: InterruptedException) {}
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
