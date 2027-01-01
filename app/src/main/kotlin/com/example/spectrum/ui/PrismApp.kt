package com.example.spectrum.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.spectrum.ModeStore
import com.example.spectrum.PlaybackCaptureHub
import com.example.spectrum.SwitchWidgetProvider
import com.example.spectrum.TuningStore
import com.example.spectrum.Wallpapers
import com.example.spectrum.aurora.gl.AuroraDiagnostics
import com.example.spectrum.aurora.model.AuroraConfigStore
import com.example.spectrum.ui.components.PrismFloatingBottomBar
import com.example.spectrum.ui.components.PrismTab
import com.example.spectrum.ui.screens.AuroraDirectorScreen
import com.example.spectrum.ui.screens.CustomizeScreen
import com.example.spectrum.ui.screens.StudioScreen
import com.example.spectrum.ui.screens.SystemScreen
import com.example.spectrum.ui.theme.PrismColors
import com.example.spectrum.ui.theme.PrismNeonTheme

/**
 * Unified Prism Neon Compose shell hosting:
 *  - Studio (Home cards for Spektrem & Aurora)
 *  - Customize (Preserved Spektrem editor + clean-slate Aurora Studio)
 *  - Director (Live GLES 3.0 Scenario Director & 1-Tap AI Snapshot Bridge)
 *  - System (Audio verification, 16-bit capture & AuroraDiagnostics)
 */
@Composable
fun PrismApp(
    initialTab: PrismTab = PrismTab.STUDIO,
    initialCustomizeKind: Wallpapers.Kind? = null
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var selectedTab by rememberSaveable { mutableStateOf(initialTab) }
    var editingKind by rememberSaveable {
        mutableStateOf(initialCustomizeKind ?: ModeStore.get(context))
    }

    var isWallpaperActive by remember { mutableStateOf(Wallpapers.isActive(context)) }
    var activeKind by remember { mutableStateOf(ModeStore.get(context)) }
    var hasAudioPermission by remember {
        mutableStateOf(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    var is16BitActive by remember { mutableStateOf(PlaybackCaptureHub.active) }
    var spektremConfig by remember { mutableStateOf(TuningStore.read(context)) }
    var auroraConfig by remember { mutableStateOf(AuroraConfigStore.read(context)) }

    fun refreshAll() {
        isWallpaperActive = Wallpapers.isActive(context)
        activeKind = ModeStore.get(context)
        hasAudioPermission = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        is16BitActive = PlaybackCaptureHub.active
        spektremConfig = TuningStore.read(context)
        auroraConfig = AuroraConfigStore.read(context)
        SwitchWidgetProvider.refresh(context)
    }

    LaunchedEffect(initialTab, initialCustomizeKind) {
        selectedTab = initialTab
        if (initialCustomizeKind != null) editingKind = initialCustomizeKind
    }

    DisposableEffect(lifecycleOwner) {
        AuroraDiagnostics.init(context)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshAll()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        refreshAll()
    }

    val adaptiveAccent = when (selectedTab) {
        PrismTab.STUDIO -> PrismColors.forKind(activeKind)
        PrismTab.CUSTOMIZE -> PrismColors.forKind(editingKind)
        PrismTab.LAB -> PrismColors.LabMint
        PrismTab.SYSTEM -> PrismColors.SystemViolet
    }

    PrismNeonTheme(accent = adaptiveAccent) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(PrismColors.Obsidian)
                .statusBarsPadding()
        ) {
            val bottomContentPadding = PaddingValues(bottom = 112.dp)

            Crossfade(
                targetState = selectedTab,
                animationSpec = tween(220),
                label = "prismTabCrossfade"
            ) { tab ->
                when (tab) {
                    PrismTab.STUDIO -> StudioScreen(
                        isWallpaperActive = isWallpaperActive,
                        activeKind = activeKind,
                        hasAudioPermission = hasAudioPermission,
                        is16BitActive = is16BitActive,
                        spektremConfig = spektremConfig,
                        auroraConfig = auroraConfig,
                        onRequestAudioPermission = { permissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                        onOpenCustomize = { kind ->
                            editingKind = kind
                            selectedTab = PrismTab.CUSTOMIZE
                        },
                        onOpenDirector = { selectedTab = PrismTab.LAB },
                        onRefreshState = ::refreshAll,
                        contentBottomPadding = bottomContentPadding
                    )

                    PrismTab.CUSTOMIZE -> CustomizeScreen(
                        editingKind = editingKind,
                        onSelectEditingKind = { editingKind = it },
                        isWallpaperActive = isWallpaperActive,
                        activeKind = activeKind,
                        is16BitActive = is16BitActive,
                        spektremConfig = spektremConfig,
                        onUpdateSpektrem = { next ->
                            spektremConfig = next
                            TuningStore.write(context, next)
                        },
                        auroraConfig = auroraConfig,
                        onUpdateAurora = { next, saveCustomLook ->
                            auroraConfig = next
                            AuroraConfigStore.write(context, next, saveCustomLook = saveCustomLook)
                        },
                        onResetAurora = {
                            auroraConfig = AuroraConfigStore.resetLookToDefault(context)
                        },
                        onOpenDirector = { selectedTab = PrismTab.LAB },
                        onRefreshState = ::refreshAll,
                        contentBottomPadding = bottomContentPadding
                    )

                    PrismTab.LAB -> AuroraDirectorScreen(
                        hasAudioPermission = hasAudioPermission,
                        auroraConfig = auroraConfig,
                        onUpdateSyncMs = { nextMs ->
                            val updated = auroraConfig.copy(syncDelayMs = nextMs)
                            auroraConfig = updated
                            AuroraConfigStore.write(context, updated, saveCustomLook = false)
                        },
                        onRequestAudioPermission = { permissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                        contentBottomPadding = bottomContentPadding
                    )

                    PrismTab.SYSTEM -> SystemScreen(
                        hasAudioPermission = hasAudioPermission,
                        is16BitActive = is16BitActive,
                        auroraConfig = auroraConfig,
                        onRequestAudioPermission = { permissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                        onRefreshState = ::refreshAll,
                        contentBottomPadding = bottomContentPadding
                    )
                }
            }

            PrismFloatingBottomBar(
                selectedTab = selectedTab,
                onSelectTab = { selectedTab = it },
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }
    }
}
