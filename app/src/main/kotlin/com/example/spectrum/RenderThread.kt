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
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import android.view.Surface
import android.view.SurfaceHolder
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.abs
import kotlin.math.exp

/**
 * Single-owner render thread for the minimalist Spektrem wallpaper.
 *
 * Owns EGL, [SpectrumRenderer], [SpectrumEngine], and audio capture:
 *  - Uses 16-bit PCM from [PlaybackCaptureHub] when enabled, seamlessly falling back to 8-bit
 *    [FftCapture] (`Visualizer(0)`) otherwise.
 *  - Paced by hardware vsync (`eglSwapInterval(1)` with 60 Hz frame-rate hint on API 30+) during
 *    active music, steady 30 fps during idle/resting, and sleeps after 5 min quiet ([RestGovernor]).
 *  - Settings changes and audio playback restarts are event-driven (SharedPreferences listener +
 *    AudioPlaybackCallback) instead of constant polling.
 */
class RenderThread(
    private val context: Context,
    private val holder: SurfaceHolder,
) : Thread("SpectrumRender") {

    private val lock = ReentrantLock()
    private val cond = lock.newCondition()
    @Volatile private var running = true
    @Volatile private var visible = false
    @Volatile private var scrollOffset = 0f
    @Volatile private var scrollOffsetStep = 0f
    @Volatile private var pokeRequested = false
    @Volatile private var settingsDirty = true
    @Volatile private var musicWakeRequested = false
    @Volatile private var surfaceW = 0
    @Volatile private var surfaceH = 0

    fun setVisible(v: Boolean) = lock.withLock { visible = v; cond.signalAll() }

    fun setSurfaceSize(width: Int, height: Int) {
        if (width == surfaceW && height == surfaceH) return
        surfaceW = width
        surfaceH = height
        lock.withLock { cond.signalAll() }
    }

    fun setScrollOffset(xOffset: Float, xOffsetStep: Float = 0f) {
        val clamped = xOffset.coerceIn(0f, 1f)
        val step = xOffsetStep.coerceAtLeast(0f)
        if (clamped == scrollOffset && step == scrollOffsetStep) return
        scrollOffset = clamped
        scrollOffsetStep = step
        pokeRequested = true
        lock.withLock { cond.signalAll() }
    }

    fun shutdown() {
        lock.withLock { running = false; cond.signalAll() }
        try { join(2000) } catch (_: InterruptedException) {}
    }

    override fun run() {
        try { Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY) } catch (_: Throwable) {}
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
            applySurfaceFrameRate(0f)
            renderer = SpectrumRenderer().also { it.init() }
            loop(egl, renderer)
        } catch (t: Throwable) {
            Log.e(TAG, "render thread stopped: ${t.message}", t)
        } finally {
            unregisterPlaybackCallback()
            tuningPrefs.unregisterOnSharedPreferenceChangeListener(tuningListener)
            stopAudioPoller()
            try { renderer?.release() } catch (_: Throwable) {}
            egl?.release()
        }
    }

    private var audioPoller: AsyncFftPoller? = null
    private var audioMgr: AudioManager? = null
    private var playbackCallback: AudioManager.AudioPlaybackCallback? = null
    private var callbackRegistered = false

    private fun startAudioPoller() {
        if (audioPoller != null) return
        audioPoller = AsyncFftPoller(context, audioMgr).also { it.start() }
    }

    private fun stopAudioPoller() {
        audioPoller?.shutdown()
        audioPoller = null
    }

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
        callbackRegistered = try {
            am.registerAudioPlaybackCallback(cb, Handler(Looper.getMainLooper()))
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun unregisterPlaybackCallback() {
        if (!callbackRegistered) return
        val am = audioMgr ?: return
        val cb = playbackCallback ?: return
        try { am.unregisterAudioPlaybackCallback(cb) } catch (_: Throwable) {}
        callbackRegistered = false
    }

    private var currentFrameRate = -1f

    /**
     * Uses `FRAME_RATE_COMPATIBILITY_DEFAULT` so 90/120 Hz LTPO phones never suffer refresh-rate
     * mode-switch stutter when touching/scrolling the launcher (0f = native display refresh rate).
     */
    private fun applySurfaceFrameRate(fps: Float) {
        if (Build.VERSION.SDK_INT < 30 || fps == currentFrameRate) return
        try {
            val s = holder.surface
            if (s != null && s.isValid) {
                s.setFrameRate(fps, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)
                currentFrameRate = fps
            }
        } catch (_: Throwable) {}
    }

    private fun loop(egl: Egl, renderer: SpectrumRenderer) {
        val initialConfig = TuningStore.read(context)
        val state = RenderLoopState(initialConfig)
        val engine = SpectrumEngine(initialConfig)
        val pcmBuf = FloatArray(Spectrum.CAPTURE_SIZE)
        audioMgr = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        registerPlaybackCallback()

        var rotationDeg = Transform.rotationFor(scrollOffset, scrollOffsetStep, initialConfig.scrollTilt)
        var lastNs = 0L
        var smoothDt = 1.0 / 60.0
        var audioPollNs = 0L
        var wasVisible = false

        while (running) {
            if (!visible) {
                if (wasVisible) {
                    stopAudioPoller()
                    state.onHidden()
                    wasVisible = false
                }
                lock.withLock { while (running && !visible) cond.await() }
                continue
            }

            if (!wasVisible) {
                val pcmOnResume = PlaybackCaptureHub.active
                state.onShown(pcmActive = pcmOnResume)
                engine.resetToModernIdle()
                if (!pcmOnResume) {
                    startAudioPoller()
                }
                wasVisible = true
                lastNs = System.nanoTime()
                smoothDt = 1.0 / 60.0
                audioPollNs = 0L
                applySurfaceFrameRate(0f)
            }

            val now = System.nanoTime()
            val rawDt = ((now - lastNs) / 1_000_000_000.0).coerceIn(0.001, 0.05)
            lastNs = now
            // Lightly filter swap-to-swap jitter so flowing idle waves advance at a silky constant speed.
            smoothDt = if (abs(rawDt - smoothDt) > 0.015) rawDt else smoothDt + (rawDt - smoothDt) * 0.25
            val dtSec = smoothDt

            val poked = pokeRequested
            if (poked) pokeRequested = false
            val musicWoke = musicWakeRequested
            if (musicWoke) musicWakeRequested = false
            val freshConfig = if (settingsDirty) {
                settingsDirty = false
                TuningStore.read(context)
            } else null

            val pcmActive = PlaybackCaptureHub.active
            val step = state.step(
                nowNs = now,
                dtSec = dtSec,
                pokeRequested = poked,
                musicWakeRequested = musicWoke,
                freshConfig = freshConfig,
                pcmActive = pcmActive,
                callbackRegistered = callbackRegistered,
                isMusicActive = { PlaybackCaptureHub.active || (audioMgr?.isMusicActive == true) },
            )

            if (step.configChanged) {
                engine.setConfig(state.config)
            }
            if (step.releaseCapture) {
                stopAudioPoller()
            } else if (step.startCapture) {
                startAudioPoller()
            }

            // Sleep (0% GPU) after 5 min quiet until music starts, user scrolls, or settings change.
            if (!step.drawWanted) {
                waitNs(if (callbackRegistered) 1_000_000_000L else 500_000_000L)
                continue
            }

            // Ingest latest audio snapshot at ~50 Hz with ZERO Binder IPC on the GL render thread.
            if (state.captureOn && (audioPollNs == 0L || now - audioPollNs >= AUDIO_INTERVAL_NS)) {
                audioPollNs = now
                if (pcmActive && PlaybackCaptureHub.readLatestFloat(pcmBuf)) {
                    engine.onPcm16(pcmBuf, PlaybackCaptureHub.sampleRateHz)
                } else {
                    val poller = audioPoller
                    val fft = poller?.latestFft
                    if (fft != null) {
                        engine.onVisualizerFft(fft, fft.size, poller.samplingRateHz)
                    } else {
                        engine.onSilence()
                    }
                }
            } else if (!state.captureOn) {
                engine.onSilence()
            }

            engine.step(dtSec.toFloat())
            state.idle = engine.isIdle

            val targetRot = Transform.rotationFor(scrollOffset, scrollOffsetStep, state.config.scrollTilt)
            if (rotationDeg != targetRot) {
                rotationDeg += (targetRot - rotationDeg) * (1f - exp(-dtSec.toFloat() / 0.058f))
                if (abs(targetRot - rotationDeg) < 0.01f) rotationDeg = targetRot
            }
            val spinning = abs(targetRot - rotationDeg) > 0.05f

            // Power-aware vsync refresh-rate hint (FRAME_RATE_COMPATIBILITY_DEFAULT prevents LTPO stutter):
            //  - Spinning or active music: 0f (native 60/120 Hz for silky motion)
            //  - Calm idle (<30 s quiet):  60f (cuts GPU/display power in half on 120 Hz screens)
            //  - Resting (>30 s quiet):    30f (minimal background draw)
            val targetFps = when {
                spinning || !state.idle -> 0f
                state.governor.stage == RestGovernor.Stage.RESTING -> 30f
                else -> 60f
            }
            applySurfaceFrameRate(targetFps)

            var w = surfaceW
            var h = surfaceH
            if (w <= 0 || h <= 0) {
                val sz = egl.size()
                w = sz[0]
                h = sz[1]
            }
            if (w > 0 && h > 0) {
                renderer.draw(
                    bars = engine.bars,
                    peaks = engine.peaks,
                    config = state.config,
                    tiltDeg = rotationDeg,
                    energy = engine.energy,
                    width = w,
                    height = h,
                    centers = engine.centers,
                    legacyIdleMix = engine.legacyIdleMix,
                    legacyTick = engine.legacyRibbonTick,
                )
                if (!egl.swap()) break
            }
        }
    }

    private fun waitNs(ns: Long) {
        if (ns <= 0L) return
        lock.withLock {
            if (running && visible && !pokeRequested && !settingsDirty && !musicWakeRequested) {
                try { cond.awaitNanos(ns) } catch (_: InterruptedException) {}
            }
        }
    }

    /**
     * Polls [FftCapture] (`Visualizer(0)`) on a dedicated background thread so Binder IPC to
     * `audioserver` can never stall EGL frame submission on the GL render thread.
     * Backs off from 50 Hz to ~8 Hz when silent and no music is active to cut idle CPU wakeups by 6x.
     */
    private class AsyncFftPoller(
        private val context: Context,
        private val audioMgr: AudioManager?,
    ) : Thread("SpectrumAudioPoll") {
        @Volatile private var alive = true
        @Volatile var latestFft: ByteArray? = null
            private set
        @Volatile var samplingRateHz: Int = 44100
            private set

        private val buffers = arrayOf(ByteArray(Spectrum.CAPTURE_SIZE), ByteArray(Spectrum.CAPTURE_SIZE))
        private var writeIdx = 0

        fun shutdown() {
            alive = false
            interrupt()
            try { join(400) } catch (_: InterruptedException) {}
        }

        override fun run() {
            try { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) } catch (_: Throwable) {}
            val cap = FftCapture(context, Spectrum.CAPTURE_SIZE)
            try {
                cap.start()
                while (alive) {
                    val raw = cap.poll()
                    samplingRateHz = cap.samplingRateHz
                    val sleepMs: Long
                    if (raw != null) {
                        val dst = if (buffers[writeIdx].size == raw.size) buffers[writeIdx] else ByteArray(raw.size).also { buffers[writeIdx] = it }
                        System.arraycopy(raw, 0, dst, 0, raw.size)
                        latestFft = dst
                        writeIdx = writeIdx xor 1
                        sleepMs = 20L
                    } else {
                        latestFft = null
                        sleepMs = if (audioMgr?.isMusicActive == true) 20L else 120L
                    }
                    try { sleep(sleepMs) } catch (_: InterruptedException) { break }
                }
            } finally {
                cap.release()
            }
        }
    }

    /** Minimal EGL 1.4 boilerplate for a single ES 2.0 window surface. */
    private class Egl(holder: SurfaceHolder) {
        private val display: EGLDisplay
        private val context: EGLContext
        private val surface: EGLSurface
        private val dims = IntArray(1)

        init {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val ver = IntArray(2)
            check(EGL14.eglInitialize(display, ver, 0, ver, 1)) { "eglInitialize failed" }
            val attrs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val n = IntArray(1)
            check(EGL14.eglChooseConfig(display, attrs, 0, configs, 0, 1, n, 0) && n[0] > 0) {
                "eglChooseConfig failed"
            }
            val config = configs[0]!!
            context = EGL14.eglCreateContext(
                display, config, EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0,
            )
            surface = EGL14.eglCreateWindowSurface(
                display, config, holder.surface, intArrayOf(EGL14.EGL_NONE), 0,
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
        const val AUDIO_INTERVAL_NS = 20_000_000L
    }
}

/**
 * Pure-Kotlin state machine driving [RenderThread.loop] decisions for config reloads,
 * [RestGovernor] power transitions, poke/music wake signals, and 16-bit PCM vs Visualizer capture lifecycle.
 */
internal class RenderLoopState(
    initialConfig: SpectrumConfig,
    val governor: RestGovernor = RestGovernor(),
) {
    data class StepResult(
        val configChanged: Boolean,
        val startCapture: Boolean,
        val releaseCapture: Boolean,
        val drawWanted: Boolean,
        val resetIdlePacing: Boolean,
    )

    var config: SpectrumConfig = initialConfig.normalized()
        private set
    var captureOn: Boolean = false
        private set
    var visualizerActive: Boolean = false
        private set
    var idle: Boolean = true
    var musicPollNs: Long = 0L

    fun onShown(pcmActive: Boolean = false) {
        captureOn = true
        visualizerActive = !pcmActive
        governor.wake()
        musicPollNs = 0L
    }

    fun onHidden() {
        captureOn = false
        visualizerActive = false
    }

    fun step(
        nowNs: Long,
        dtSec: Double,
        pokeRequested: Boolean,
        musicWakeRequested: Boolean,
        freshConfig: SpectrumConfig?,
        pcmActive: Boolean = false,
        callbackRegistered: Boolean,
        isMusicActive: () -> Boolean,
    ): StepResult {
        var configChanged = false
        var resetIdlePacing = false

        if (freshConfig != null) {
            val norm = freshConfig.normalized()
            if (norm != config) {
                config = norm
                configChanged = true
                governor.poke()
                resetIdlePacing = true
            }
        }

        if (pokeRequested) {
            governor.poke()
            resetIdlePacing = true
        }
        if (musicWakeRequested && governor.shouldAskIfMusicPlays) {
            governor.wake()
            resetIdlePacing = true
        }

        governor.update(dtSec, !idle)

        val pollIntervalNs = if (callbackRegistered) 2_000_000_000L else 500_000_000L
        if (governor.shouldAskIfMusicPlays && nowNs - musicPollNs > pollIntervalNs) {
            musicPollNs = nowNs
            if (isMusicActive()) {
                governor.wake()
                resetIdlePacing = true
            }
        }

        captureOn = governor.captureWanted
        if (!captureOn) idle = true

        // Visualizer(0) is only needed when capture is wanted AND 16-bit PlaybackCaptureHub is inactive.
        val wantVisualizer = captureOn && !pcmActive
        var startCapture = false
        var releaseCapture = false
        if (wantVisualizer && !visualizerActive) {
            visualizerActive = true
            startCapture = true
        } else if (!wantVisualizer && visualizerActive) {
            visualizerActive = false
            releaseCapture = true
        }

        return StepResult(
            configChanged = configChanged,
            startCapture = startCapture,
            releaseCapture = releaseCapture,
            drawWanted = governor.drawWanted,
            resetIdlePacing = resetIdlePacing,
        )
    }
}
