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
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * Help & diagnostics: audio access and a quick audio test, what to do if the Royal wallpaper crashes, the
 * crash fallbacks and the log (so a problem can be reported by pasting it).
 */
class HelpActivity : Activity() {

    private lateinit var audioStatus: TextView
    private lateinit var audioResult: TextView
    private lateinit var effects: TextView
    private lateinit var logView: TextView
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        RoyalLog.init(this)
        screen("Help & diagnostics", "If something does not work, start here") {
            add(sectionTitle("Audio"), 4)
            val audio = card()
            audioStatus = label("", 14f)
            audio.addView(audioStatus)
            audioResult = label("", 13f, Ui.MUTED)
            audio.add(audioResult, 6)
            audio.add(primaryButton("Allow audio access", Ui.ACCENT) {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            }, 12)
            audio.add(secondaryButton("Test audio (play music first)") { testAudio() }, 8)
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

    private fun refresh() {
        val ok = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        audioStatus.text = if (ok) "Audio access: allowed" else "Audio access: NOT allowed. The wallpapers only show their quiet look."
        val stage = RoyalLog.lastCrashStage()
        effects.text = "Effects switched off after a crash: " + RoyalLog.disabledList() +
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
            capture.release()
        }, 700L)
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        refresh()
    }
}
