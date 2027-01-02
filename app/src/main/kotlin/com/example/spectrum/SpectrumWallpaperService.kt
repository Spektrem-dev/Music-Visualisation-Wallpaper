package com.example.spectrum

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import com.example.spectrum.aurora.gl.AuroraDiagnostics
import com.example.spectrum.aurora.gl.AuroraRenderThread

/**
 * The live wallpaper of Prysm, hosting two engines behind instant picker-free switching:
 *  1. Spektrem ([RenderThread]) — minimalist OLED geometric visualizer.
 *  2. Aurora ([AuroraRenderThread]) — clean-slate OpenGL ES 3.0 recreation of "$$$ Royal - Mashup (197)".
 *
 * Safety: if Aurora stops unexpectedly or left an unrecoverable crash breadcrumb on the previous run,
 * Prysm automatically falls back to Spektrem instead of leaving a black screen.
 */
private const val APPLIED_KEY = "applied_service"

open class SpectrumWallpaperService : WallpaperService() {

    protected open val startKind: Wallpapers.Kind = Wallpapers.Kind.SPECTRUM

    override fun onCreateEngine(): Engine = SwitchableEngine()

    private inner class SwitchableEngine : Engine() {
        private var spectrum: RenderThread? = null
        private var aurora: AuroraRenderThread? = null
        private var scrollOffset = 0f
        private var scrollOffsetStep = 0f
        private var hasSurface = false
        private var mode = Wallpapers.Kind.SPECTRUM
        private val handler = Handler(Looper.getMainLooper())

        private val modePrefs: SharedPreferences =
            applicationContext.getSharedPreferences(ModeStore.FILE, Context.MODE_PRIVATE)
        private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == ModeStore.KEY) onModeChanged()
        }

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            AuroraDiagnostics.init(applicationContext)
            mode = if (isPreview) startKind else appliedMode()
            if (mode == Wallpapers.Kind.AURORA && AuroraDiagnostics.crashPending()) {
                AuroraDiagnostics.log(
                    "Aurora crashed previously at stage \"${AuroraDiagnostics.lastCrashStage()}\", falling back to Spektrem"
                )
                ModeStore.set(applicationContext, Wallpapers.Kind.SPECTRUM)
                mode = Wallpapers.Kind.SPECTRUM
            }
            AuroraDiagnostics.log("wallpaper engine created (preview=$isPreview, mode=${mode.key})")
            modePrefs.registerOnSharedPreferenceChangeListener(listener)
            if (!isPreview) SwitchWidgetProvider.refresh(applicationContext)
        }

        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)
            hasSurface = true
            startMode()
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            spectrum?.setSurfaceSize(width, height)
            aurora?.setSurfaceSize(width, height)
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            hasSurface = false
            stopThreads()
            super.onSurfaceDestroyed(holder)
        }

        override fun onVisibilityChanged(visible: Boolean) {
            spectrum?.setVisible(visible)
            aurora?.setVisible(visible)
        }

        override fun onOffsetsChanged(
            xOffset: Float, yOffset: Float, xOffsetStep: Float, yOffsetStep: Float,
            xPixelOffset: Int, yPixelOffset: Int
        ) {
            scrollOffset = xOffset
            scrollOffsetStep = xOffsetStep
            spectrum?.setScrollOffset(scrollOffset, scrollOffsetStep)
        }

        override fun onDestroy() {
            modePrefs.unregisterOnSharedPreferenceChangeListener(listener)
            stopThreads()
            super.onDestroy()
        }

        private fun appliedMode(): Wallpapers.Kind {
            val me = this@SpectrumWallpaperService.javaClass.name
            val previous = modePrefs.getString(APPLIED_KEY, null)
            if (previous == me) return ModeStore.get(applicationContext)
            modePrefs.edit().putString(APPLIED_KEY, me).apply()
            if (previous == null && startKind == Wallpapers.Kind.SPECTRUM) return ModeStore.get(applicationContext)
            ModeStore.set(applicationContext, startKind)
            return startKind
        }

        private fun onModeChanged() {
            if (isPreview) return
            val wanted = ModeStore.get(applicationContext)
            if (wanted == mode) return
            mode = wanted
            AuroraDiagnostics.log("wallpaper mode switched to ${mode.key}")
            if (hasSurface) startMode()
            if (!isPreview) SwitchWidgetProvider.refresh(applicationContext)
        }

        private fun stopThreads() {
            spectrum?.shutdown(); spectrum = null
            aurora?.shutdown(); aurora = null
        }

        private fun startMode() {
            stopThreads()
            try {
                if (mode == Wallpapers.Kind.AURORA) {
                    aurora = AuroraRenderThread(applicationContext, surfaceHolder) {
                        handler.post { auroraFailed() }
                    }.also {
                        it.setVisible(isVisible)
                        it.start()
                    }
                } else {
                    spectrum = RenderThread(applicationContext, surfaceHolder).also {
                        it.setScrollOffset(scrollOffset, scrollOffsetStep)
                        it.setVisible(isVisible)
                        it.start()
                    }
                }
            } catch (t: Throwable) {
                AuroraDiagnostics.error("could not start ${mode.key} render thread", t)
            }
        }

        private fun auroraFailed() {
            if (mode != Wallpapers.Kind.AURORA) return
            AuroraDiagnostics.error("Aurora stopped, reverting to Spektrem")
            ModeStore.set(applicationContext, Wallpapers.Kind.SPECTRUM)
            if (isPreview) {
                mode = Wallpapers.Kind.SPECTRUM
                if (hasSurface) startMode()
            }
        }
    }
}

/** The "Aurora" entry in Android's system wallpaper picker. */
class AuroraWallpaperService : SpectrumWallpaperService() {
    override val startKind: Wallpapers.Kind = Wallpapers.Kind.AURORA
}
