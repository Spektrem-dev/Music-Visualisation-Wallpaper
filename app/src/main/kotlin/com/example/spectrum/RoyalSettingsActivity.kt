package com.example.spectrum

import android.app.Activity
import android.os.Bundle

/** Deep-link route into Aurora customization inside the unified Prism Neon UI. */
class RoyalSettingsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(ChooserActivity.createIntent(this, ChooserActivity.TAB_CUSTOMIZE, Wallpapers.Kind.AURORA))
        finish()
    }
}
