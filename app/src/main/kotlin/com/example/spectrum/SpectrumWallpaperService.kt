package com.example.spectrum

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder

/**
 * The live wallpaper of Prysm, with two modes: Spektrem (the original look, full resolution) and Aurora
 * (the MilkDrop preset port, whose offscreen passes render at a reduced resolution and upscale in the final pass).
 * The mode comes from [ModeStore]; when it changes the running engine swaps its render thread on the spot, so the
 * widget and the app can switch without the system wallpaper picker.
 *
 * The system picker lists two entries that run this same engine: "Spektrem" ([SpectrumWallpaperService], this class)
 * and "Aurora" ([AuroraWallpaperService]), each with its own name, thumbnail and description. A preview shows the look
 * of the entry that is previewed. Applying an entry that was not the applied one before starts in its look; after that
 * the stored mode rules, so the widget can still switch the running wallpaper.
 *
 * Safety: if Aurora stops with an exception, or the app died in it last time, the wallpaper goes back to
 * Spektrem by itself instead of leaving a black screen or a crash loop.
 */
private const val APPLIED_KEY = "applied_service"

open class SpectrumWallpaperService : WallpaperService() {

    /** The look this picker entry stands for. */
    protected open val startKind: Wallpapers.Kind = Wallpapers.Kind.SPECTRUM

    override fun onCreateEngine(): Engine = SwitchableEngine()

    private inner class SwitchableEngine : Engine() {
        private var spectrum: RenderThread? = null
        private var aurora: RoyalRenderThread? = null
        private var scrollOffset = 0f
        private var scrollOffsetStep = 0f
        private var hasSurface = false
        private var mode = Wallpapers.Kind.SPECTRUM
        private val handler = Handler(Looper.getMainLooper())

        private val modePrefs: SharedPreferences = applicationContext.getSharedPreferences(ModeStore.FILE, Context.MODE_PRIVATE)
        private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == ModeStore.KEY) onModeChanged()
        }

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            RoyalLog.init(applicationContext)
            mode = if (isPreview) startKind else appliedMode()
            if (mode == Wallpapers.Kind.AURORA && RoyalLog.crashPending()) {
                RoyalLog.log("Aurora crashed last time (stage \"${RoyalLog.lastCrashStage()}\"), back to Spektrem")
                ModeStore.set(applicationContext, Wallpapers.Kind.SPECTRUM)
                mode = Wallpapers.Kind.SPECTRUM
            }
            RoyalLog.log("engine created (preview=$isPreview, mode=${mode.key})")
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

        // ---- mode handling ----

        /**
         * Mode for a really applied wallpaper. A different picker entry than before starts in its own look; the same
         * entry (a restart, a reboot) keeps the stored mode, which the widget may have switched. An update of an older
         * install, which had one entry only, keeps its stored mode too.
         */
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
            if (isPreview) return          // a preview shows the look of its own picker entry
            val wanted = ModeStore.get(applicationContext)
            if (wanted == mode) return
            mode = wanted
            RoyalLog.log("mode changed to ${mode.key}")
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
                    aurora = RoyalRenderThread(applicationContext, surfaceHolder) { handler.post { auroraFailed() } }.also {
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
                RoyalLog.error("could not start the ${mode.key} thread", t)
            }
        }

        private fun auroraFailed() {
            if (mode != Wallpapers.Kind.AURORA) return
            RoyalLog.error("Aurora stopped, switching back to Spektrem")
            ModeStore.set(applicationContext, Wallpapers.Kind.SPECTRUM)   // the listener swaps the thread
            if (isPreview) { mode = Wallpapers.Kind.SPECTRUM; if (hasSurface) startMode() }   // a preview ignores the listener
        }
    }
}

/** The "Aurora" entry of the system wallpaper picker: the same engine, starting in the Aurora look. */
class AuroraWallpaperService : SpectrumWallpaperService() {
    override val startKind: Wallpapers.Kind = Wallpapers.Kind.AURORA
}
