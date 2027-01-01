package com.example.spectrum

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Spektrem settings (gear icon in the wallpaper picker, or from the app): minimalist visual style,
 * color theme, bar density, glow, smoothing, peak caps, scroll tilt, frequency balance, and optional
 * 16-bit playback capture. Changes apply live to the running wallpaper.
 */
class DiagnosticsActivity : Activity() {
    private var current = TuningStore.DEFAULTS
    private val defaults = TuningStore.DEFAULTS
    private lateinit var controlsSlot: LinearLayout
    private lateinit var audioStatusText: TextView
    private lateinit var audioCaptureButton: Button
    private lateinit var switchButton: Button
    private val accent = Ui.SPECTRUM
    private val barCounts = listOf(32, 48, 64)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        current = TuningStore.read(this)
        screen("Spektrem settings", "Changes apply live to the wallpaper") {
            controlsSlot = LinearLayout(this@DiagnosticsActivity).apply { orientation = LinearLayout.VERTICAL }
            add(controlsSlot, 0)
            renderControls()

            add(sectionTitle("Audio capture"), 0)
            val audioCard = card()
            audioCard.addView(label(
                "Uses 8-bit Visualizer by default. Enable 16-bit playback capture for cleaner dynamics and zero quantization noise.",
                12.5f, Ui.MUTED
            ))
            audioStatusText = label("", 12.5f, Ui.MUTED)
            audioCard.add(audioStatusText, 6)
            audioCaptureButton = secondaryButton("") {
                if (PlaybackCaptureHub.active) {
                    PlaybackCaptureService.stop(this@DiagnosticsActivity)
                    refreshAudioCard()
                } else {
                    startActivity(Intent(this@DiagnosticsActivity, PlaybackCaptureActivity::class.java))
                }
            }
            audioCard.add(audioCaptureButton, 10)
            add(audioCard, 0)

            add(secondaryButton("Reset Spektrem to defaults") {
                current = TuningStore.DEFAULTS
                save()
                renderControls()
            }, 14)

            switchButton = primaryButton("Switch to Spektrem now", accent) {
                startActivity(Intent(this@DiagnosticsActivity, SetupActivity::class.java).putExtra(SetupActivity.EXTRA_TARGET, "spectrum"))
            }
            add(switchButton, 16)
            add(secondaryButton("Audio test and help") {
                startActivity(Intent(this@DiagnosticsActivity, HelpActivity::class.java))
            }, 10)
        }
    }

    override fun onResume() {
        super.onResume()
        if (::switchButton.isInitialized) refreshSwitchButton()
        if (::audioStatusText.isInitialized) refreshAudioCard()
    }

    private fun save() = TuningStore.write(this, current)

    private fun refreshAudioCard() {
        val active = PlaybackCaptureHub.active
        audioStatusText.text = "Status: ${PlaybackCaptureHub.status}"
        audioStatusText.setTextColor(if (active) accent else Ui.MUTED)
        audioCaptureButton.text = if (active) "Stop 16-bit playback capture" else "Enable 16-bit playback capture"
    }

    private fun refreshSwitchButton() {
        val active = Wallpapers.isActive(this) && ModeStore.get(this) == Wallpapers.Kind.SPECTRUM
        if (active) {
            switchButton.text = "Spektrem is active on home screen"
            switchButton.isEnabled = false
            switchButton.alpha = 0.65f
        } else {
            switchButton.text = if (Wallpapers.isActive(this)) "Switch to Spektrem now" else "Apply Spektrem"
            switchButton.isEnabled = true
            switchButton.alpha = 1f
        }
    }

    private fun renderControls() {
        controlsSlot.removeAllViews()
        val c = current

        // ---- Style ----
        controlsSlot.addView(sectionTitle("Style"))
        val styleCard = card()
        val styles = SpectrumStyle.entries
        val styleHint = label(c.style.summary, 12f, Ui.MUTED)
        styleCard.addView(segmented(styles.map { it.label }, styles.indexOf(c.style), accent) { idx ->
            current = current.copy(style = styles[idx])
            save()
            styleHint.text = current.style.summary
        })
        styleCard.add(styleHint, 8)

        styleCard.add(label("Idle animation", 15f), 12)
        val idleStyles = IdleStyle.entries
        val idleHint = label(c.idleStyle.summary, 12f, Ui.MUTED)
        styleCard.add(segmented(idleStyles.map { it.label }, idleStyles.indexOf(c.idleStyle), accent) { idx ->
            current = current.copy(idleStyle = idleStyles[idx])
            save()
            idleHint.text = current.idleStyle.summary
        }, 6)
        styleCard.add(idleHint, 6)
        controlsSlot.addView(styleCard)

        // ---- Color Theme ----
        controlsSlot.addView(sectionTitle("Color theme"))
        val themeCard = card()
        val themes = SpectrumTheme.entries
        val chips = chipRow(themes.map { it.label }, accent) { idx ->
            current = current.copy(theme = themes[idx])
            save()
        }
        chips.select(themes.indexOf(c.theme))
        themeCard.addView(chips.view)
        themeCard.add(label("Pure OLED black background with a luminous gradient from core to edge.", 12f, Ui.MUTED), 8)
        controlsSlot.addView(themeCard)

        // ---- Geometry & Motion ----
        controlsSlot.addView(sectionTitle("Geometry & motion"))
        val lookCard = card()
        lookCard.addView(label("Bar density", 15f))
        val barIdx = barCounts.indexOf(c.barCount).coerceAtLeast(0)
        lookCard.add(segmented(barCounts.map { "$it bars" }, barIdx, accent) { idx ->
            current = current.copy(barCount = barCounts[idx])
            save()
        }, 6)

        lookCard.addView(sliderRow(
            "Height", "Maximum vertical span on screen.",
            30, 100, c.heightPct, "%", accent, step = 5, defaultValue = defaults.heightPct
        ) {
            current = current.copy(heightPct = it); save()
        })
        lookCard.addView(sliderRow(
            "Smoothness", "0% = snappy transients, 100% = calm gliding decay.",
            0, 100, c.smoothnessPct, "%", accent, step = 5, defaultValue = defaults.smoothnessPct
        ) {
            current = current.copy(smoothnessPct = it); save()
        })
        lookCard.addView(sliderRow(
            "Glow", "0% = crisp flat minimalist, higher = soft luminous halo.",
            0, 100, c.glowPct, "%", accent, step = 5, defaultValue = defaults.glowPct
        ) {
            current = current.copy(glowPct = it); save()
        })

        lookCard.add(label("Peak caps (Bars style)", 15f), 8)
        lookCard.add(segmented(listOf("On", "Off"), if (c.showPeaks) 0 else 1, accent) { idx ->
            current = current.copy(showPeaks = idx == 0); save()
        }, 6)

        lookCard.add(label("Page-swipe spin", 15f), 12)
        lookCard.add(segmented(listOf("On", "Off"), if (c.scrollTilt) 0 else 1, accent) { idx ->
            current = current.copy(scrollTilt = idx == 0); save()
        }, 6)
        lookCard.add(label("Spins 360° with a 2× zoom sweep on each page swipe while keeping all bars in place.", 12f, Ui.MUTED), 4)
        controlsSlot.addView(lookCard)

        // ---- Frequency Balance ----
        controlsSlot.addView(sectionTitle("Frequency balance"))
        val balanceCard = card()
        balanceCard.addView(sliderRow(
            "Bass", "Low end on the left (45–220 Hz).",
            0, 200, c.bassPct, "%", accent, step = 5, defaultValue = defaults.bassPct
        ) {
            current = current.copy(bassPct = it); save()
        })
        balanceCard.addView(sliderRow(
            "Vocals & mids", "Voices and instruments in the center (380 Hz–3 kHz).",
            0, 200, c.vocalPct, "%", accent, step = 5, defaultValue = defaults.vocalPct
        ) {
            current = current.copy(vocalPct = it); save()
        })
        balanceCard.addView(sliderRow(
            "Treble", "Hi-hats and highs on the right (5.5–12 kHz).",
            0, 200, c.treblePct, "%", accent, step = 5, defaultValue = defaults.treblePct
        ) {
            current = current.copy(treblePct = it); save()
        })
        controlsSlot.addView(balanceCard)
    }
}
