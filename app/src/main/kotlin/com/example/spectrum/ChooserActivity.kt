package com.example.spectrum

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.spectrum.aurora.gl.AuroraDiagnostics
import com.example.spectrum.ui.PrismApp
import com.example.spectrum.ui.components.PrismTab

/**
 * Unified Prism Neon Compose host activity.
 * Entry point for the launcher icon and deep-link target for shortcuts and wallpaper picker settings.
 */
class ChooserActivity : ComponentActivity() {

    private var initialTab by mutableStateOf(PrismTab.STUDIO)
    private var initialKind by mutableStateOf<Wallpapers.Kind?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        AuroraDiagnostics.init(this)
        applyRoute(intent)

        setContent {
            PrismApp(
                initialTab = initialTab,
                initialCustomizeKind = initialKind
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyRoute(intent)
    }

    private fun applyRoute(intent: Intent?) {
        val tabKey = intent?.getStringExtra(EXTRA_TAB)
        initialTab = when (tabKey) {
            TAB_CUSTOMIZE -> PrismTab.CUSTOMIZE
            TAB_LAB -> PrismTab.LAB
            TAB_SYSTEM -> PrismTab.SYSTEM
            else -> PrismTab.STUDIO
        }
        initialKind = Wallpapers.Kind.fromKey(intent?.getStringExtra(EXTRA_KIND))
    }

    companion object {
        const val EXTRA_TAB = "prism_tab"
        const val EXTRA_KIND = "prism_kind"

        const val TAB_STUDIO = "studio"
        const val TAB_CUSTOMIZE = "customize"
        const val TAB_LAB = "lab"
        const val TAB_SYSTEM = "system"

        fun createIntent(
            context: Context,
            tab: String = TAB_STUDIO,
            kind: Wallpapers.Kind? = null
        ): Intent = Intent(context, ChooserActivity::class.java).apply {
            putExtra(EXTRA_TAB, tab)
            if (kind != null) putExtra(EXTRA_KIND, kind.key)
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
    }
}
