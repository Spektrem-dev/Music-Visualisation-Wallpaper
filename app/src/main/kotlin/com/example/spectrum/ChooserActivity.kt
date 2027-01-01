package com.example.spectrum

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Home screen: live active status, the two wallpapers as cards (thumbnail, what it does, ACTIVE badge,
 * Apply/Switch, Settings), a permission banner only when missing, a short "Get started" hint only while
 * neither wallpaper is active, quick-switch widget pin card, Sound check, and Help & diagnostics.
 */
class ChooserActivity : Activity() {

    private lateinit var audioSlot: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var stepsSlot: LinearLayout
    private val cards = HashMap<Wallpapers.Kind, LinearLayout>()
    private val badgeSlots = HashMap<Wallpapers.Kind, LinearLayout>()
    private val applyButtons = HashMap<Wallpapers.Kind, Button>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        RoyalLog.init(this)
        screen("Prysm", "Two live wallpapers: Spektrem and Aurora", back = false) {
            statusText = label("", 13f, Ui.MUTED, bold = true)
            add(statusText, 6)
            audioSlot = LinearLayout(this@ChooserActivity).apply { orientation = LinearLayout.VERTICAL }
            stepsSlot = LinearLayout(this@ChooserActivity).apply { orientation = LinearLayout.VERTICAL }
            add(audioSlot, 10)
            add(stepsSlot, 10)

            add(sectionTitle("Live wallpapers"), 0)
            add(wallpaperCard(Wallpapers.Kind.SPECTRUM), 4)
            add(wallpaperCard(Wallpapers.Kind.AURORA), 12)

            add(sectionTitle("Tools"), 0)
            add(soundCheckCard(), 4)
            add(widgetCard(), 12)
            add(secondaryButton("Help & diagnostics") {
                startActivity(Intent(this@ChooserActivity, HelpActivity::class.java))
            }, 14)

            add(label(appVersionFooter(), 12f, Ui.MUTED).apply {
                gravity = Gravity.CENTER
            }, 20)
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
        SwitchWidgetProvider.refresh(this)
    }

    private fun appVersionFooter(): String = try {
        val info = packageManager.getPackageInfo(packageName, 0)
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
        "Prysm v${info.versionName ?: "?"} ($code)"
    } catch (ignored: Exception) {
        "Prysm"
    }

    private fun accentOf(kind: Wallpapers.Kind) = if (kind == Wallpapers.Kind.SPECTRUM) Ui.SPECTRUM else Ui.ROYAL

    private fun openSettings(kind: Wallpapers.Kind) {
        val target = if (kind == Wallpapers.Kind.SPECTRUM) DiagnosticsActivity::class.java else RoyalSettingsActivity::class.java
        startActivity(Intent(this, target))
    }

    private fun wallpaperCard(kind: Wallpapers.Kind): LinearLayout {
        val accent = accentOf(kind)
        val spectrum = kind == Wallpapers.Kind.SPECTRUM
        val card = card()
        cards[kind] = card
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

        val thumb = ImageView(this).apply {
            setImageResource(if (spectrum) R.drawable.spectrum_thumb else R.drawable.royal_thumb)
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(Ui.CARD2, 12)
            clipToOutline = true
            outlineProvider = ViewOutlineProvider.BACKGROUND
            contentDescription = "${kind.label} settings"
            isClickable = true
            isFocusable = true
            setOnClickListener { openSettings(kind) }
        }
        row.addView(thumb, LinearLayout.LayoutParams(dp(96), dp(176)))

        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, 0, 0)
        }
        val nameRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        nameRow.addView(label(kind.label, 18f, bold = true))
        val badgeSlot = LinearLayout(this).apply { setPadding(dp(8), 0, 0, 0) }
        nameRow.addView(badgeSlot)
        badgeSlots[kind] = badgeSlot
        info.addView(nameRow)
        info.add(label(
            if (spectrum) "Classic mirrored spectrum bars. Bass on the left, voices in the middle, treble on the right."
            else "Flowing, glowing colour trails with a mirrored glow. Pulses with the beat and follows the tempo.",
            13f, Ui.MUTED
        ), 4)
        val apply = primaryButton("Apply", accent) { startTarget(kind.key) }   // text and visibility set in refresh()
        applyButtons[kind] = apply
        info.add(apply, 12)
        info.add(secondaryButton("Settings") { openSettings(kind) }, 8)
        row.addView(info, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(row)
        return card
    }

    private fun widgetCard(): LinearLayout {
        val card = card()
        card.addView(label("Quick-switch widget", 16f, bold = true))
        card.add(label(
            "A small 1x1 widget for your home screen. It shows which look it will switch to, and one tap switches " +
                "instantly without opening the picker.", 13f, Ui.MUTED
        ), 4)
        card.add(secondaryButton("Add widget to home screen") { pinWidget() }, 12)
        return card
    }

    private fun soundCheckCard(): LinearLayout {
        val card = card()
        card.addView(label("Sound check", 16f, bold = true))
        card.add(label(
            "See what the wallpaper hears. Check band energy, instruments, tempo, sync delay, and record CSV data " +
                "with built-in test tones or your own music.", 13f, Ui.MUTED
        ), 4)
        card.add(primaryButton("Open sound check", Ui.ACCENT) {
            startActivity(Intent(this, SoundCheckActivity::class.java))
        }, 12)
        return card
    }

    private fun pinWidget() {
        val manager = AppWidgetManager.getInstance(this)
        if (manager.isRequestPinAppWidgetSupported) {
            manager.requestPinAppWidget(ComponentName(this, SwitchWidgetProvider::class.java), null, null)
        } else {
            AlertDialog.Builder(this)
                .setTitle("Add the widget")
                .setMessage("Long-press an empty spot on your home screen, open Widgets and drag \"Prysm switch\" onto the screen.")
                .setPositiveButton("OK", null)
                .show()
        }
    }

    private fun startTarget(target: String) {
        startActivity(Intent(this, SetupActivity::class.java).putExtra(SetupActivity.EXTRA_TARGET, target))
    }

    private fun refresh() {
        val applied = Wallpapers.isActive(this)
        val mode = ModeStore.get(this)

        statusText.text = if (applied) "Active on home screen: ${mode.label}" else "Not applied to home screen yet"
        statusText.setTextColor(if (applied) accentOf(mode) else Ui.MUTED)

        for (kind in Wallpapers.Kind.entries) {
            val slot = badgeSlots[kind] ?: continue
            slot.removeAllViews()
            val current = applied && mode == kind
            if (current) slot.addView(badge("ACTIVE", accentOf(kind)))
            cards[kind]?.background = rounded(Ui.CARD, 16, if (current) accentOf(kind) else 0)
            val button = applyButtons[kind] ?: continue
            button.visibility = if (current) View.GONE else View.VISIBLE
            button.text = if (applied) "Switch to ${kind.label}" else "Apply"
        }

        audioSlot.removeAllViews()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            audioSlot.addView(banner(
                "Allow audio access so the wallpaper can hear the music playing on your phone. Without it it only shows its quiet look.",
                "Allow audio access"
            ) { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1) })
        }

        stepsSlot.removeAllViews()
        if (!applied) {
            val steps = card()
            steps.addView(label("Get started", 16f, bold = true))
            steps.add(label("1  Tap Apply on the look you want", 14f), 8)
            steps.add(label("2  Tap \"Set wallpaper\" in the preview", 14f), 4)
            steps.add(label("3  Choose \"Home screen\" so your lock screen keeps its own wallpaper", 14f), 4)
            steps.add(label("After that, switching between Spektrem and Aurora is instant and never opens the picker again.", 12f, Ui.MUTED), 8)
            stepsSlot.addView(steps)
        }
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        refresh()
    }
}
