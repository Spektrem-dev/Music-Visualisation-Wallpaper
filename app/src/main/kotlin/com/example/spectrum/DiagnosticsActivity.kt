package com.example.spectrum

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Spectrum settings (gear icon in the wallpaper picker, or from the app): Auto / Classic mode, the balance
 * sliders and the look sliders. Changes apply to the running wallpaper within half a second. The audio test
 * lives in Help & diagnostics.
 */
class DiagnosticsActivity : Activity() {
    private var current = TuningStore.DEFAULTS
    private val defaults = TuningStore.DEFAULTS.tuning
    private lateinit var modeHint: TextView
    private lateinit var sliders: LinearLayout
    private lateinit var resetButton: View
    private lateinit var switchButton: Button
    private val accent = Ui.SPECTRUM

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        current = TuningStore.read(this)
        screen("Spectrum settings", "Changes reach the wallpaper within half a second") {
            add(sectionTitle("Mode"), 4)
            val modeCard = card()
            modeCard.addView(segmented(listOf("Auto", "Classic"), if (current.auto) 0 else 1, accent) {
                current = current.copy(auto = it == 0); save(); modeHint.text = modeText(); updateVisibility()
            })
            modeHint = label(modeText(), 12f, Ui.MUTED)
            modeCard.add(modeHint, 8)
            add(modeCard, 0)

            sliders = LinearLayout(this@DiagnosticsActivity).apply { orientation = LinearLayout.VERTICAL }
            add(sliders, 0)
            renderSliders()

            resetButton = secondaryButton("Reset balance and look") {
                current = TuningStore.DEFAULTS.copy(auto = current.auto)
                save(); renderSliders()
            }
            add(resetButton, 14)
            updateVisibility()

            switchButton = primaryButton("Switch to Spectrum now", accent) {
                startActivity(Intent(this@DiagnosticsActivity, SetupActivity::class.java).putExtra(SetupActivity.EXTRA_TARGET, "spectrum"))
            }
            add(switchButton, 20)
            add(secondaryButton("Audio test and help") {
                startActivity(Intent(this@DiagnosticsActivity, HelpActivity::class.java))
            }, 10)
        }
    }

    override fun onResume() {
        super.onResume()
        if (::switchButton.isInitialized) refreshSwitchButton()
    }

    private fun refreshSwitchButton() {
        val active = Wallpapers.isActive(this) && ModeStore.get(this) == Wallpapers.Kind.SPECTRUM
        if (active) {
            switchButton.text = "Spectrum is active on home screen"
            switchButton.isEnabled = false
            switchButton.alpha = 0.65f
        } else {
            switchButton.text = if (Wallpapers.isActive(this)) "Switch to Spectrum now" else "Apply Spectrum"
            switchButton.isEnabled = true
            switchButton.alpha = 1f
        }
    }

    private fun modeText() =
        if (current.auto) "Auto: bass on the left, vocals in the middle, treble on the right, balanced by the sliders below. Bars always keep the same width."
        else "Classic is the original Spectrum 2.0 wallpaper, exactly as it was. There is nothing to adjust."

    private fun save() = TuningStore.write(this, current)

    /** Classic is the original wallpaper and has nothing to tune; the sliders belong to Auto only. */
    private fun updateVisibility() {
        val v = if (current.auto) View.VISIBLE else View.GONE
        sliders.visibility = v
        resetButton.visibility = v
    }

    private fun renderSliders() {
        sliders.removeAllViews()
        val t = current.tuning
        sliders.addView(sectionTitle("Balance (Auto mode)"))
        val balanceCard = card()
        balanceCard.addView(sliderRow(
            "Bass height", "100% = neutral, 25% = a quarter as tall.",
            0, 200, t.bassPct.toInt(), "%", accent, step = 5, defaultValue = defaults.bassPct.toInt()
        ) {
            current = current.copy(tuning = current.tuning.copy(bassPct = it.toFloat())); save()
        })
        balanceCard.addView(sliderRow(
            "Vocals height", "Voices and instruments in the middle.",
            0, 200, t.vocalPct.toInt(), "%", accent, step = 5, defaultValue = defaults.vocalPct.toInt()
        ) {
            current = current.copy(tuning = current.tuning.copy(vocalPct = it.toFloat())); save()
        })
        balanceCard.addView(sliderRow(
            "Treble height", "Hi-hats and highs on the right.",
            0, 200, t.treblePct.toInt(), "%", accent, step = 5, defaultValue = defaults.treblePct.toInt()
        ) {
            current = current.copy(tuning = current.tuning.copy(treblePct = it.toFloat())); save()
        })
        sliders.addView(balanceCard)

        sliders.addView(sectionTitle("Look"))
        val lookCard = card()
        lookCard.addView(sliderRow(
            "Contrast", "100% = spiky like the original, lower = fuller bars.",
            40, 100, Math.round(t.contrast * 100), "%", accent, step = 5, defaultValue = Math.round(defaults.contrast * 100)
        ) {
            current = current.copy(tuning = current.tuning.copy(contrast = it / 100f)); save()
        })
        lookCard.addView(sliderRow(
            "Height", "How tall the bars can grow.",
            150, 800, t.heightUnits.toInt(), "", accent, step = 25, defaultValue = defaults.heightUnits.toInt()
        ) {
            current = current.copy(tuning = current.tuning.copy(heightUnits = it.toFloat())); save()
        })
        sliders.addView(lookCard)
    }
}
