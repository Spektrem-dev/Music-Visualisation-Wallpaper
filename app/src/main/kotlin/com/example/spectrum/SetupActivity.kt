package com.example.spectrum

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import com.example.spectrum.aurora.gl.AuroraDiagnostics

/**
 * No screen of its own. Used by the home-screen widget, the icon shortcuts and the buttons of [ChooserActivity].
 * The "target" extra is "spectrum", "aurora" or "toggle" (the mode that is not active now).
 *  - wallpaper already applied: just switches the mode, instantly, no picker;
 *  - wallpaper not applied yet: asks for audio permission if needed and opens the system preview once.
 */
class SetupActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return   // recreated while the permission dialog is up
        val kind = when (val t = intent?.getStringExtra(EXTRA_TARGET)) {
            "toggle" -> ModeStore.get(this).other()
            else -> Wallpapers.Kind.fromKey(t) ?: Wallpapers.Kind.SPECTRUM
        }
        AuroraDiagnostics.init(this)
        if (Wallpapers.isActive(this)) {
            if (ModeStore.get(this) == kind) {
                finish()
                return
            }
            if (kind == Wallpapers.Kind.AURORA) AuroraDiagnostics.clearCrashPending()
            ModeStore.set(this, kind)
            SwitchWidgetProvider.refresh(this)
            finish()
            return
        }
        if (kind == Wallpapers.Kind.AURORA) AuroraDiagnostics.clearCrashPending()
        ModeStore.set(this, kind)
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            open()
        } else {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_AUDIO)
        }
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        val granted = results.isNotEmpty() && results[0] == PackageManager.PERMISSION_GRANTED
        if (!granted) Toast.makeText(this, R.string.audio_denied, Toast.LENGTH_LONG).show()
        open()
    }

    private fun open() {
        Wallpapers.openPreview(this, ModeStore.get(this))
        finish()
    }

    companion object {
        const val EXTRA_TARGET = "target"
        private const val REQ_AUDIO = 1
    }
}
