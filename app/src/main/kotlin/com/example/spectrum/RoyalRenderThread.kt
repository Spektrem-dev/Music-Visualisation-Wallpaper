package com.example.spectrum

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.Display
import android.view.Surface
import android.view.SurfaceHolder
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.exp

/**
 * Render thread of the Aurora wallpaper. Same pattern as [RenderThread]: one thread owns
 * EGL, GL resources and audio capture, and sleeps (no GL, no audio) while the wallpaper is hidden.
 *
 *  - 60 fps by default; opt-in 90 fps runs only while music plays, Battery saver is off, and the display
 *    supports >= 85 Hz. Quiet/idle and Android Battery saver always run at 30 fps.
 *  - Optional automatic quality scaling ([QualityGovernor]) steps offscreen resolution down when frames
 *    run consistently over budget or the device is thermally throttled, and recovers once smooth.
 *  - While nothing plays the picture drifts slowly and dims (see [RoyalSettings.Settings.idleSpeedPct]). The longer
 *    it is quiet the less work is done ([RestGovernor]): after 30 s audio capture is released (keeping 30 fps so
 *    animation stays smooth), after 5 min no drawing at all, until Android says music plays again.
 *  - Audio is read every frame (fresh data for every picture), analysed like Butterchurn, optionally held back by
 *    the sync delay ([WaveDelay]) and then adjusted by the sensitivity sliders before it reaches the preset.
 *  - The tempo of the music is tracked automatically ([TempoTracker]) and scales the speed of the lines, the zoom
 *    flow and the colour cycling.
 */
class RoyalRenderThread(
    private val context: Context,
    private val holder: SurfaceHolder,
    /** Called (on this thread) when drawing stops because of an exception; not called on a normal shutdown. */
    private val onFailure: (() -> Unit)? = null
) : Thread("RoyalRender") {

    private val lock = ReentrantLock()
    private val cond = lock.newCondition()
    @Volatile private var running = true
    @Volatile private var visible = false

    fun setVisible(v: Boolean) = lock.withLock { visible = v; cond.signalAll() }

    fun shutdown() {
        lock.withLock { running = false; cond.signalAll() }
        try { join(2000) } catch (ignored: InterruptedException) {}
    }

    override fun run() {
        RoyalLog.init(context)
        RoyalLog.log("render thread starting")
        var egl: Egl? = null
        var renderer: RoyalRenderer? = null
        val capture = WaveCapture(context)
        try {
            RoyalLog.stage("egl")
            egl = Egl(holder)
            RoyalLog.stage("shaders")
            renderer = RoyalRenderer().also { it.init() }
            RoyalLog.stageOk()   // do not leave a stale stage if the process is killed while hidden/waiting
            loop(egl, renderer, capture)
        } catch (t: Throwable) {
            RoyalLog.error("render thread stopped", t)
            if (running) onFailure?.invoke()
        } finally {
            capture.release()
            try { renderer?.release() } catch (ignored: Throwable) {}
            egl?.release()
            RoyalLog.stageOk()   // reached only without a process death, so a leftover breadcrumb is not mistaken for a crash
            RoyalLog.log("render thread ended")
        }
    }

    private fun loop(egl: Egl, renderer: RoyalRenderer, capture: WaveCapture) {
        val audio = MilkAudio()
        val tempo = TempoTracker()
        val tempoSmoother = TempoSmoother()
        val levels = RoyalRenderer.Levels()
        val gov = RestGovernor()
        val delay = WaveDelay()
        val delayed = ByteArray(MilkAudio.FFT_SIZE)
        val audioMgr = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        var captureOn = false
        var musicPollNs = 0L
        val recordValues = FloatArray(ReactionRecorder.VALUES)
        // instruments: analysed only while recording or when an effect mapping is active and audio plays
        val instruments = InstrumentEngine()
        val mixer = EffectMixer()
        var effectMap = EffectMap.Mapping.EMPTY
        var reduceMotion = false
        var instrumentsOn = false
        val wave = ByteArray(MilkAudio.FFT_SIZE)
        val floatWave = FloatArray(MilkAudio.FFT_SIZE)
        java.util.Arrays.fill(wave, 0x80.toByte())
        val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val displayMgr = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager

        var settings = RoyalSettings.read(context)
        val qualityGov = QualityGovernor(settings.quality)
        var effectiveQuality = settings.quality
        renderer.internalScale = RoyalSettings.scaleFor(effectiveQuality)
        effectMap = EffectMap.parse(settings.effectMap)
        reduceMotion = isReduceMotion()
        var saver = false
        var thermalThrottled = false
        var displayHz = displayRefreshHz(displayMgr)
        var settingsNs = 0L
        var wasVisible = false
        var lastNs = System.nanoTime()
        var activity = 0.0         // 0 = nothing playing, 1 = music, smoothed
        var simTime = 0.0
        var fps = 60
        var lastSurfaceFps = 0
        var frameNs = 1_000_000_000L / fps
        var firstFrameLogged = false

        while (running) {
            lock.withLock {
                while (running && !visible) {
                    if (wasVisible) { capture.release(); captureOn = false; wasVisible = false }
                    cond.await()
                }
            }
            if (!running) break
            if (!wasVisible) {
                RoyalLog.stage("capture")
                capture.start()
                captureOn = true
                RoyalLog.log("audio: ${capture.status}")
                if (firstFrameLogged) RoyalLog.stageOk() else RoyalLog.stage("loop")
                wasVisible = true
                lastNs = System.nanoTime()
                tempo.reset(); tempoSmoother.reset(); gov.wake(); delay.clear()
                qualityGov.reset(settings.quality, fps)
                effectiveQuality = qualityGov.effectiveQuality
                renderer.internalScale = RoyalSettings.scaleFor(effectiveQuality)
                lastSurfaceFps = 0
            }

            val frameStart = System.nanoTime()
            val frameMs = (frameStart - lastNs) / 1e6
            val dt = ((frameStart - lastNs) / 1e9).coerceIn(0.0, 0.1)
            lastNs = frameStart

            // settings, battery saver, thermal status, and display refresh rate, picked up twice a second
            if (frameStart - settingsNs > 500_000_000L) {
                settingsNs = frameStart
                settings = RoyalSettings.read(context)
                effectMap = EffectMap.parse(settings.effectMap)
                reduceMotion = isReduceMotion()
                saver = power?.isPowerSaveMode == true
                thermalThrottled = isThermalThrottled(power)
                displayHz = displayRefreshHz(displayMgr)
                renderer.trailSub = 0.5f - 0.002f * settings.trailsPct
                renderer.glow = settings.glowPct / 100f
                renderer.mirror = settings.mirrorPct / 100f
            }

            // power: the longer nothing plays, the less work is done (see RestGovernor)
            gov.update(dt, audio.isSounding)
            if (gov.shouldAskIfMusicPlays && frameStart - musicPollNs > 500_000_000L) {
                musicPollNs = frameStart
                if (audioMgr?.isMusicActive == true) gov.wake()      // music started: listen again, full rate
            }
            if (gov.captureWanted && !captureOn) {
                capture.start(); captureOn = true; delay.clear()
                RoyalLog.log("audio listening again: ${capture.status}")
            } else if (!gov.captureWanted && captureOn) {
                capture.release(); captureOn = false; delay.clear()
                RoyalLog.log("quiet for ${gov.quietSec.toInt()} s: audio capture released, resting")
            }
            if (!gov.drawWanted) {
                // asleep: no drawing (the last picture stays on screen), look every half second whether music plays
                lock.withLock { if (running && visible) cond.await(500, TimeUnit.MILLISECONDS) }
                lastNs = System.nanoTime()
                continue
            }

            // frame rate: opt-in 90 fps runs only while music plays, Battery saver is off, and screen supports >= 85 Hz.
            // Quiet/idle and Battery saver always stay at 30 fps (never 15 fps, which stutters and folds wave curves).
            val activeTargetFps = when {
                settings.fps == 90 && displayHz >= 85f -> 90
                settings.fps == 30 -> 30
                else -> 60
            }
            fps = if (saver || activity < 0.05) 30 else activeTargetFps
            frameNs = 1_000_000_000L / fps
            if (fps != lastSurfaceFps) {
                lastSurfaceFps = fps
                applySurfaceFrameRate(fps)
            }

            // automatic quality scaling under load (paused during quiet/idle so 30 <-> 60/90 transitions don't bias EMA)
            val nextQuality = if (!settings.autoQuality || activity >= 0.05) {
                qualityGov.update(
                    enabled = settings.autoQuality,
                    desiredQuality = settings.quality,
                    targetFps = fps,
                    frameMs = frameMs,
                    dt = dt,
                    thermalThrottled = thermalThrottled
                )
            } else {
                // While idle, still honor any user change to the quality ceiling immediately.
                if (settings.quality != qualityGov.targetQuality) {
                    qualityGov.reset(settings.quality, fps)
                    settings.quality
                } else {
                    effectiveQuality
                }
            }
            if (nextQuality != effectiveQuality) {
                effectiveQuality = nextQuality
                renderer.internalScale = RoyalSettings.scaleFor(effectiveQuality)
                RoyalLog.log(
                    "quality -> $effectiveQuality (${(RoyalSettings.scaleFor(effectiveQuality) * 100).toInt()}%, " +
                        "avg ${String.format(java.util.Locale.US, "%.1f", qualityGov.avgFrameMs)} ms @ $fps fps)"
                )
            }

            // audio: optional 16-bit AudioPlaybackCapture when enabled, otherwise default 8-bit Visualizer(0)
            var waveNew = 0f
            val useFloatPcm = PlaybackCaptureHub.active && PlaybackCaptureHub.readLatestFloat(floatWave)
            if (useFloatPcm) {
                if (PlaybackCaptureHub.lastWasNew) waveNew = 1f
                delay.clear()
            } else {
                if (captureOn) {
                    if (!capture.poll(wave)) java.util.Arrays.fill(wave, 0x80.toByte())   // no audio = silence
                    else if (capture.lastWasNew) waveNew = 1f
                } else {
                    java.util.Arrays.fill(wave, 0x80.toByte())
                }
            }
            var source = wave
            if (!useFloatPcm && settings.syncMs > 0 && captureOn) {
                delay.push(frameStart, wave)
                if (delay.get(frameStart - settings.syncMs * 1_000_000L, delayed)) source = delayed
            } else if (!useFloatPcm) {
                delay.clear()
            }
            val needInstruments = ReactionRecorder.recording || (effectMap.isNotEmpty && !audio.isIdle)
            audio.wantSixBands = needInstruments
            if (useFloatPcm) {
                audio.updateFloat(floatWave, PlaybackCaptureHub.sampleRateHz, fps.toDouble())
            } else {
                audio.update(source, capture.samplingRateHz, fps.toDouble())
            }
            if (audio.isIdle) tempo.reset() else tempo.update(audio.bandDb, dt)
            if (needInstruments) {
                if (!instrumentsOn) { instruments.reset(); mixer.reset(); instrumentsOn = true }
                instruments.update(audio.bandSixDb, audio.bandDb, !audio.isSounding, dt, tempo.bpm)
            } else {
                instrumentsOn = false
            }
            val fxOut = if (effectMap.isNotEmpty && audio.isSounding) {
                mixer.update(effectMap, instruments, dt, reduceMotion, tempo.bpm)
            } else {
                null
            }

            // music <-> idle, smoothed: quick to wake up, slow to fall asleep
            val target = if (audio.silentSeconds < 0.35) 1.0 else 0.0
            val rate = if (target > activity) 6.0 else 0.9
            activity += (target - activity) * (1.0 - exp(-dt * rate))
            val idleSpeed = settings.idleSpeedPct / 100.0
            val speedFactor = idleSpeed + (1.0 - idleSpeed) * activity
            val idleBright = settings.idleBrightPct / 100.0
            val brightFactor = idleBright + (1.0 - idleBright) * activity
            // tempo: slow songs move the picture more slowly, fast songs faster (1.0 when the beat is unknown),
            // eased so a new tempo never makes the picture jerk
            val tempoFactor = tempoSmoother.step(tempo.speedFactor, dt)
            simTime += dt * (settings.motionPct / 100.0) * speedFactor * tempoFactor * (fxOut?.speedMul ?: 1.0)

            // sensitivity: how far each band moves away from its average (1.0 = as the preset expects)
            levels.bass = RoyalSettings.react(audio.bass, settings.bassPct)
            levels.mid = RoyalSettings.react(audio.mid, settings.midPct)
            levels.treb = RoyalSettings.react(audio.treb, settings.trebPct)
            levels.bassAtt = RoyalSettings.react(audio.bassAtt, settings.bassPct)

            // per-frame zoom flow is compensated so 30, 60, and 90 fps flow at the same speed (clamped to avoid jumps).
            // waveSpeed is NOT multiplied by fpsComp: w.xs/w.ys integrate across 512 vertices inside ONE frame,
            // so scaling waveSpeed up at lower fps causes adjacent vertices to jump > pi rad and fold into hatched diamonds.
            val fpsComp = (60.0 / fps).coerceIn(0.5, 2.0)
            renderer.setPresetTuning(
                punch = settings.punchPct / 100.0,
                flow = speedFactor * tempoFactor * fpsComp,
                waveSpeed = settings.waveSpeedPct / 100.0 * speedFactor * tempoFactor,
                loudCap = RoyalSettings.loudCapFor(settings)
            )
            renderer.setInstrumentMultipliers(
                warpMul = fxOut?.warpMul ?: 1.0,
                waveSizeMul = fxOut?.sizeMul ?: 1.0,
                waveAmountMul = fxOut?.amountMul ?: 1.0
            )
            renderer.bright = (settings.brightPct / 100.0 * brightFactor).toFloat()

            val size = egl.size()
            if (size[0] > 0 && size[1] > 0) {
                renderer.resize(size[0], size[1])
                renderer.draw(audio, levels, simTime, fxOut)
                if (ReactionRecorder.recording) {
                    val v = recordValues
                    v[ReactionRecorder.V_DB_BASS] = audio.bandDb[0].toFloat(); v[ReactionRecorder.V_DB_MID] = audio.bandDb[1].toFloat(); v[ReactionRecorder.V_DB_TREB] = audio.bandDb[2].toFloat()
                    v[ReactionRecorder.V_BASS] = levels.bass.toFloat(); v[ReactionRecorder.V_MID] = levels.mid.toFloat(); v[ReactionRecorder.V_TREB] = levels.treb.toFloat()
                    v[ReactionRecorder.V_BASS_ATT] = levels.bassAtt.toFloat(); v[ReactionRecorder.V_BEAT] = renderer.beatPulse.toFloat()
                    v[ReactionRecorder.V_LINE_SPEED] = (renderer.lineSpeed(levels.bassAtt) * settings.waveSpeedPct / 100.0).toFloat()
                    v[ReactionRecorder.V_ONSET] = tempo.lastOnset.toFloat(); v[ReactionRecorder.V_BPM] = tempo.bpm.toFloat()
                    v[ReactionRecorder.V_RAW_BPM] = tempo.rawBpm.toFloat(); v[ReactionRecorder.V_CONFIDENCE] = tempo.confidence.toFloat()
                    v[ReactionRecorder.V_TEMPO_FACTOR] = tempoFactor.toFloat()
                    v[ReactionRecorder.V_FRAME_MS] = frameMs.toFloat(); v[ReactionRecorder.V_WAVE_NEW] = waveNew
                    instruments.fillRecord(v, audio.bandSixDb)
                    ReactionRecorder.offer(ReactionRecorder.SOURCE_WALLPAPER, frameStart, audio.isSounding, v)
                }
                if (!firstFrameLogged) { firstFrameLogged = true; RoyalLog.log("first frame drawn at ${size[0]}x${size[1]}") }
            }
            if (!egl.swap()) { RoyalLog.log("surface lost, thread stops"); break }

            // pace to the chosen rate (no sleep on a 60 Hz screen at 60 fps, the swap already waited for vsync)
            val remainingNs = frameNs - (System.nanoTime() - frameStart)
            if (remainingNs > 2_000_000L) {
                try { sleep((remainingNs - 1_000_000L) / 1_000_000L) } catch (ignored: InterruptedException) {}
            }
        }
    }

    private fun isReduceMotion(): Boolean = try {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    } catch (ignored: Exception) {
        false
    }

    private fun displayRefreshHz(dm: DisplayManager?): Float = try {
        dm?.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate ?: 60f
    } catch (ignored: Exception) {
        60f
    }

    private fun isThermalThrottled(power: PowerManager?): Boolean = try {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            (power?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE) >= PowerManager.THERMAL_STATUS_SEVERE
    } catch (ignored: Exception) {
        false
    }

    private fun applySurfaceFrameRate(targetFps: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                holder.surface.setFrameRate(targetFps.toFloat(), Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)
            } catch (ignored: Throwable) {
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
            check(EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, num, 0) && num[0] > 0) { "no EGL config" }
            val config = configs[0]
            context = EGL14.eglCreateContext(
                display, config, EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0
            )
            surface = EGL14.eglCreateWindowSurface(display, config, holder.surface, intArrayOf(EGL14.EGL_NONE), 0)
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
}
