package com.example.spectrum

import android.app.Activity
import android.os.Bundle

/** Deep-link route into Sound Lab inside the unified Prism Neon UI. */
class SoundCheckActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(ChooserActivity.createIntent(this, ChooserActivity.TAB_LAB))
        finish()
    }
}
