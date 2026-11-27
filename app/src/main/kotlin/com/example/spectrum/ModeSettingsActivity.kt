package com.example.spectrum

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/** No screen: the gear icon of the wallpaper picker opens the settings of the mode that is on right now. */
class ModeSettingsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val target = if (ModeStore.get(this) == Wallpapers.Kind.AURORA) RoyalSettingsActivity::class.java
        else DiagnosticsActivity::class.java
        startActivity(Intent(this, target))
        finish()
    }
}
