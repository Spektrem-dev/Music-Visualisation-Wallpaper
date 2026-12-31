package com.example.spectrum

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast

/**
 * Help & diagnostics: audio access and a quick audio test, what to do if the Aurora wallpaper crashes,
 * active effect status, crash fallbacks, and the copyable log.
 */
class HelpActivity : Activity() {

    private lateinit var audioStatus: TextView
    private lateinit var audioResult: TextView
    private lateinit var allowButton: Button
    private lateinit var effects: TextView
    private lateinit var logView: TextView
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        RoyalLog.init(this)
        val versionText = appVersionSummary()
        screen("Help & diagnostics", "Prysm $versionText · Troubleshooting & logs") {
            add(sectionTitle("Audio"), 4)
            val audio = card()
            audioStatus = label("", 14f, bold = true)
            audio.addView(audioStatus)
            audioResult = label("Tap Test audio while music is playing to confirm Visualizer capture works.", 13f, Ui.MUTED)
            audio.add(audioResult, 6)
            allowButton = primaryButton("Allow audio access", Ui.WARN) {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            }
            audio.add(allowButton, 12)
            audio.add(primaryButton("Test audio (play music first)", Ui.ACCENT) { testAudio() }, 10)
            audio.add(secondaryButton("Open the app's system settings") {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }, 8)
            add(audio, 0)

            add(sectionTitle("If Aurora crashes"), 0)
            val crash = card()
            crash.addView(label("If the app dies while Aurora is on, the wallpaper goes back to Spectrum by itself.\n1  Come back here and tap Copy log\n2  Paste the log in the chat\n3  Switch to Aurora again to retry", 14f))
            effects = label("", 13f, Ui.MUTED)
            crash.add(effects, 10)
            crash.add(secondaryButton("Re-enable all effects") { RoyalLog.reenableEffects(); refresh() }, 10)
            add(crash, 0)

            add(sectionTitle("Aurora log"), 0)
            val log = card()
            logView = label("", 11f, Ui.TEXT).apply { typeface = Typeface.MONOSPACE; setTextIsSelectable(true) }
            log.addView(logView)
            log.add(primaryButton("Copy log", Ui.ROYAL) {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Aurora log", RoyalLog.read()))
                Toast.makeText(this@HelpActivity, "Log copied", Toast.LENGTH_SHORT).show()
            }, 12)
            log.add(secondaryButton("Refresh") { refresh() }, 8)
            log.add(secondaryButton("Clear log") { RoyalLog.clear(); refresh() }, 8)
            add(log, 0)
        }
        refresh()
    }

    override fun onResume() {
        super.onResume()
        if (::audioStatus.isInitialized) refresh()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun appVersionSummary(): String = try {
        val info = packageManager.getPackageInfo(packageName, 0)
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
        "v${info.versionName ?: "?"} ($code)"
    } catch (ignored: Exception) {
        "v?"
    }

    private fun refresh() {
        val ok = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        audioStatus.text = if (ok) "Audio access: allowed" else "Audio access: NOT allowed (quiet idle mode only)"
        audioStatus.setTextColor(if (ok) Ui.ACCENT else Ui.WARN)
        allowButton.visibility = if (ok) View.GONE else View.VISIBLE

        val stage = RoyalLog.lastCrashStage()
        val fxCount = EffectMap.parse(RoyalSettings.read(this).effectMap).entries.size
        val fxLine = if (fxCount == 0) "Instrument effects: none assigned (v2.6 mode)" else "Instrument effects: $fxCount assigned"
        effects.text = fxLine +
            "\nEffects switched off after a crash: " + RoyalLog.disabledList() +
            (if (stage.isNotEmpty()) "\nLast crash was in stage \"$stage\"" + (if (RoyalLog.crashPending()) " (Aurora is paused, switch to it again to retry)" else "") else "")
        logView.text = RoyalLog.read().takeLast(3500)
    }

    /** Starts a capture on the output mix for a moment and reports what happened. */
    private fun testAudio() {
        val auto = TuningStore.read(this).auto
        val capture = FftCapture(this, if (auto) Spectrum.AUTO_CAPTURE_SIZE else Spectrum.CAPTURE_SIZE)
        capture.start()
        audioResult.text = "Testing..."
        handler.postDelayed({
            var got = false
            repeat(10) { if (capture.poll() != null) got = true }
            val result = if (got) "Audio data received." else "No audio data (play music, then try again)."
            audioResult.text = "$result\nStatus: ${capture.status}\nSampling rate: ${capture.samplingRateHz} Hz"
            audioResult.setTextColor(if (got) Ui.ACCENT else Ui.WARN)
            capture.release()
        }, 700L)
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        refresh()
    }
}
