package com.example.spectrum

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Settings of the Aurora look. Presets on top (Default, Punchy, Calm and your own Custom look, which is kept while
 * you try the others), five tabs (Music, Look, Idle, Quality, Instruments) grouped inside cards with sliders moving
 * in steps of 5 and plain-language hints. Changes reach the running wallpaper within half a second.
 */
class RoyalSettingsActivity : Activity() {

    private lateinit var current: RoyalSettings.Settings
    private lateinit var chips: ChipRow
    private lateinit var presetInfo: TextView
    private lateinit var tabArea: LinearLayout
    private lateinit var switchButton: Button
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
        if (RoyalSettings.readCustom(this) == null && matchingPreset() < 0) RoyalSettings.writeCustom(this, current)

        screen("Aurora settings", "Changes reach the wallpaper within half a second") {
            add(sectionTitle("Presets"), 4)
            val presetCard = card()
            chips = chipRow(presets.map { it.name } + "Custom", accent) { index -> pickChip(index) }
            presetCard.addView(chips.view)
            presetInfo = label("", 12f, Ui.MUTED)
            presetCard.add(presetInfo, 8)
            add(presetCard, 0)

            add(buildTabs(), 16)
            tabArea = LinearLayout(this@RoyalSettingsActivity).apply { orientation = LinearLayout.VERTICAL }
            add(tabArea, 10)

            switchButton = primaryButton("Switch to Aurora now", accent) {
                startActivity(Intent(this@RoyalSettingsActivity, SetupActivity::class.java).putExtra(SetupActivity.EXTRA_TARGET, "aurora"))
            }
            add(switchButton, 20)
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

    override fun onResume() {
        super.onResume()
        if (::switchButton.isInitialized) refreshSwitchButton()
        if (::tabArea.isInitialized && tab == 3) showTab()
    }

    private fun refreshSwitchButton() {
        val active = Wallpapers.isActive(this) && ModeStore.get(this) == Wallpapers.Kind.AURORA
        if (active) {
            switchButton.text = "Aurora is active on home screen"
            switchButton.isEnabled = false
            switchButton.alpha = 0.65f
        } else {
            switchButton.text = if (Wallpapers.isActive(this)) "Switch to Aurora now" else "Apply Aurora"
            switchButton.isEnabled = true
            switchButton.alpha = 1f
        }
    }

    /** Index of the preset whose look equals the current look, or -1 when it is a custom look. */
    private fun matchingPreset(): Int = presets.indexOfFirst { it.look.look() == current.look() }

    private fun pickChip(index: Int) {
        if (index < presets.size) {
            current = current.withLookOf(presets[index].look)       // presets never touch frame rate, quality, sync, or effects
        } else {
            val custom = RoyalSettings.readCustom(this) ?: return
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

    private fun qualityLabel(q: Int): String = when (q) { 0 -> "Poor 35%"; 1 -> "Medium 50%"; else -> "Sharp 75%" }

    private fun showTab() {
        tabArea.removeAllViews()
        val d = base
        val box = card()
        when (tab) {
            0 -> {
                box.addView(label("100% is the normal setting. Sliders move in steps of 5. Speed also follows the music's tempo automatically.", 12f, Ui.MUTED))
                box.addView(pct("Bass", "How strongly the bass drives the moving lines. 0 ignores the bass.", 0, 300, current.bassPct, d.bassPct) { v -> change { it.copy(bassPct = v) } })
                box.addView(pct("Voices and mids", "Vocals and instruments. They feed the beat pulse.", 0, 300, current.midPct, d.midPct) { v -> change { it.copy(midPct = v) } })
                box.addView(pct("Highs", "Hi-hats and treble. They feed the beat pulse.", 0, 300, current.trebPct, d.trebPct) { v -> change { it.copy(trebPct = v) } })
                box.addView(pct("Beat pulse", "The zoom burst when the music gets louder. 0 = steady, 200 = strong.", 0, 300, current.punchPct, d.punchPct) { v -> change { it.copy(punchPct = v) } })
                box.addView(pct("Line speed", "How fast the three coloured lines wander.", 0, 300, current.waveSpeedPct, d.waveSpeedPct) { v -> change { it.copy(waveSpeedPct = v) } })
                box.addView(pct(
                    "Loud-music limit",
                    "In loud music the lines can swell into one fat smear. Lower keeps them thin and readable; 'off' is the original behaviour.",
                    105, 300, current.loudPct, d.loudPct, format = { v -> if (v >= 300) "off" else "$v%" }
                ) { v -> change { it.copy(loudPct = v) } })
                box.addView(pct(
                    "Sync delay",
                    "Holds the picture back so it lands with the sound you hear (speaker ~0–60 ms, wired ~30–80, wireless ~100–300). Kept across presets and Reset.",
                    0, 400, current.syncMs, d.syncMs, format = { v -> if (v == 0) "off" else "$v ms" }
                ) { v -> current = current.copy(syncMs = v); RoyalSettings.write(this, current) })
            }
            1 -> {
                box.addView(pct("Overall speed", "Speed of the colour cycling and the slow warping.", 10, 300, current.motionPct, d.motionPct) { v -> change { it.copy(motionPct = v) } })
                box.addView(pct("Trail length", "How long the lines leave a trail. 50 is the original; above 80 it can wash out.", 0, 90, current.trailsPct, d.trailsPct) { v -> change { it.copy(trailsPct = v) } })
                box.addView(pct("Glow", "The soft halo around the lines.", 0, 300, current.glowPct, d.glowPct) { v -> change { it.copy(glowPct = v) } })
                box.addView(pct("Mirror", "100 mirrors the picture through the centre (original). 0 turns the mirror off.", 0, 100, current.mirrorPct, d.mirrorPct) { v -> change { it.copy(mirrorPct = v) } })
                box.addView(pct("Brightness", "Overall brightness.", 20, 200, current.brightPct, d.brightPct) { v -> change { it.copy(brightPct = v) } })
            }
            2 -> {
                box.addView(label("What the wallpaper does when nothing is playing. It switches after about a second of silence and eases back when music starts.", 13f, Ui.MUTED))
                box.addView(pct("Idle speed", "How fast the picture drifts when it is quiet.", 0, 100, current.idleSpeedPct, d.idleSpeedPct) { v -> change { it.copy(idleSpeedPct = v) } })
                box.addView(pct("Idle brightness", "How bright it is when it is quiet.", 5, 100, current.idleBrightPct, d.idleBrightPct) { v -> change { it.copy(idleBrightPct = v) } })
            }
            3 -> {
                fun summaryText() = "Current: ${current.fps} fps · ${qualityLabel(current.quality)}" +
                    if (current.autoQuality) " · Auto quality" else ""
                val summary = label(summaryText(), 13f, accent, bold = true)
                box.addView(summary)

                val refreshHz = displayRefreshHz()
                val fpsIdx = when (current.fps) { 30 -> 0; 90 -> 2; else -> 1 }
                val fps90Note = label(
                    if (refreshHz < 85f)
                        "90 fps is opt-in and uses more battery. Your display is currently running at ~${refreshHz.toInt()} Hz, so Aurora will stay capped at 60 fps."
                    else
                        "90 fps is opt-in and uses more battery. Runs at 90 fps only while music plays and Battery saver is off; quiet periods drop to 30 fps.",
                    12.5f, Ui.WARN, bold = true
                )
                fps90Note.visibility = if (current.fps == 90) View.VISIBLE else View.GONE

                box.add(label("Frame rate", 15f), 14)
                box.add(segmented(listOf("30 fps", "60 fps", "90 fps"), fpsIdx, accent) { i ->
                    val chosen = when (i) { 0 -> 30; 2 -> 90; else -> 60 }
                    change { it.copy(fps = chosen) }
                    fps90Note.visibility = if (chosen == 90) View.VISIBLE else View.GONE
                    summary.text = summaryText()
                }, 6)
                box.add(label("60 fps is the default. 30 fps uses less battery. 90 fps is opt-in for high-refresh screens. Quiet periods stay smooth at 30 fps, release audio after 30 s, and pause after 5 min.", 12f, Ui.MUTED), 4)
                box.add(fps90Note, 6)

                box.add(label("Picture quality", 15f), 18)
                val warning = label(
                    "Very poor picture quality. Not recommended. Choose this only if you really need to save battery.",
                    13f, Ui.WARN, bold = true
                )
                warning.visibility = if (current.quality == 0) View.VISIBLE else View.GONE
                box.add(segmented(listOf("Poor 35%", "Medium 50%", "Sharp 75%"), current.quality, accent) { i ->
                    change { it.copy(quality = i) }
                    warning.visibility = if (i == 0) View.VISIBLE else View.GONE
                    summary.text = summaryText()
                }, 6)
                box.add(label("Sharp 75% is the default. Rendering smaller and letting the system scale up saves power.", 12f, Ui.MUTED), 4)
                box.add(warning, 6)

                box.add(label("Automatic quality under load", 15f), 18)
                box.add(segmented(listOf("On", "Off"), if (current.autoQuality) 0 else 1, accent) { i ->
                    change { it.copy(autoQuality = i == 0) }
                    summary.text = summaryText()
                }, 6)
                box.add(label("Temporarily steps resolution down if frames run long or the phone gets hot, then recovers once smooth. Never exceeds your chosen quality.", 12f, Ui.MUTED), 4)

                box.add(secondaryButton("Battery saver: 30 fps and 50%") {
                    change { it.copy(fps = 30, quality = 1, autoQuality = true) }; showTab()
                }, 16)

                box.add(label("16-bit playback capture (optional)", 15f), 22)
                box.add(label("Status: ${PlaybackCaptureHub.status}", 12.5f,
                    if (PlaybackCaptureHub.active) accent else Ui.MUTED, bold = PlaybackCaptureHub.active), 4)
                box.add(label(
                    "Off by default to save battery. On Android 10+, this captures true 16-bit playback audio for quiet-vs-loud dynamics. Shows a persistent notification, and some apps block capture. Sync delay applies to the default 8-bit Visualizer path only.",
                    12f, Ui.MUTED
                ), 4)
                box.add(secondaryButton(
                    if (PlaybackCaptureHub.active) "Stop 16-bit playback capture" else "Enable 16-bit playback capture"
                ) {
                    if (PlaybackCaptureHub.active) {
                        PlaybackCaptureService.stop(this@RoyalSettingsActivity)
                        showTab()
                    } else {
                        startActivity(Intent(this@RoyalSettingsActivity, PlaybackCaptureActivity::class.java))
                    }
                }, 10)
            }
            else -> {
                showInstrumentsTab()
                return
            }
        }
        tabArea.addView(box)
    }

    /** Scrollable single-line tab bar so all five tab names (including "Instruments") stay readable on narrow phones. */
    private fun buildTabs(): View {
        val labels = listOf("Music", "Look", "Idle", "Quality", "Instruments")
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(Ui.CARD2, 14)
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        val items = ArrayList<TextView>()
        fun paint(sel: Int) {
            for ((i, t) in items.withIndex()) {
                val on = i == sel
                t.isSelected = on
                t.background = if (on) rippleRounded(accent, 11, rippleColor = Color.parseColor("#33000000"))
                else rippleRounded(Color.TRANSPARENT, 11)
                t.setTextColor(if (on) Ui.ON_ACCENT else Ui.TEXT)
                t.setTypeface(null, if (on) Typeface.BOLD else Typeface.NORMAL)
            }
        }
        for ((i, text) in labels.withIndex()) {
            val t = label(text, 13f).apply {
                gravity = Gravity.CENTER
                minHeight = dp(44)
                maxLines = 1
                isClickable = true
                isFocusable = true
                setPadding(dp(12), dp(10), dp(12), dp(10))
                setOnClickListener { tab = i; paint(i); showTab() }
            }
            items.add(t)
            row.addView(t, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        paint(tab)
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = true
            addView(row)
        }
    }

    private fun saveEffects(mapping: EffectMap.Mapping) {
        current = current.copy(effectMap = mapping.encode())
        RoyalSettings.write(this, current)
        showTab()
    }

    private fun isReduceMotion(): Boolean = try {
        Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    } catch (ignored: Exception) {
        false
    }

    private fun displayRefreshHz(): Float = try {
        val dm = getSystemService(DISPLAY_SERVICE) as? DisplayManager
        dm?.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate ?: 60f
    } catch (ignored: Exception) {
        60f
    }

    private fun showInstrumentsTab() {
        val mapping = EffectMap.parse(current.effectMap)
        val encoded = mapping.encode()
        val reduceMotion = isReduceMotion()

        // Intro + Starter sets card
        val topCard = card()
        topCard.addView(label("Instrument effects", 16f, bold = true))
        topCard.add(label(
            "Map sounds in the music to Aurora effects. Kept across look presets and Reset. Nothing assigned means Aurora looks and costs exactly as in v2.6.",
            12.5f, Ui.MUTED
        ), 4)
        topCard.add(label(
            "Safety: Flash is capped at 3 per second. Warp runs inside the feedback loop — try it last.",
            12f, Ui.MUTED
        ), 4)
        if (reduceMotion) {
            topCard.add(label(
                "Android reduce-motion is on: Flash, Shake, Jump, and Tilt are automatically turned off.",
                12.5f, Ui.WARN, bold = true
            ), 6)
        }

        topCard.add(label("Starter sets", 14f, bold = true), 14)
        val starterLabels = listOf("Off") + EffectMap.STARTER_SETS.map { it.label }
        val matchIdx = if (mapping.isEmpty) 0
        else EffectMap.STARTER_SETS.indexOfFirst { it.mapping == encoded }.let { if (it >= 0) it + 1 else -1 }
        val starterChips = chipRow(starterLabels, accent) { idx ->
            val next = if (idx == 0) EffectMap.Mapping.EMPTY
            else EffectMap.parse(EffectMap.STARTER_SETS[idx - 1].mapping)
            saveEffects(next)
        }
        starterChips.select(matchIdx)
        topCard.add(starterChips.view, 8)
        val starterInfo = when {
            matchIdx == 0 -> "Nothing assigned. Aurora uses its original v2.6 shader with no extra analysis."
            matchIdx > 0 -> EffectMap.STARTER_SETS[matchIdx - 1].info
            else -> "Custom mapping (${mapping.entries.size} active)."
        }
        topCard.add(label(starterInfo, 12f, Ui.MUTED), 8)
        if (mapping.isNotEmpty) {
            topCard.add(secondaryButton("Clear all") {
                RoyalSettings.clearEffects(this)
                current = RoyalSettings.read(this)
                showTab()
            }, 12)
        }
        tabArea.addView(topCard)

        // One card per instrument/song-shape source
        for (source in EffectMap.Source.entries) {
            val entry = mapping.forSource(source)
            val sourceCard = card()
            val head = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val titleWrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            titleWrap.addView(label(source.label, 15.5f, bold = true))
            titleWrap.addView(label(if (source.isHit) "Hit source" else "Level source", 11.5f, Ui.MUTED))
            head.addView(titleWrap, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            head.addView(
                label(
                    if (entry != null) "${entry.effect.label} · ${entry.strength.label}" else "Off",
                    13f,
                    if (entry != null) accent else Ui.MUTED,
                    bold = entry != null
                )
            )
            sourceCard.addView(head)

            val pickerRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rippleRounded(Ui.CARD2, 12)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                minimumHeight = dp(46)
                isClickable = true
                isFocusable = true
                setOnClickListener { pickEffectForSource(source, mapping) }
            }
            pickerRow.addView(
                label(if (entry != null) "Effect: ${entry.effect.label}" else "Effect: None", 14f,
                    if (entry != null) Ui.TEXT else Ui.MUTED
                ).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
            )
            pickerRow.addView(label("Change ▾", 13f, accent, bold = true))
            sourceCard.add(pickerRow, 10)

            val strengthIdx = entry?.strength?.code ?: 0
            val strengthRow = segmented(EffectMap.Strength.entries.map { it.label }, strengthIdx, accent) { code ->
                val chosenStrength = EffectMap.Strength.fromCode(code) ?: EffectMap.Strength.OFF
                if (chosenStrength == EffectMap.Strength.OFF) {
                    if (entry != null) saveEffects(mapping.withChange(source, EffectMap.Effect.NONE, EffectMap.Strength.OFF))
                } else if (entry != null) {
                    saveEffects(mapping.withChange(source, entry.effect, chosenStrength))
                } else {
                    pickEffectForSource(source, mapping, chosenStrength)
                }
            }
            if (entry == null) strengthRow.alpha = 0.55f
            sourceCard.add(strengthRow, 8)

            tabArea.add(sourceCard, 10)
        }
    }

    private fun pickEffectForSource(
        source: EffectMap.Source,
        mapping: EffectMap.Mapping,
        defaultStrength: EffectMap.Strength = EffectMap.Strength.MEDIUM
    ) {
        val currentEntry = mapping.forSource(source)
        val options = listOf(EffectMap.Effect.NONE) + EffectMap.effectsFor(source)
        val labels = options.map { fx ->
            val phaseTag = if (fx.isPhaseD) " · Phase D" else ""
            when {
                fx == EffectMap.Effect.NONE -> "None"
                currentEntry?.effect == fx -> "${fx.label}$phaseTag (selected)"
                else -> {
                    val owner = mapping.ownerOf(fx)
                    if (owner != null) "${fx.label}$phaseTag (taken)" else "${fx.label}$phaseTag"
                }
            }
        }
        val adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, labels) {
            override fun isEnabled(position: Int): Boolean {
                val fx = options[position]
                if (fx == EffectMap.Effect.NONE) return true
                val owner = mapping.ownerOf(fx)
                return owner == null || owner == source
            }

            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getView(position, convertView, parent) as TextView
                val fx = options[position]
                val enabled = isEnabled(position)
                val selected = (fx == EffectMap.Effect.NONE && currentEntry == null) || currentEntry?.effect == fx
                v.setTextColor(
                    when {
                        !enabled -> Ui.MUTED
                        selected -> accent
                        else -> Ui.TEXT
                    }
                )
                v.alpha = if (enabled) 1f else 0.5f
                v.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
                return v
            }
        }

        val kindNote = if (source.isHit) "Hit effects included" else "Level source — hit-only effects hidden"
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("${source.label} effect\n$kindNote")
            .setAdapter(adapter) { _, which ->
                val fx = options[which]
                if (fx == EffectMap.Effect.NONE) {
                    saveEffects(mapping.withChange(source, EffectMap.Effect.NONE, EffectMap.Strength.OFF))
                } else {
                    val strength = currentEntry?.strength ?: defaultStrength
                    saveEffects(mapping.withChange(source, fx, strength))
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
