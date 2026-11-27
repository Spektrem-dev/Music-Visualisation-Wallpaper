package com.example.spectrum

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.service.wallpaper.WallpaperService
import android.util.DisplayMetrics
import android.view.SurfaceHolder
import android.view.WindowManager

/**
 * The live wallpaper of the app, with two modes: Spectrum (the original look, full resolution) and Aurora
 * (the MilkDrop preset port, drawn on a smaller surface that the system scales up to save power).
 * The mode comes from [ModeStore]; when it changes the running engine swaps its render thread on the spot, so the
 * widget and the app can switch without the system wallpaper picker.
 *
 * The system picker lists two entries that run this same engine: "Spectrum" ([SpectrumWallpaperService], this class)
 * and "Aurora" ([AuroraWallpaperService]), each with its own name, thumbnail and description. A preview shows the look
 * of the entry that is previewed. Applying an entry that was not the applied one before starts in its look; after that
 * the stored mode rules, so the widget can still switch the running wallpaper.
 *
 * Safety: if Aurora stops with an exception, or the app died in it last time, the wallpaper goes back to
 * Spectrum by itself instead of leaving a black screen or a crash loop.
 */
private const val APPLIED_KEY = "applied_service"

open class SpectrumWallpaperService : WallpaperService() {

    /** The look this picker entry stands for. */
    protected open val startKind: Wallpapers.Kind = Wallpapers.Kind.SPECTRUM

    override fun onCreateEngine(): Engine = SwitchableEngine()

    private inner class SwitchableEngine : Engine() {
        private var spectrum: RenderThread? = null
        private var aurora: RoyalRenderThread? = null
        private var rotation = 0f
        private var hasSurface = false
        private var mode = Wallpapers.Kind.SPECTRUM
        private var fixedActive = false
        private var wantedW = 0
        private var wantedH = 0
        private var windowStart = 0L
        private var requests = 0
        private val handler = Handler(Looper.getMainLooper())

        private val modePrefs: SharedPreferences = applicationContext.getSharedPreferences(ModeStore.FILE, Context.MODE_PRIVATE)
        private val auroraPrefs: SharedPreferences = applicationContext.getSharedPreferences(RoyalSettings.FILE, Context.MODE_PRIVATE)
        private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            when (key) {
                ModeStore.KEY -> onModeChanged()
                "quality" -> if (mode == Wallpapers.Kind.AURORA && hasSurface) applySurfaceSize(force = true)
            }
        }

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            RoyalLog.init(applicationContext)
            mode = if (isPreview) startKind else appliedMode()
            if (mode == Wallpapers.Kind.AURORA && RoyalLog.crashPending()) {
                RoyalLog.log("Aurora crashed last time (stage \"${RoyalLog.lastCrashStage()}\"), back to Spectrum")
                ModeStore.set(applicationContext, Wallpapers.Kind.SPECTRUM)
                mode = Wallpapers.Kind.SPECTRUM
            }
            RoyalLog.log("engine created (preview=$isPreview, mode=${mode.key})")
            modePrefs.registerOnSharedPreferenceChangeListener(listener)
            auroraPrefs.registerOnSharedPreferenceChangeListener(listener)
            if (!isPreview) SwitchWidgetProvider.refresh(applicationContext)
        }

        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)
            hasSurface = true
            startMode()
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            if (mode != Wallpapers.Kind.AURORA) return
            try {
                // e.g. after a rotation the screen shape changed: keep the surface at the chosen fraction of it
                val dm = realMetrics()
                val screenLandscape = dm.widthPixels > dm.heightPixels
                if ((width > height) != screenLandscape) applySurfaceSize(force = true)
            } catch (t: Throwable) {
                RoyalLog.error("surface change handling failed", t)
            }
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
            rotation = Transform.yRotationFor(xOffset)
            spectrum?.setRotation(rotation)
        }

        override fun onDestroy() {
            modePrefs.unregisterOnSharedPreferenceChangeListener(listener)
            auroraPrefs.unregisterOnSharedPreferenceChangeListener(listener)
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
                    applySurfaceSize(force = true)
                    aurora = RoyalRenderThread(applicationContext, surfaceHolder) { handler.post { auroraFailed() } }.also {
                        it.setVisible(isVisible)
                        it.start()
                    }
                } else {
                    restoreFullSize()
                    spectrum = RenderThread(applicationContext, surfaceHolder).also {
                        it.setRotation(rotation)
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
            RoyalLog.error("Aurora stopped, switching back to Spectrum")
            ModeStore.set(applicationContext, Wallpapers.Kind.SPECTRUM)   // the listener swaps the thread
            if (isPreview) { mode = Wallpapers.Kind.SPECTRUM; if (hasSurface) startMode() }   // a preview ignores the listener
        }

        // ---- surface size: Aurora draws on a smaller surface, Spectrum on the full one ----

        private fun realMetrics(): DisplayMetrics {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(dm)
            return dm
        }

        private fun restoreFullSize() {
            if (!fixedActive) return
            fixedActive = false
            wantedW = 0; wantedH = 0
            surfaceHolder.setSizeFromLayout()
        }

        private fun applySurfaceSize(force: Boolean) {
            if (RoyalLog.isDisabled("fixedsize")) return   // switched off after a crash, the renderer scales instead
            val dm = realMetrics()
            val scale = RoyalSettings.scaleFor(RoyalSettings.read(applicationContext).quality)
            val w = ((dm.widthPixels * scale).toInt() and 1.inv()).coerceAtLeast(16)
            val h = ((dm.heightPixels * scale).toInt() and 1.inv()).coerceAtLeast(16)
            if (force || w != wantedW || h != wantedH) {
                // loop guard: never more than 6 size requests within 3 seconds
                val now = android.os.SystemClock.elapsedRealtime()
                if (now - windowStart > 3000) { windowStart = now; requests = 0 }
                if (++requests > 6) { RoyalLog.log("size request loop stopped"); return }
                wantedW = w; wantedH = h
                RoyalLog.stage("fixedsize")
                surfaceHolder.setFixedSize(w, h)
                fixedActive = true
                RoyalLog.log("surface size requested: ${w}x$h")
            }
        }
    }
}

/** The "Aurora" entry of the system wallpaper picker: the same engine, starting in the Aurora look. */
class AuroraWallpaperService : SpectrumWallpaperService() {
    override val startKind: Wallpapers.Kind = Wallpapers.Kind.AURORA
}
