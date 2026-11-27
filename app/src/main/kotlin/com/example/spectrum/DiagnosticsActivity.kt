package com.example.spectrum

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Spectrum settings (gear icon in the wallpaper picker, or from the app): Auto / Classic mode, the balance
 * sliders and the look sliders. Changes apply to the running wallpaper within half a second. The audio test
 * lives in Help & diagnostics.
 */
class DiagnosticsActivity : Activity() {
    private var current = TuningStore.DEFAULTS
    private lateinit var modeHint: TextView
    private lateinit var sliders: LinearLayout
    private lateinit var resetButton: android.view.View
    private val accent = Ui.SPECTRUM

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        current = TuningStore.read(this)
        screen("Spectrum settings", "Changes reach the wallpaper within half a second") {
            add(sectionTitle("Mode"), 4)
            add(segmented(listOf("Auto", "Classic"), if (current.auto) 0 else 1, accent) {
                current = current.copy(auto = it == 0); save(); modeHint.text = modeText(); updateVisibility()
            }, 0)
            modeHint = label(modeText(), 12f, Ui.MUTED)
            add(modeHint, 6)

            sliders = LinearLayout(this@DiagnosticsActivity).apply { orientation = LinearLayout.VERTICAL }
            add(sliders, 0)
            renderSliders()

            resetButton = secondaryButton("Reset balance and look") {
                current = TuningStore.DEFAULTS.copy(auto = current.auto)
                save(); renderSliders()
            }
            add(resetButton, 18)
            updateVisibility()
            add(secondaryButton("Audio test and help") {
                startActivity(Intent(this@DiagnosticsActivity, HelpActivity::class.java))
            }, 10)
        }
    }

    private fun modeText() =
        if (current.auto) "Auto: bass on the left, vocals in the middle, treble on the right, balanced by the sliders below. Bars always keep the same width."
        else "Classic is the original wallpaper, exactly as it was. There is nothing to adjust."

    private fun save() = TuningStore.write(this, current)

    /** Classic is the original wallpaper and has nothing to tune; the sliders belong to Auto only. */
    private fun updateVisibility() {
        val v = if (current.auto) android.view.View.VISIBLE else android.view.View.GONE
        sliders.visibility = v
        resetButton.visibility = v
    }

    private fun renderSliders() {
        sliders.removeAllViews()
        val t = current.tuning
        sliders.addView(sectionTitle("Balance (Auto mode)"))
        sliders.addView(sliderRow("Bass height", "100% = neutral, 25% = a quarter as tall.", 0, 200, t.bassPct.toInt(), "%", accent, step = 5) {
            current = current.copy(tuning = current.tuning.copy(bassPct = it.toFloat())); save()
        })
        sliders.addView(sliderRow("Vocals height", "Voices and instruments in the middle.", 0, 200, t.vocalPct.toInt(), "%", accent, step = 5) {
            current = current.copy(tuning = current.tuning.copy(vocalPct = it.toFloat())); save()
        })
        sliders.addView(sliderRow("Treble height", "Hi-hats and highs on the right.", 0, 200, t.treblePct.toInt(), "%", accent, step = 5) {
            current = current.copy(tuning = current.tuning.copy(treblePct = it.toFloat())); save()
        })
        sliders.addView(sectionTitle("Look"))
        sliders.addView(sliderRow("Contrast", "100% = spiky like the original, lower = fuller bars.", 40, 100, Math.round(t.contrast * 100), "%", accent, step = 5) {
            current = current.copy(tuning = current.tuning.copy(contrast = it / 100f)); save()
        })
        sliders.addView(sliderRow("Height", "How tall the bars can grow.", 150, 800, t.heightUnits.toInt(), "", accent, step = 25) {
            current = current.copy(tuning = current.tuning.copy(heightUnits = it.toFloat())); save()
        })
    }
}
