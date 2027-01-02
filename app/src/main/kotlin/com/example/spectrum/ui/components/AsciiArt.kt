package com.example.spectrum.ui.components

import com.example.spectrum.SpectrumStyle
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.sin

/**
 * Compact mathematical Unicode Braille dot-matrix renderer (U+2800..U+28FF).
 * Each monospace character encodes a 2x4 micro-dot grid (8x higher resolution than plain ASCII)
 * with zero bitmaps, tiny code footprint, and crisp Nothing-OS-style dot-matrix visuals.
 */
object BrailleArt {

    private val BIT_LEFT = intArrayOf(0x01, 0x02, 0x04, 0x40)
    private val BIT_RIGHT = intArrayOf(0x08, 0x10, 0x20, 0x80)

    /** Renders the Studio Spectrum card art (49 bins, 11 rows) for the active [SpectrumStyle]. */
    fun renderStudioSpectrum(style: SpectrumStyle = SpectrumStyle.BARS): String = when (style) {
        SpectrumStyle.BARS -> STUDIO_SPECTRUM_BARS
        SpectrumStyle.WAVEFORM -> STUDIO_SPECTRUM_WAVEFORM
        SpectrumStyle.HORIZON -> STUDIO_SPECTRUM_HORIZON
    }

    /** Renders the 2x2 Spectrum widget art (17 bins, 7 rows) for the active [SpectrumStyle]. */
    fun renderWidget2x2Spectrum(style: SpectrumStyle = SpectrumStyle.BARS): String = when (style) {
        SpectrumStyle.BARS -> WIDGET_2X2_SPECTRUM_BARS
        SpectrumStyle.WAVEFORM -> WIDGET_2X2_SPECTRUM_WAVEFORM
        SpectrumStyle.HORIZON -> WIDGET_2X2_SPECTRUM_HORIZON
    }

    /** Wide Studio card art for Aurora: 3 interwoven flowing celestial aurora ribbons + stardust (42x9). */
    val CARD_AURORA_RIBBONS: String = """
⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⢀⠀⠀⠀⠀
⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠈⠀⠂⠀⠀⠀⠀⠀⠀⣈⣬⣤⣤⣤⣄⡀⠀⠀⠀⠀⠀⠀⠀⠄⠀⠀⠀⠀⠐⠀⠄⠀
⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⢀⣀⠁⠀⠀⠀⢨⣴⠾⠛⠉⠁⠀⠉⠙⠻⢶⣄⡀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀
⣄⡠⠀⠄⠀⠀⢀⣨⡶⠟⠛⠛⠛⠷⣦⡿⠋⠁⠀⠀⠀⠀⠀⠀⠀⠀⠀⠉⠻⣦⣄⣀⣤⡶⠾⠶⣧⣤⣀⠀⠀⣠
⣍⣻⣷⣦⣤⣾⠿⠿⢦⣤⣄⣠⣴⠟⠋⠙⢦⡀⠁⠀⠐⠀⠀⠀⠀⠀⠀⠀⠠⣨⠟⠿⣦⣅⣀⣤⣤⣬⣽⣿⣾⣯
⠞⠛⠛⠉⠉⠛⠻⠿⠿⠿⠛⠛⠓⠮⣄⡀⠈⠙⢷⣄⠀⠀⠠⠀⠀⠀⢀⣴⠟⣁⣥⠶⠛⠋⠛⠛⠛⠋⠉⠉⠉⠳
⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠈⠙⠳⠦⣥⣩⣻⢶⣤⣤⣴⣾⣯⠷⠛⠉⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀
⠀⠀⠀⢀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠩⠉⠉⠋⠉⠉⠁⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀
⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠄⠀⠀⠀⠀⠠⠀⠀⠀⠀⠀⠀⠀⠀⠀
""".trimIndent()

    /** Compact 1x1 Spectrum fallback (7x5) for any legacy 1x1 widget instance. */
    val WIDGET_1X1_SPECTRUM: String = """
⠀⡀⡇⡄⡆⠀⠀
⡄⡇⡇⡇⡇⡇⡄
⡷⡷⣿⣿⣿⡷⡷
⠃⡇⡇⡇⡇⡇⠃
⠀⠁⡇⠃⠇⠀⠀
""".trimIndent()

    /** Compact 1x1 Aurora spiral galaxy fallback (7x4) for any legacy 1x1 widget instance. */
    val WIDGET_1X1_AURORA: String by lazy { renderSpiralGalaxy(cols = 7, rows = 4) }

    /** Expanded 2x2 Aurora spiral galaxy (17x7) rendered with Bayer dithering to fill the frame. */
    val WIDGET_2X2_AURORA: String by lazy { renderSpiralGalaxy(cols = 17, rows = 7) }

    private val STUDIO_SPECTRUM_BARS: String = """
⠀⠀⠀⠀⠀⠀⠀⠀⠀⡀⠀⠀⠀⠀⠀⠀⠀⠀⠀⡆⡇⡄⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀
⠀⠀⠀⠀⠀⠀⠀⠀⡆⡇⡇⡀⠀⠀⠀⠀⠀⠀⡆⡇⡇⡇⡄⠀⠀⠀⠀⠀⡀⡆⡄⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀
⠀⠀⠀⠀⠀⠀⠀⡇⡇⡇⡇⡇⡀⠀⠀⠀⠀⡆⡇⡇⡇⡇⡇⡄⠀⠀⠀⡀⡇⡇⡇⡆⠀⠀⠀⠀⡀⡆⡄⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀
⠀⠀⠀⠀⠀⡀⡇⡇⡇⡇⡇⡇⡇⡄⠀⡀⡆⡇⡇⡇⡇⡇⡇⡇⡆⡀⡄⡇⡇⡇⡇⡇⡇⡀⠀⡄⡇⡇⡇⡆⡀⠀⠀⡀⠀⠀⠀⠀⠀
⠀⠀⡀⡄⡆⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡆⡇⡇⡆⡄⡀⠀⠀
⠶⠶⡷⡷⡷⡷⡷⣿⣿⣿⣿⣿⡷⡷⡷⡷⡷⡷⣿⣿⣿⣿⣿⡷⡷⡷⡷⡷⣿⣿⣿⡷⡷⡷⡷⡷⡷⡷⡷⡷⡷⡷⡷⡷⡷⡷⡷⠶⠶
⠀⠀⠁⠃⠇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⠇⡇⡇⠇⠃⠁⠀⠀
⠀⠀⠀⠀⠀⠁⡇⡇⡇⡇⡇⡇⡇⠃⠀⠁⠇⡇⡇⡇⡇⡇⡇⡇⠇⠁⠃⡇⡇⡇⡇⡇⡇⠁⠀⠃⡇⡇⡇⠇⠁⠀⠀⠁⠀⠀⠀⠀⠀
⠀⠀⠀⠀⠀⠀⠀⡇⡇⡇⡇⡇⠁⠀⠀⠀⠀⠇⡇⡇⡇⡇⡇⠃⠀⠀⠀⠁⡇⡇⡇⠇⠀⠀⠀⠀⠁⠇⠃⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀
⠀⠀⠀⠀⠀⠀⠀⠀⠇⡇⡇⠁⠀⠀⠀⠀⠀⠀⠇⡇⡇⡇⠃⠀⠀⠀⠀⠀⠁⠇⠃⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀
⠀⠀⠀⠀⠀⠀⠀⠀⠀⠁⠀⠀⠀⠀⠀⠀⠀⠀⠀⠇⡇⠃⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀
""".trimIndent()

    private val STUDIO_SPECTRUM_WAVEFORM: String = """
⠀⠀⠀⠀⠀⠀⠀⠀⠀⣀⠀⠀⠀⠀⠀⠀⠀⠀⠀⡖⠿⢤⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀
⠀⠀⠀⠀⠀⠀⠀⠀⡖⠏⢽⣀⠀⠀⠀⠀⠀⠀⡖⠇⠅⠽⢤⠀⠀⠀⠀⠀⣀⡶⢤⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀
⠀⠀⠀⠀⠀⠀⠀⡏⠅⠅⠅⢽⣀⠀⠀⠀⠀⡖⠇⠅⠅⠅⠽⢤⠀⠀⠀⣀⡇⠅⠝⢶⠀⠀⠀⠀⣀⡶⢤⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀
⠀⠀⠀⠀⠀⣀⡏⠅⠅⠅⠅⠅⠽⢤⠀⣀⡖⠇⠅⠅⠅⠅⠅⠝⢶⣀⡤⠇⠅⠅⠅⠍⢽⣀⠀⡤⠇⠅⠝⢶⣀⠀⠀⣀⠀⠀⠀⠀⠀
⠀⠀⣀⡤⠖⠇⠅⠅⠅⠅⠅⠅⠅⠍⠍⠅⠅⠅⠅⠅⠅⠅⠅⠅⠅⠅⠅⠅⠅⠅⠅⠅⠅⠍⠍⠅⠅⠅⠅⠅⠝⠖⠏⠝⠶⢤⣀⠀⠀
⠶⠶⠶⠶⠶⠶⠶⣿⣿⣿⣿⣿⠶⠶⠶⠶⠶⠶⣿⣿⣿⣿⣿⠶⠶⠶⠶⠶⣿⣿⣿⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶
⠀⠀⠉⠓⠦⡆⡂⡂⡂⡂⡂⡂⡂⣂⣂⡂⡂⡂⡂⡂⡂⡂⡂⡂⡂⡂⡂⡂⡂⡂⡂⡂⡂⣂⣂⡂⡂⡂⡂⡂⣢⠦⣆⣢⠶⠚⠉⠀⠀
⠀⠀⠀⠀⠀⠉⣇⡂⡂⡂⡂⡂⣲⠚⠀⠉⠧⡆⡂⡂⡂⡂⡂⣢⠾⠉⠓⡆⡂⡂⡂⣂⣺⠉⠀⠓⡆⡂⣢⠾⠉⠀⠀⠉⠀⠀⠀⠀⠀
⠀⠀⠀⠀⠀⠀⠀⣇⡂⡂⡂⣺⠉⠀⠀⠀⠀⠧⡆⡂⡂⡂⣲⠚⠀⠀⠀⠉⡇⡂⣢⠾⠀⠀⠀⠀⠉⠷⠚⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀
⠀⠀⠀⠀⠀⠀⠀⠀⠧⣆⣺⠉⠀⠀⠀⠀⠀⠀⠧⡆⡂⣲⠚⠀⠀⠀⠀⠀⠉⠷⠚⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀
⠀⠀⠀⠀⠀⠀⠀⠀⠀⠉⠀⠀⠀⠀⠀⠀⠀⠀⠀⠧⣶⠚⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀
""".trimIndent()

    private val STUDIO_SPECTRUM_HORIZON: String = """
⠀⠀⠀⠀⠀⠀⠀⠀⠀⡀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠂⠁⠄⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀
⠀⠀⠀⠀⠀⠀⠀⠀⠂⠀⠁⡀⠀⠀⠀⠀⠀⠀⠂⠀⠀⠀⠄⠀⠀⠀⠀⠀⡀⠂⠄⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀
⠀⠀⠀⠀⠀⠀⠀⠁⠀⠀⠀⠀⡀⠀⠀⠀⠀⠂⠀⠀⠀⠀⠀⠄⠀⠀⠀⡀⠀⠀⠀⠂⠀⠀⠀⠀⡀⠂⠄⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀
⠀⠀⠀⠀⠀⡀⠁⠀⠀⠀⠀⠀⠀⠄⠀⡀⠂⠀⠀⠀⠀⠀⠀⠀⠂⡀⠄⠀⠀⠀⠀⠀⠁⡀⠀⠄⠀⠀⠀⠂⡀⠀⠀⡀⠀⠀⠀⠀⠀
⠀⠀⡀⠄⠂⠀⠀⠀⠀⠀⠀⠀⠀⠀⠁⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠁⠀⠀⠀⠀⠀⠀⠂⠁⠀⠂⠄⡀⠀⠀
⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶
⠀⠀⠁⠂⠄⠀⠀⠀⠀⠀⠀⠀⠀⠀⡀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⡀⠀⠀⠀⠀⠀⠀⠄⡀⠀⠄⠂⠁⠀⠀
⠀⠀⠀⠀⠀⠁⡀⠀⠀⠀⠀⠀⠀⠂⠀⠁⠄⠀⠀⠀⠀⠀⠀⠀⠄⠁⠂⠀⠀⠀⠀⠀⡀⠁⠀⠂⠀⠀⠀⠄⠁⠀⠀⠁⠀⠀⠀⠀⠀
⠀⠀⠀⠀⠀⠀⠀⡀⠀⠀⠀⠀⠁⠀⠀⠀⠀⠄⠀⠀⠀⠀⠀⠂⠀⠀⠀⠁⠀⠀⠀⠄⠀⠀⠀⠀⠁⠄⠂⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀
⠀⠀⠀⠀⠀⠀⠀⠀⠄⠀⡀⠁⠀⠀⠀⠀⠀⠀⠄⠀⠀⠀⠂⠀⠀⠀⠀⠀⠁⠄⠂⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀
⠀⠀⠀⠀⠀⠀⠀⠀⠀⠁⠀⠀⠀⠀⠀⠀⠀⠀⠀⠄⡀⠂⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀⠀
""".trimIndent()

    private val WIDGET_2X2_SPECTRUM_BARS: String = """
⠀⠀⠀⡀⡆⠀⠀⠀⡇⡄⠀⠀⠀⡀⠀⠀⠀
⠀⠀⡄⡇⡇⡇⡀⡆⡇⡇⡄⠀⡆⡇⡄⠀⠀
⡀⡆⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡆⡀
⡷⡷⡷⣿⣿⣿⡷⡷⣿⣿⡷⡷⡷⣿⡷⡷⡷
⠁⠇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⡇⠇⠁
⠀⠀⠃⡇⡇⡇⠁⠇⡇⡇⠃⠀⠇⡇⠃⠀⠀
⠀⠀⠀⠁⠇⠀⠀⠀⡇⠃⠀⠀⠀⠁⠀⠀⠀
""".trimIndent()

    private val WIDGET_2X2_SPECTRUM_WAVEFORM: String = """
⠀⠀⠀⣀⣶⠀⠀⠀⡿⢤⠀⠀⠀⣀⠀⠀⠀
⠀⠀⡤⠇⠍⢽⣀⡖⠇⠽⢤⠀⡖⠿⢤⠀⠀
⣀⡖⠇⠅⠅⠅⠅⠅⠅⠅⠍⠍⠅⠅⠝⢶⣀
⠶⠶⠶⣿⣿⣿⠶⠶⣿⣿⠶⠶⠶⣿⠶⠶⠶
⠉⠧⡆⡂⡂⡂⡂⡂⡂⡂⣂⣂⡂⡂⣢⠾⠉
⠀⠀⠓⡆⣂⣺⠉⠧⡆⣲⠚⠀⠧⣶⠚⠀⠀
⠀⠀⠀⠉⠿⠀⠀⠀⣷⠚⠀⠀⠀⠉⠀⠀⠀
""".trimIndent()

    private val WIDGET_2X2_SPECTRUM_HORIZON: String = """
⠀⠀⠀⡀⠂⠀⠀⠀⠁⠄⠀⠀⠀⡀⠀⠀⠀
⠀⠀⠄⠀⠀⠁⡀⠂⠀⠀⠄⠀⠂⠀⠄⠀⠀
⡀⠂⠀⠀⠀⠀⠀⠀⠀⠀⠀⠁⠀⠀⠀⠂⡀
⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶⠶
⠁⠄⠀⠀⠀⠀⠀⠀⠀⠀⠀⡀⠀⠀⠀⠄⠁
⠀⠀⠂⠀⠀⡀⠁⠄⠀⠀⠂⠀⠄⠀⠂⠀⠀
⠀⠀⠀⠁⠄⠀⠀⠀⡀⠂⠀⠀⠀⠁⠀⠀⠀
""".trimIndent()

    /**
     * Renders a tilted 2-arm logarithmic spiral galaxy with a bright galactic nucleus
     * and subtle deep-space pinpoint stars in crisp Unicode Braille dot-matrix.
     * Tuned to fill the full 17x7 (34x28 dot) 2x2 Aurora widget vertically and diagonally.
     */
    fun renderSpiralGalaxy(cols: Int, rows: Int): String {
        val w = cols * 2
        val h = rows * 4
        val grid = BooleanArray(w * h)
        val cx = (w - 1) * 0.5
        val cy = (h - 1) * 0.5
        val rx = w * 0.47
        val ry = h * 0.47
        val tilt = -0.42
        val cosT = cos(tilt)
        val sinT = sin(tilt)

        val bayer = floatArrayOf(0.18f, 0.68f, 0.88f, 0.42f)

        for (y in 0 until h) {
            for (x in 0 until w) {
                val nx = (x - cx) / rx
                val ny = (y - cy) / ry

                val gx = nx * cosT - ny * sinT
                val gy = (nx * sinT + ny * cosT) * 1.15
                val r = hypot(gx, gy)
                val theta = atan2(gy, gx)

                val core = exp(-(r * r) / 0.068)

                var armIntensity = 0.0
                if (r in 0.05..1.12) {
                    val spiralAngle = 3.15 * ln(r + 0.17)
                    for (arm in 0..1) {
                        val target = spiralAngle + arm * PI
                        var diff = (theta - target) % (2.0 * PI)
                        if (diff > PI) diff -= 2.0 * PI
                        if (diff < -PI) diff += 2.0 * PI
                        val width = 0.36 + 0.18 * r
                        val ridge = exp(-(diff * diff) / (2.0 * width * width))
                        val radialFade = exp(-((r - 0.38) * (r - 0.38)) / 0.38)
                        val v = ridge * radialFade * 1.05
                        if (v > armIntensity) armIntensity = v
                    }
                }

                val halo = 0.24 * exp(-(r * r) / 0.42)
                val edgeFade = if (y == 0 || y == h - 1) 0.72 else 1.0
                val brightness = ((core * 1.3 + armIntensity + halo) * edgeFade).coerceIn(0.0, 1.0)
                val threshold = bayer[(y and 1) * 2 + (x and 1)]

                val hash = ((x * 73856093) xor (y * 19349663)) and 0x7FFFFFFF
                val isStar = w >= 28 && r > 0.68 && (hash % 137 == 0)

                if (brightness > threshold || isStar) {
                    grid[y * w + x] = true
                }
            }
        }
        return encodeGrid(grid, cols, rows)
    }

    private fun encodeGrid(grid: BooleanArray, cols: Int, rows: Int): String {
        val w = cols * 2
        val sb = StringBuilder((cols + 1) * rows)
        for (r in 0 until rows) {
            if (r > 0) sb.append('\n')
            val baseY = r * 4
            for (c in 0 until cols) {
                val baseX = c * 2
                var mask = 0
                for (dy in 0 until 4) {
                    val rowOff = (baseY + dy) * w + baseX
                    if (grid[rowOff]) mask = mask or BIT_LEFT[dy]
                    if (grid[rowOff + 1]) mask = mask or BIT_RIGHT[dy]
                }
                sb.append((0x2800 + mask).toChar())
            }
        }
        return sb.toString()
    }
}
