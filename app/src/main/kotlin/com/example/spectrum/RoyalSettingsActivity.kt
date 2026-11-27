package com.example.spectrum

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Settings of the Aurora look. Presets on top (Default, Punchy, Calm and your own Custom look, which is kept while
 * you try the others), four tabs (Music, Look, Idle, Quality) with a few sliders each that move in steps of 5,
 * and a plain-language hint under every slider. Changes reach the running wallpaper within half a second.
 */
class RoyalSettingsActivity : Activity() {

    private lateinit var current: RoyalSettings.Settings
    private lateinit var chips: ChipRow
    private lateinit var presetInfo: TextView
    private lateinit var tabArea: LinearLayout
    private var tab = 0
    private val accent = Ui.ROYAL
    private val base = RoyalSettings.Settings()

    private class Preset(val name: String, val info: String, val look: RoyalSettings.Settings)

    private val presets: List<Preset> by lazy {
        listOf(
            Preset("Default", "The look as it was designed. Every slider is at its normal value (100%).", base),
            Preset("Punchy", "Reacts more to everything: bass, voices, highs and the beat pulse. Same glow and brightness as Default.",
                base.copy(bassPct = 150, midPct = 150, trebPct = 150, punchPct = 180, waveSpeedPct = 130)),
            Preset("Calm", "Softer reactions and slower movement.",
                base.copy(bassPct = 70, midPct = 70, trebPct = 70, punchPct = 40, waveSpeedPct = 60, motionPct = 70, trailsPct = 60, brightPct = 90))
        )
    }

    /** 0..2 = a preset, 3 = Custom (the Custom chip). */
    private val customIndex get() = presets.size

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        current = RoyalSettings.read(this)
        // the first time: if the current look is not a preset, keep it as the Custom look
        if (RoyalSettings.readCustom(this) == null && matchingPreset() < 0) RoyalSettings.writeCustom(this, current)

        screen("Aurora", "Changes reach the wallpaper within half a second") {
            add(sectionTitle("Presets"), 4)
            chips = chipRow(presets.map { it.name } + "Custom", accent) { index -> pickChip(index) }
            add(chips.view, 0)
            presetInfo = label("", 12f, Ui.MUTED)
            add(presetInfo, 8)

            add(segmented(listOf("Music", "Look", "Idle", "Quality"), tab, accent) { tab = it; showTab() }, 18)
            tabArea = LinearLayout(this@RoyalSettingsActivity).apply { orientation = LinearLayout.VERTICAL }
            add(tabArea, 8)

            add(primaryButton("Switch to Aurora now", accent) {
                startActivity(Intent(this@RoyalSettingsActivity, SetupActivity::class.java).putExtra(SetupActivity.EXTRA_TARGET, "aurora"))
            }, 22)
            add(secondaryButton("Open the sound check") {
                startActivity(Intent(this@RoyalSettingsActivity, SoundCheckActivity::class.java))
            }, 10)
            add(secondaryButton("Back to Default (60 fps, 75%)") {
                RoyalSettings.reset(this@RoyalSettingsActivity)
                current = RoyalSettings.read(this@RoyalSettingsActivity)
                updateChips(); showTab()
            }, 10)
        }
        updateChips()
        showTab()
    }

    /** Index of the preset whose look equals the current look, or -1 when it is a custom look. */
    private fun matchingPreset(): Int = presets.indexOfFirst { it.look.look() == current.look() }

    private fun pickChip(index: Int) {
        if (index < presets.size) {
            current = current.withLookOf(presets[index].look)       // presets never touch frame rate or quality
        } else {
            val custom = RoyalSettings.readCustom(this) ?: return    // nothing saved yet: nothing to restore
            current = current.withLookOf(custom)
        }
        save(); updateChips(); showTab()
    }

    private fun updateChips() {
        val match = matchingPreset()
        val selected = if (match >= 0) match else customIndex
        chips.select(selected)
        presetInfo.text = if (selected < presets.size) presets[selected].info
        else "Your own look. It is kept when you try the other presets; tap Custom to come back to it."
    }

    private fun save() = RoyalSettings.write(this, current)

    /** A slider moved: apply it, and if the result is not a preset it becomes the saved Custom look. */
    private fun change(block: (RoyalSettings.Settings) -> RoyalSettings.Settings) {
        current = block(current)
        save()
        if (matchingPreset() < 0) RoyalSettings.writeCustom(this, current)
        updateChips()
    }

    private fun pct(
        title: String, hint: String, min: Int, max: Int, value: Int, default: Int,
        format: ((Int) -> String)? = null, onChange: (Int) -> Unit
    ): View = sliderRow(title, hint, min, max, value, "%", accent, step = 5, defaultValue = default, format = format, onChange = onChange)

    private fun showTab() {
        tabArea.removeAllViews()
        val d = base
        when (tab) {
            0 -> {
                tabArea.addView(label("100% is the normal setting. Everything moves in steps of 5. The speed also follows the tempo of the music by itself: slow songs drift more slowly, fast songs faster.", 12f, Ui.MUTED))
                tabArea.addView(pct("Bass", "How strongly the bass drives the moving lines. 0 ignores the bass.", 0, 300, current.bassPct, d.bassPct) { v -> change { it.copy(bassPct = v) } })
                tabArea.addView(pct("Voices and mids", "Vocals and instruments. They feed the beat pulse.", 0, 300, current.midPct, d.midPct) { v -> change { it.copy(midPct = v) } })
                tabArea.addView(pct("Highs", "Hi-hats and treble. They feed the beat pulse.", 0, 300, current.trebPct, d.trebPct) { v -> change { it.copy(trebPct = v) } })
                tabArea.addView(pct("Beat pulse", "The zoom burst when the music gets louder. 0 = steady, 200 = strong.", 0, 300, current.punchPct, d.punchPct) { v -> change { it.copy(punchPct = v) } })
                tabArea.addView(pct("Line speed", "How fast the three coloured lines wander.", 0, 300, current.waveSpeedPct, d.waveSpeedPct) { v -> change { it.copy(waveSpeedPct = v) } })
                tabArea.addView(pct(
                    "Loud-music limit",
                    "In loud music the lines can swell into one fat smear. Lower keeps them thin and readable; higher lets them speed up more. 'off' is how the original behaves.",
                    105, 300, current.loudPct, d.loudPct, format = { v -> if (v >= 300) "off" else "$v%" }
                ) { v -> change { it.copy(loudPct = v) } })
                tabArea.addView(pct(
                    "Sync delay",
                    "Holds the picture back so it lands with the sound you hear. Phone speaker: about 0 to 60 ms. Wired headphones: about 30 to 80. Wireless earbuds: often 100 to 300. Find your value with the Sync check in the sound check. 0 = off. This is not part of a preset and Reset keeps it.",
                    0, 400, current.syncMs, d.syncMs, format = { v -> if (v == 0) "off" else "$v ms" }
                ) { v -> current = current.copy(syncMs = v); RoyalSettings.write(this, current) })
            }
            1 -> {
                tabArea.addView(pct("Overall speed", "Speed of the colour cycling and the slow warping.", 10, 300, current.motionPct, d.motionPct) { v -> change { it.copy(motionPct = v) } })
                tabArea.addView(pct("Trail length", "How long the lines leave a trail. 50 is the original; above 80 it can wash out.", 0, 90, current.trailsPct, d.trailsPct) { v -> change { it.copy(trailsPct = v) } })
                tabArea.addView(pct("Glow", "The soft halo around the lines.", 0, 300, current.glowPct, d.glowPct) { v -> change { it.copy(glowPct = v) } })
                tabArea.addView(pct("Mirror", "100 mirrors the picture through the centre (original). 0 turns the mirror off.", 0, 100, current.mirrorPct, d.mirrorPct) { v -> change { it.copy(mirrorPct = v) } })
                tabArea.addView(pct("Brightness", "Overall brightness.", 20, 200, current.brightPct, d.brightPct) { v -> change { it.copy(brightPct = v) } })
            }
            2 -> {
                tabArea.addView(label("What the wallpaper does when nothing is playing. It switches after about a second of silence and eases back when music starts.", 13f, Ui.MUTED))
                tabArea.addView(pct("Idle speed", "How fast the picture drifts when it is quiet.", 0, 100, current.idleSpeedPct, d.idleSpeedPct) { v -> change { it.copy(idleSpeedPct = v) } })
                tabArea.addView(pct("Idle brightness", "How bright it is when it is quiet.", 5, 100, current.idleBrightPct, d.idleBrightPct) { v -> change { it.copy(idleBrightPct = v) } })
            }
            else -> {
                tabArea.addView(label("Frame rate", 15f))
                tabArea.add(segmented(listOf("60 fps", "30 fps"), if (current.fps == 30) 1 else 0, accent) { i -> change { it.copy(fps = if (i == 1) 30 else 60) } }, 6)
                tabArea.add(label("60 fps is the default and the smoothest. 30 fps uses less battery. A quiet phone and Android's Battery saver always use 30 fps. When nothing has played for 30 seconds it slows to 15 fps and stops listening, and after 5 minutes it holds the last picture until music starts again (Spectrum does the same).", 12f, Ui.MUTED), 4)

                tabArea.add(label("Picture quality", 15f), 18)
                val warning = label(
                    "Very poor picture quality. Not recommended. Choose this only if you really need to save battery.",
                    13f, Ui.WARN, bold = true
                )
                warning.visibility = if (current.quality == 0) View.VISIBLE else View.GONE
                tabArea.add(segmented(listOf("Poor 35%", "Medium 50%", "Sharp 75%"), current.quality, accent) { i ->
                    change { it.copy(quality = i) }
                    warning.visibility = if (i == 0) View.VISIBLE else View.GONE
                }, 6)
                tabArea.add(label("Sharp 75% is the default. The picture is drawn smaller and scaled up by the system, which saves power.", 12f, Ui.MUTED), 4)
                tabArea.add(warning, 6)

                tabArea.add(secondaryButton("Battery saver: 30 fps and 50%") {
                    change { it.copy(fps = 30, quality = 1) }; showTab()
                }, 18)
            }
        }
    }
}
