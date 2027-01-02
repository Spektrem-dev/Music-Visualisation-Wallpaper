package com.example.spectrum.aurora.gl

import android.app.ActivityManager
import android.content.Context
import android.opengl.GLSurfaceView
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.spectrum.aurora.audio.AuroraAudioSource
import com.example.spectrum.aurora.engine.AuroraEngine
import com.example.spectrum.aurora.model.AuroraConfig
import com.example.spectrum.aurora.model.AuroraConfigStore
import com.example.spectrum.aurora.model.AuroraDirectorBus
import com.example.spectrum.aurora.model.AuroraTelemetryHub
import com.example.spectrum.aurora.model.AuroraTraceRecorder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * Real OpenGL ES 3.0 embedded Aurora stage for Jetpack Compose.
 *
 * Runs the exact same [AuroraEngine], [AuroraGlRenderer], and [AuroraAudioSource] as the live wallpaper
 * so every organ toggle, solo switch, preset, instrument trigger, and synthetic scenario behaves
 * 100% identically inside Aurora Studio.
 */
@Composable
fun AuroraLiveStageView(
    config: AuroraConfig,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val holder = remember(context) { AuroraPreviewSurfaceController(context.applicationContext, config) }
    holder.latestConfig = config

    DisposableEffect(lifecycleOwner, holder) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> holder.onResume()
                Lifecycle.Event.ON_PAUSE -> holder.onPause()
                Lifecycle.Event.ON_DESTROY -> holder.onDestroy()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        holder.onResume()
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            holder.onDestroy()
        }
    }

    AndroidView(
        factory = { holder.glView },
        update = { holder.latestConfig = config },
        modifier = modifier
    )
}

private class AuroraPreviewSurfaceController(
    private val appContext: Context,
    initialConfig: AuroraConfig
) : GLSurfaceView.Renderer {

    @Volatile var latestConfig: AuroraConfig = initialConfig

    private val supportsEs3: Boolean = try {
        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        (am?.deviceConfigurationInfo?.reqGlEsVersion ?: 0) >= 0x00030000
    } catch (_: Exception) {
        false
    }

    private val audioSource = AuroraAudioSource(appContext)
    private val engine = AuroraEngine()
    private var renderer: AuroraGlRenderer? = null
    private var viewW = 0
    private var viewH = 0
    private var lastNs = 0L
    private var lastTelemetryNs = 0L
    @Volatile private var cachedReduceMotion = false

    val glView: GLSurfaceView = GLSurfaceView(appContext).apply {
        setEGLContextClientVersion(if (supportsEs3) 3 else 2)
        setEGLConfigChooser(8, 8, 8, 8, 0, 0)
        preserveEGLContextOnPause = true
        setRenderer(this@AuroraPreviewSurfaceController)
        renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
    }

    private var observerAcquired = false

    fun onResume() {
        if (!observerAcquired) {
            observerAcquired = true
            AuroraTelemetryHub.acquireObserver()
        }
        cachedReduceMotion = try {
            Settings.Global.getFloat(appContext.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        } catch (_: Exception) {
            false
        }
        lastNs = System.nanoTime()
        glView.onResume()
        // Start Visualizer(0) on the GL thread so AudioFlinger Binder IPC never stalls the UI thread
        glView.queueEvent { audioSource.start() }
    }

    fun onPause() {
        if (observerAcquired) {
            observerAcquired = false
            AuroraTelemetryHub.releaseObserver()
        }
        glView.queueEvent { audioSource.stop() }
        glView.onPause()
    }

    fun onDestroy() {
        if (observerAcquired) {
            observerAcquired = false
            AuroraTelemetryHub.releaseObserver()
        }
        glView.queueEvent {
            audioSource.stop()
            try { renderer?.release() } catch (_: Throwable) {}
            renderer = null
        }
    }

    override fun onSurfaceCreated(gl: GL10?, eglConfig: EGLConfig?) {
        AuroraDiagnostics.init(appContext)
        renderer?.release()
        renderer = AuroraGlRenderer(isGles3Context = supportsEs3).also { it.init() }
        engine.reset()
        lastNs = System.nanoTime()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewW = width
        viewH = height
    }

    override fun onDrawFrame(gl: GL10?) {
        val r = renderer ?: return
        if (viewW <= 0 || viewH <= 0) return

        // Pace embedded preview to ~30 fps so the GPU never starves Compose scrolling at 60–120 Hz
        val targetFrameNs = 33_333_333L
        val nowBeforeSleep = System.nanoTime()
        if (lastNs != 0L) {
            val elapsed = nowBeforeSleep - lastNs
            if (elapsed < targetFrameNs) {
                val sleepMs = (targetFrameNs - elapsed) / 1_000_000L
                if (sleepMs > 1L) {
                    try { Thread.sleep(sleepMs) } catch (_: InterruptedException) {}
                }
            }
        }

        val nowNs = System.nanoTime()
        val prevNs = if (lastNs == 0L) nowNs - targetFrameNs else lastNs
        lastNs = nowNs
        val frameMs = ((nowNs - prevNs) / 1e6).coerceIn(1.0, 100.0)
        val dt = ((nowNs - prevNs) / 1e9).coerceIn(0.008, 0.08)
        val cfg = latestConfig

        // Render preview at 50% scale inside the compact Director stage box for silky UI frame times
        val scale = AuroraConfigStore.scaleForQuality(cfg.quality).coerceAtMost(0.55f)
        r.ensureSize(viewW, viewH, scale, cfg.halfFloatFbo)

        audioSource.pollInto(
            analyzer = engine.spectrum,
            nowNs = nowNs,
            dt = dt,
            fps = 30.0,
            syncDelayMs = cfg.syncDelayMs,
            scenario = AuroraDirectorBus.syntheticScenario
        )

        engine.step(
            dt = dt,
            activeFps = 30,
            aspectX = r.aspectX,
            aspectY = r.aspectY,
            config = cfg,
            reduceMotion = cachedReduceMotion,
            respectDirectorBus = true
        )
        r.renderFrame(engine, respectDirectorSolo = true)

        if (AuroraTraceRecorder.recording || nowNs - lastTelemetryNs >= 80_000_000L) {
            lastTelemetryNs = nowNs
            val snap = engine.buildTelemetry(
                nowMs = System.currentTimeMillis(),
                sourceLabel = audioSource.sourceLabel,
                config = cfg,
                frameMs = frameMs.toFloat(),
                activeFps = 30,
                effectiveQuality = cfg.quality,
                usingHalfFloat = r.usingHalfFloat
            )
            AuroraTelemetryHub.publish(snap)
            AuroraTraceRecorder.offer(nowNs, snap)
        }
    }
}
