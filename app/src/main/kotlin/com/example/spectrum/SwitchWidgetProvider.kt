package com.example.spectrum

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import com.example.spectrum.aurora.gl.AuroraDiagnostics
import com.example.spectrum.ui.components.BrailleArt
import com.example.spectrum.ui.theme.PrismColors

/**
 * Single minimalist Unicode Braille switching widget (2x2 default, compact fallback for legacy 1x1).
 *  - Adapts automatically to system Dark Mode and Light Mode (via drawable-night/ + values-night/ + API 31+ setColorInt).
 *  - Spectrum active: Braille mirrored equalizer tinted to the user's selected SpectrumTheme.
 *  - Aurora active: Braille spiral galaxy rendered in Aurora's celestial multi-color rainbow.
 *  - Tapping flips Spectrum <-> Aurora instantly via direct broadcast (zero window flicker, zero toast).
 */
class SwitchWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        for (id in ids) {
            manager.updateAppWidget(id, buildViews(context, manager.getAppWidgetOptions(id)))
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        manager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        manager.updateAppWidget(appWidgetId, buildViews(context, newOptions))
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_TOGGLE_WALLPAPER) {
            handleToggle(context)
        }
    }

    companion object {
        const val ACTION_TOGGLE_WALLPAPER = "com.example.spectrum.ACTION_TOGGLE_WALLPAPER"

        private const val COLOR_SUB_DARK = 0xFF9090A8.toInt()
        private const val COLOR_SUB_LIGHT = 0xFF5A5A70.toInt()
        private const val COLOR_AURORA_BASE_DARK = 0xFFF4F4FA.toInt()
        private const val COLOR_AURORA_BASE_LIGHT = 0xFF181822.toInt()

        private fun isNightMode(context: Context): Boolean {
            val mask = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            return mask == Configuration.UI_MODE_NIGHT_YES
        }

        internal fun buildViews(context: Context, options: Bundle?): RemoteViews {
            val isDark = isNightMode(context)
            val applied = Wallpapers.isActive(context)
            val current = ModeStore.get(context)
            val isSpectrum = current == Wallpapers.Kind.SPECTRUM
            val specConfig = TuningStore.read(context)
            val specDark = PrismColors.spectrumArgb(specConfig.theme, isDark = true)
            val specLight = PrismColors.spectrumArgb(specConfig.theme, isDark = false)

            // Detect 2x2 vs legacy compact 1x1 cell bounds
            val minW = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0) ?: 0
            val minH = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0) ?: 0
            val isLarge = minW >= 110 && minH >= 110

            val rawArt = when {
                isLarge && isSpectrum -> BrailleArt.renderWidget2x2Spectrum(style = specConfig.style)
                isLarge -> BrailleArt.WIDGET_2X2_AURORA
                isSpectrum -> BrailleArt.WIDGET_1X1_SPECTRUM
                else -> BrailleArt.WIDGET_1X1_AURORA
            }

            val views = RemoteViews(context.packageName, R.layout.widget_switch)

            // Always reset base text color on both branches to prevent previous Spectrum/Aurora tint overlap
            if (!isSpectrum) {
                val stops = if (isDark) PrismColors.AuroraRainbowArgb else PrismColors.AuroraRainbowLightArgb
                setAdaptiveTextColor(views, R.id.widget_ascii, COLOR_AURORA_BASE_LIGHT, COLOR_AURORA_BASE_DARK, isDark)
                views.setTextViewText(R.id.widget_ascii, buildRainbowSpannable(rawArt, stops))
            } else {
                setAdaptiveTextColor(views, R.id.widget_ascii, specLight, specDark, isDark)
                views.setTextViewText(R.id.widget_ascii, rawArt)
            }
            views.setTextViewTextSize(
                R.id.widget_ascii,
                TypedValue.COMPLEX_UNIT_SP,
                if (isLarge) 10.2f else if (isSpectrum) 8.6f else 9.5f
            )

            if (isLarge) {
                views.setViewVisibility(R.id.widget_label, View.VISIBLE)
                val labelText = current.label.uppercase()
                if (!isSpectrum) {
                    val stops = if (isDark) PrismColors.AuroraRainbowArgb else PrismColors.AuroraRainbowLightArgb
                    setAdaptiveTextColor(views, R.id.widget_label, COLOR_AURORA_BASE_LIGHT, COLOR_AURORA_BASE_DARK, isDark)
                    views.setTextViewText(R.id.widget_label, buildRainbowSpannable(labelText, stops))
                } else {
                    setAdaptiveTextColor(views, R.id.widget_label, specLight, specDark, isDark)
                    views.setTextViewText(R.id.widget_label, labelText)
                }
                views.setViewVisibility(R.id.widget_sub, View.VISIBLE)
                setAdaptiveTextColor(views, R.id.widget_sub, COLOR_SUB_LIGHT, COLOR_SUB_DARK, isDark)
                views.setTextViewText(
                    R.id.widget_sub,
                    if (applied) "TAP TO SWITCH ⇄" else "TAP TO APPLY"
                )
            } else {
                views.setViewVisibility(R.id.widget_label, View.GONE)
                views.setViewVisibility(R.id.widget_sub, View.GONE)
            }

            val toggleIntent = Intent(context, SwitchWidgetProvider::class.java).setAction(ACTION_TOGGLE_WALLPAPER)
            val pi = PendingIntent.getBroadcast(
                context,
                100,
                toggleIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, pi)
            return views
        }

        private fun setAdaptiveTextColor(
            views: RemoteViews,
            viewId: Int,
            lightColor: Int,
            darkColor: Int,
            isDark: Boolean
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                views.setColorInt(viewId, "setTextColor", lightColor, darkColor)
            } else {
                views.setTextColor(viewId, if (isDark) darkColor else lightColor)
            }
        }

        /** Smooth diagonal rainbow gradient across non-empty Unicode Braille / label characters. */
        private fun buildRainbowSpannable(text: String, stops: IntArray): SpannableString {
            val span = SpannableString(text)
            val lines = text.split('\n')
            val maxRows = (lines.size - 1).coerceAtLeast(1)
            val maxCols = (lines.maxOfOrNull { it.length }?.minus(1) ?: 1).coerceAtLeast(1)

            var idx = 0
            for (r in lines.indices) {
                val line = lines[r]
                for (c in line.indices) {
                    val ch = line[c]
                    if (ch != '\u2800' && ch != ' ') {
                        val t = ((c.toFloat() / maxCols) * 0.72f + (r.toFloat() / maxRows) * 0.28f)
                            .coerceIn(0f, 1f)
                        val color = samplePalette(stops, t)
                        span.setSpan(ForegroundColorSpan(color), idx, idx + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    idx++
                }
                idx++ // newline
            }
            return span
        }

        private fun samplePalette(stops: IntArray, t: Float): Int {
            val scaled = t * (stops.size - 1)
            val i = scaled.toInt().coerceIn(0, stops.size - 2)
            val f = scaled - i
            val a = stops[i]
            val b = stops[i + 1]
            val r = (Color.red(a) + (Color.red(b) - Color.red(a)) * f).toInt()
            val g = (Color.green(a) + (Color.green(b) - Color.green(a)) * f).toInt()
            val bl = (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * f).toInt()
            return Color.rgb(r, g, bl)
        }

        private fun handleToggle(context: Context) {
            val app = context.applicationContext
            AuroraDiagnostics.init(app)
            if (Wallpapers.isActive(app)) {
                val next = ModeStore.get(app).other()
                if (next == Wallpapers.Kind.AURORA) {
                    AuroraDiagnostics.clearCrashPending()
                }
                ModeStore.set(app, next)
                refresh(app)
            } else {
                val current = ModeStore.get(app)
                val setup = Intent(app, SetupActivity::class.java)
                    .putExtra(SetupActivity.EXTRA_TARGET, current.key)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                app.startActivity(setup)
            }
        }

        /** Redraws every placed switching widget (respecting dark/light mode and widget size). */
        fun refresh(context: Context) {
            try {
                val app = context.applicationContext
                val manager = AppWidgetManager.getInstance(app)
                val ids = manager.getAppWidgetIds(ComponentName(app, SwitchWidgetProvider::class.java))
                for (id in ids) {
                    manager.updateAppWidget(id, buildViews(app, manager.getAppWidgetOptions(id)))
                }
            } catch (e: Exception) {
                AuroraDiagnostics.error("widget refresh failed", e)
            }
        }
    }
}
