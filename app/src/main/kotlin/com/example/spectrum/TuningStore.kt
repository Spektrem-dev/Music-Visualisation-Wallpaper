package com.example.spectrum

import android.content.Context

/** Minimalist visual styles for Spektrem. */
enum class SpectrumStyle(val key: String, val label: String, val shaderMode: Float, val summary: String) {
    BARS("bars", "Bars", 0f, "Crisp mirrored geometric bars with optional peak caps."),
    WAVEFORM("wave", "Waveform", 1f, "Smooth mirrored frequency wave with a clean luminous ridge."),
    HORIZON("horizon", "Horizon", 2f, "Ultra-minimal floating ticks hovering along a thin horizon line.");

    companion object {
        fun fromKey(key: String?): SpectrumStyle =
            entries.firstOrNull { it.key == key } ?: BARS
    }
}

/** Idle animation style when no music is playing. */
enum class IdleStyle(val key: String, val label: String, val summary: String) {
    MODERN("modern", "Modern", "Calm, low-key spectrum movement centered on the horizon."),
    LEGACY("legacy", "Legacy", "Classic Spectrum squiggly ribbon waving organically across the screen.");

    companion object {
        fun fromKey(key: String?): IdleStyle =
            entries.firstOrNull { it.key == key } ?: MODERN
    }
}

/** Curated OLED-friendly color palettes (pure black background, bright core -> colored edge). */
enum class SpectrumTheme(
    val key: String,
    val label: String,
    val coreR: Float,
    val coreG: Float,
    val coreB: Float,
    val edgeR: Float,
    val edgeG: Float,
    val edgeB: Float,
) {
    ICE("ice", "Ice", 0.96f, 0.99f, 1.00f, 0.24f, 0.66f, 1.00f),
    MONO("mono", "Mono", 1.00f, 1.00f, 1.00f, 0.56f, 0.60f, 0.66f),
    EMBER("ember", "Ember", 1.00f, 0.95f, 0.86f, 1.00f, 0.42f, 0.26f),
    MINT("mint", "Mint", 0.92f, 1.00f, 0.97f, 0.22f, 0.82f, 0.68f),
    VIOLET("violet", "Violet", 0.96f, 0.93f, 1.00f, 0.58f, 0.36f, 1.00f);

    companion object {
        fun fromKey(key: String?): SpectrumTheme =
            entries.firstOrNull { it.key == key } ?: ICE
    }
}

/** Immutable configuration for the rebuilt Spektrem wallpaper. */
data class SpectrumConfig(
    val style: SpectrumStyle = SpectrumStyle.BARS,
    val idleStyle: IdleStyle = IdleStyle.LEGACY,
    val theme: SpectrumTheme = SpectrumTheme.ICE,
    val barCount: Int = 64,
    val heightPct: Int = 70,
    val smoothnessPct: Int = 60,
    val glowPct: Int = 35,
    val showPeaks: Boolean = true,
    val scrollTilt: Boolean = true,
    val bassPct: Int = 85,
    val vocalPct: Int = 115,
    val treblePct: Int = 110,
) {
    fun normalized(): SpectrumConfig = copy(
        barCount = when {
            barCount <= 36 -> 32
            barCount <= 56 -> 48
            else -> 64
        },
        heightPct = heightPct.coerceIn(30, 100),
        smoothnessPct = smoothnessPct.coerceIn(0, 100),
        glowPct = glowPct.coerceIn(0, 100),
        bassPct = bassPct.coerceIn(0, 200),
        vocalPct = vocalPct.coerceIn(0, 200),
        treblePct = treblePct.coerceIn(0, 200),
    )
}

/** Settings shared by the wallpaper service and the Spektrem settings screen (same process, SharedPreferences). */
object TuningStore {
    const val FILE = "spectrum_tuning"
    private const val KEY_VERSION = "v4_legacy64_defaults"

    val DEFAULTS = SpectrumConfig()

    fun read(context: Context): SpectrumConfig {
        val p = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        if (!p.getBoolean(KEY_VERSION, false)) {
            // One-time migration from legacy v1/v2 slider values to clean v3 defaults.
            p.edit()
                .clear()
                .putBoolean(KEY_VERSION, true)
                .apply()
            return DEFAULTS
        }
        return SpectrumConfig(
            style = SpectrumStyle.fromKey(p.getString("style", DEFAULTS.style.key)),
            idleStyle = IdleStyle.fromKey(p.getString("idle_style", DEFAULTS.idleStyle.key)),
            theme = SpectrumTheme.fromKey(p.getString("theme", DEFAULTS.theme.key)),
            barCount = p.getInt("bar_count", DEFAULTS.barCount),
            heightPct = p.getInt("height_pct", DEFAULTS.heightPct),
            smoothnessPct = p.getInt("smoothness_pct", DEFAULTS.smoothnessPct),
            glowPct = p.getInt("glow_pct", DEFAULTS.glowPct),
            showPeaks = p.getBoolean("show_peaks", DEFAULTS.showPeaks),
            scrollTilt = p.getBoolean("scroll_tilt", DEFAULTS.scrollTilt),
            bassPct = p.getInt("bass_pct", DEFAULTS.bassPct),
            vocalPct = p.getInt("vocal_pct", DEFAULTS.vocalPct),
            treblePct = p.getInt("treble_pct", DEFAULTS.treblePct),
        ).normalized()
    }

    fun write(context: Context, config: SpectrumConfig) {
        val c = config.normalized()
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_VERSION, true)
            .putString("style", c.style.key)
            .putString("idle_style", c.idleStyle.key)
            .putString("theme", c.theme.key)
            .putInt("bar_count", c.barCount)
            .putInt("height_pct", c.heightPct)
            .putInt("smoothness_pct", c.smoothnessPct)
            .putInt("glow_pct", c.glowPct)
            .putBoolean("show_peaks", c.showPeaks)
            .putBoolean("scroll_tilt", c.scrollTilt)
            .putInt("bass_pct", c.bassPct)
            .putInt("vocal_pct", c.vocalPct)
            .putInt("treble_pct", c.treblePct)
            .apply()
    }
}
