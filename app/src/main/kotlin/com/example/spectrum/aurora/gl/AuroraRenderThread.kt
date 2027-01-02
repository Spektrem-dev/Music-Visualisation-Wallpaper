package com.example.spectrum.aurora.gl

import android.content.Context
import android.content.SharedPreferences
import android.hardware.display.DisplayManager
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
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.view.Display
import android.view.Surface
import android.view.SurfaceHolder
import com.example.spectrum.PlaybackCaptureHub
import com.example.spectrum.QualityGovernor
import com.example.spectrum.RestGovernor
import com.example.spectrum.aurora.audio.AuroraAudioSource
import com.example.spectrum.aurora.engine.AuroraEngine
import com.example.spectrum.aurora.model.AuroraConfigStore
import com.example.spectrum.aurora.model.AuroraDirectorBus
import com.example.spectrum.aurora.model.AuroraTelemetryHub
import com.example.spectrum.aurora.model.AuroraTraceRecorder
import com.example.spectrum.aurora.model.SyntheticScenario
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.LockSupport
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * High-efficiency event-driven OpenGL ES 3.0 render thread for the Aurora live wallpaper.
 *
 *  - Zero background telemetry allocations when Studio/Director UI is closed.
 *  - Caches surface dimensions via [setSurfaceSize] instead of querying EGL every frame.
 *  - Relies on hardware vsync (`eglSwapInterval(1)`) at native display rates and uses sub-millisecond
 *    [LockSupport.parkNanos] when pacing down to 24 fps idle or 30/60 fps on 120 Hz panels.
 *  - Sleeps cleanly with zero GPU and zero audio capture while hidden or after 5 minutes of silence.
 */
class AuroraRenderThread(
    private val context: Context,
    private val holder: SurfaceHolder,
    private val onFatalFailure: (() -> Unit)? = null
) : Thread("AuroraRender") {

    private val lock = ReentrantLock()
    private val cond = lock.newCondition()
    @Volatile private var running = true
    @Volatile private var visible = false
    @Volatile private var configDirty = true
    @Volatile private var musicWakeRequested = false
    @Volatile private var surfaceW = 0
    @Volatile private var surfaceH = 0

    fun setVisible(v: Boolean) = lock.withLock {
        visible = v
        cond.signalAll()
    }

    fun setSurfaceSize(width: Int, height: Int) {
        if (width == surfaceW && height == surfaceH) return
        surfaceW = width
        surfaceH = height
        lock.withLock { cond.signalAll() }
    }

    fun shutdown() {
        lock.withLock {
            running = false
            cond.signalAll()
        }
        try { join(2000) } catch (_: InterruptedException) {}
    }

    override fun run() {
        try { Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY) } catch (_: Throwable) {}
        AuroraDiagnostics.init(context)
        AuroraDiagnostics.log("AuroraRenderThread starting")

        val prefs = context.getSharedPreferences(AuroraConfigStore.PREFS_FILE, Context.MODE_PRIVATE)
        val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            configDirty = true
            lock.withLock { cond.signalAll() }
        }
        prefs.registerOnSharedPreferenceChangeListener(prefsListener)

        var egl: AuroraEgl? = null
        var renderer: AuroraGlRenderer? = null
        val audioSource = AuroraAudioSource(context)
        try {
            AuroraDiagnostics.markStage("egl")
            egl = AuroraEgl(holder)
            AuroraDiagnostics.markStage("shaders")
            renderer = AuroraGlRenderer(isGles3Context = egl.isGles3).also { it.init() }
            AuroraDiagnostics.markStageOk()
            loop(egl, renderer, audioSource)
        } catch (t: Throwable) {
            AuroraDiagnostics.error("AuroraRenderThread stopped unexpectedly", t)
            if (running) onFatalFailure?.invoke()
        } finally {
            unregisterAudioCallback()
            prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
            audioSource.stop()
            try { renderer?.release() } catch (_: Throwable) {}
            egl?.release()
            AuroraDiagnostics.markStageOk()
            AuroraDiagnostics.log("AuroraRenderThread ended")
        }
    }

    private var audioMgr: AudioManager? = null
    private var playbackCallback: AudioManager.AudioPlaybackCallback? = null
    private var callbackRegistered = false

    private fun registerAudioCallback() {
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

    private fun unregisterAudioCallback() {
        if (!callbackRegistered) return
        val am = audioMgr ?: return
        val cb = playbackCallback ?: return
        try { am.unregisterAudioPlaybackCallback(cb) } catch (_: Throwable) {}
        callbackRegistered = false
    }

    private fun loop(egl: AuroraEgl, renderer: AuroraGlRenderer, audioSource: AuroraAudioSource) {
        val engine = AuroraEngine()
        val restGov = RestGovernor()
        val powerMgr = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val displayMgr = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        audioMgr = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        registerAudioCallback()

        var config = AuroraConfigStore.read(context)
        val qualityGov = QualityGovernor(config.quality)
        var effectiveQuality: Int
        var reduceMotion = isReduceMotion()
        var batterySaver = powerMgr?.isPowerSaveMode == true
        var thermalThrottled = isThermalThrottled(powerMgr)
        var displayHz = queryDisplayHz(displayMgr)

        var wasVisible = false
        var lastNs = System.nanoTime()
        var envCheckNs = 0L
        var musicPollNs = 0L
        var telemetryNs = 0L
        var lastSurfaceFps = 0
        var firstFrameLogged = false

        while (running) {
            if (!visible) {
                if (wasVisible) {
                    // Release Visualizer outside the lock so audioserver IPC never blocks the UI thread
                    audioSource.stop()
                    wasVisible = false
                }
                lock.withLock {
                    while (running && !visible) {
                        cond.await()
                    }
                }
            }
            if (!running) break

            if (!wasVisible) {
                AuroraDiagnostics.markStage("capture")
                val initSimOn = AuroraDirectorBus.applyToWallpaper &&
                    AuroraDirectorBus.syntheticScenario != SyntheticScenario.LIVE_AUDIO
                if (!PlaybackCaptureHub.active && !initSimOn) {
                    audioSource.start()
                    AuroraDiagnostics.log("audio started: ${audioSource.visualizerStatus} (GLES3=${egl.isGles3})")
                } else {
                    AuroraDiagnostics.log("audio using 16-bit PCM/sim (GLES3=${egl.isGles3})")
                }
                if (firstFrameLogged) AuroraDiagnostics.markStageOk() else AuroraDiagnostics.markStage("loop")
                wasVisible = true
                lastNs = System.nanoTime()
                musicPollNs = 0L
                engine.reset()
                restGov.wake()
                qualityGov.reset(config.quality, config.fps)
                lastSurfaceFps = 0
                configDirty = true
                val initSize = egl.querySize()
                if (initSize[0] > 0 && initSize[1] > 0) {
                    surfaceW = initSize[0]
                    surfaceH = initSize[1]
                }
            }

            val frameStart = System.nanoTime()
            val frameMs = ((frameStart - lastNs) / 1e6).coerceAtLeast(1.0)
            val dt = ((frameStart - lastNs) / 1e9).coerceIn(0.002, 0.1)
            lastNs = frameStart

            if (configDirty) {
                configDirty = false
                config = AuroraConfigStore.read(context)
                reduceMotion = isReduceMotion()
            }
            if (frameStart - envCheckNs > 1_500_000_000L) {
                envCheckNs = frameStart
                batterySaver = powerMgr?.isPowerSaveMode == true
                thermalThrottled = isThermalThrottled(powerMgr)
                displayHz = queryDisplayHz(displayMgr)
            }

            if (musicWakeRequested) {
                musicWakeRequested = false
                restGov.wake()
            }

            val directorSimOn = AuroraDirectorBus.applyToWallpaper &&
                AuroraDirectorBus.syntheticScenario != SyntheticScenario.LIVE_AUDIO
            val pcmActive = PlaybackCaptureHub.active
            restGov.update(dt, engine.spectrum.isSounding || directorSimOn)
            // Throttle Binder IPC (isMusicActive) to avoid querying audioserver every frame
            val pollIntervalNs = if (callbackRegistered) 2_000_000_000L else 500_000_000L
            if (restGov.shouldAskIfMusicPlays && frameStart - musicPollNs > pollIntervalNs) {
                musicPollNs = frameStart
                if (pcmActive || audioMgr?.isMusicActive == true) {
                    restGov.wake()
                }
            }
            // Only keep Visualizer(0) alive when capture is wanted and neither 16-bit PCM nor sim is active
            val needVisualizer = restGov.captureWanted && !pcmActive && !directorSimOn
            if (needVisualizer && !audioSource.captureStarted) {
                audioSource.start()
            } else if (!needVisualizer && audioSource.captureStarted) {
                audioSource.stop()
            }

            if (!restGov.drawWanted) {
                val sleepMs = if (callbackRegistered) 1000L else 500L
                lock.withLock {
                    if (running && visible && !musicWakeRequested && !configDirty) {
                        cond.await(sleepMs, TimeUnit.MILLISECONDS)
                    }
                }
                lastNs = System.nanoTime()
                continue
            }

            val isDeepIdle = !engine.spectrum.isSounding && !directorSimOn && engine.activityBlend < 0.04
            val wantedActiveFps = when {
                config.fps == 90 && displayHz >= 85f -> 90
                config.fps == 30 -> 30
                else -> 60
            }
            val targetFps = when {
                isDeepIdle -> 24
                batterySaver -> 30
                else -> wantedActiveFps
            }
            if (targetFps != lastSurfaceFps) {
                lastSurfaceFps = targetFps
                applySurfaceFrameRate(targetFps)
            }

            effectiveQuality = if (engine.spectrum.isSounding || directorSimOn) {
                qualityGov.update(
                    enabled = config.autoQuality,
                    desiredQuality = config.quality,
                    targetFps = targetFps,
                    frameMs = frameMs,
                    dt = dt,
                    thermalThrottled = thermalThrottled
                )
            } else {
                if (config.quality != qualityGov.targetQuality) {
                    qualityGov.reset(config.quality, targetFps)
                }
                config.quality
            }

            var w = surfaceW
            var h = surfaceH
            if (w <= 0 || h <= 0) {
                val queried = egl.querySize()
                w = queried[0]
                h = queried[1]
                surfaceW = w
                surfaceH = h
            }

            if (w > 0 && h > 0) {
                renderer.ensureSize(
                    width = w,
                    height = h,
                    renderScale = AuroraConfigStore.scaleForQuality(effectiveQuality),
                    preferHalfFloat = config.halfFloatFbo,
                    maxShortEdge = AuroraConfigStore.maxShortEdgeForQuality(effectiveQuality)
                )

                val activeScenario = if (AuroraDirectorBus.applyToWallpaper) {
                    AuroraDirectorBus.syntheticScenario
                } else {
                    SyntheticScenario.LIVE_AUDIO
                }
                audioSource.pollInto(
                    analyzer = engine.spectrum,
                    nowNs = frameStart,
                    dt = dt,
                    fps = targetFps.toDouble(),
                    syncDelayMs = config.syncDelayMs,
                    scenario = activeScenario
                )

                engine.step(
                    dt = dt,
                    activeFps = targetFps,
                    aspectX = renderer.aspectX,
                    aspectY = renderer.aspectY,
                    config = config,
                    reduceMotion = reduceMotion,
                    respectDirectorBus = AuroraDirectorBus.applyToWallpaper
                )

                renderer.renderFrame(engine, respectDirectorSolo = AuroraDirectorBus.applyToWallpaper)

                // Zero heap allocations while home screen runs in background with Studio closed
                val needTelemetry = AuroraTraceRecorder.recording ||
                    (AuroraTelemetryHub.hasObservers && frameStart - telemetryNs >= 50_000_000L)
                if (needTelemetry) {
                    telemetryNs = frameStart
                    val snap = engine.buildTelemetry(
                        nowMs = System.currentTimeMillis(),
                        sourceLabel = audioSource.sourceLabel,
                        config = config,
                        frameMs = frameMs.toFloat(),
                        activeFps = targetFps,
                        effectiveQuality = effectiveQuality,
                        usingHalfFloat = renderer.usingHalfFloat
                    )
                    AuroraTelemetryHub.publish(snap)
                    AuroraTraceRecorder.offer(frameStart, snap)
                }

                if (!firstFrameLogged) {
                    firstFrameLogged = true
                    AuroraDiagnostics.log(
                        "first frame ${w}x${h} (offscreen ${renderer.texX}x${renderer.texY}, " +
                            "RGBA16F=${renderer.usingHalfFloat})"
                    )
                }
            }

            if (!egl.swapBuffers()) {
                AuroraDiagnostics.log("EGL surface lost, exiting loop")
                break
            }

            // Only pace manually when targeting below display refresh; at native refresh hardware vsync paces smoothly
            if (targetFps < displayHz - 2f) {
                val frameBudgetNs = 1_000_000_000L / targetFps
                val remNs = frameBudgetNs - (System.nanoTime() - frameStart)
                if (remNs > 1_500_000L) {
                    LockSupport.parkNanos(remNs - 500_000L)
                }
            }
        }
    }

    private fun isReduceMotion(): Boolean = try {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    } catch (_: Exception) {
        false
    }

    private fun queryDisplayHz(dm: DisplayManager?): Float = try {
        dm?.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate ?: 60f
    } catch (_: Exception) {
        60f
    }

    private fun isThermalThrottled(pm: PowerManager?): Boolean = try {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            (pm?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE) >= PowerManager.THERMAL_STATUS_SEVERE
    } catch (_: Exception) {
        false
    }

    private fun applySurfaceFrameRate(fps: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                if (holder.surface.isValid) {
                    holder.surface.setFrameRate(fps.toFloat(), Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)
                }
            } catch (_: Throwable) {}
        }
    }

    /** EGL 1.4 helper preferring OpenGL ES 3.0 with seamless fallback to OpenGL ES 2.0. */
    private class AuroraEgl(holder: SurfaceHolder) {
        companion object {
            private const val EGL_OPENGL_ES3_BIT_KHR = 0x0040
        }

        private val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        private val context: EGLContext
        private val surface: EGLSurface
        val isGles3: Boolean
        private val tmp = IntArray(1)
        private val sizeOut = IntArray(2)

        init {
            val ver = IntArray(2)
            check(EGL14.eglInitialize(display, ver, 0, ver, 1)) { "eglInitialize failed" }

            var chosenConfig: EGLConfig? = chooseConfig(EGL_OPENGL_ES3_BIT_KHR)
            var createdCtx: EGLContext? = null
            var es3 = false
            if (chosenConfig != null) {
                val ctx3 = EGL14.eglCreateContext(
                    display,
                    chosenConfig,
                    EGL14.EGL_NO_CONTEXT,
                    intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE),
                    0
                )
                if (ctx3 != null && ctx3 != EGL14.EGL_NO_CONTEXT) {
                    createdCtx = ctx3
                    es3 = true
                }
            }
            if (createdCtx == null) {
                chosenConfig = chooseConfig(EGL14.EGL_OPENGL_ES2_BIT)
                check(chosenConfig != null) { "No OpenGL ES 2/3 EGLConfig available" }
                createdCtx = EGL14.eglCreateContext(
                    display,
                    chosenConfig,
                    EGL14.EGL_NO_CONTEXT,
                    intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE),
                    0
                )
            }
            context = createdCtx!!
            isGles3 = es3
            surface = EGL14.eglCreateWindowSurface(display, chosenConfig, holder.surface, intArrayOf(EGL14.EGL_NONE), 0)
            check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "eglMakeCurrent failed" }
            EGL14.eglSwapInterval(display, 1)
        }

        private fun chooseConfig(renderableBit: Int): EGLConfig? {
            val attribs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, renderableBit,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val num = IntArray(1)
            return if (EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, num, 0) && num[0] > 0) {
                configs[0]
            } else null
        }

        fun querySize(): IntArray {
            EGL14.eglQuerySurface(display, surface, EGL14.EGL_WIDTH, tmp, 0); sizeOut[0] = tmp[0]
            EGL14.eglQuerySurface(display, surface, EGL14.EGL_HEIGHT, tmp, 0); sizeOut[1] = tmp[0]
            return sizeOut
        }

        fun swapBuffers(): Boolean = EGL14.eglSwapBuffers(display, surface)

        fun release() {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, context)
            EGL14.eglReleaseThread()
        }
    }
}
