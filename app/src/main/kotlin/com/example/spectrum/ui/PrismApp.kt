package com.example.spectrum.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.example.spectrum.SpectrumConfig
import com.example.spectrum.SwitchWidgetProvider
import com.example.spectrum.TuningStore
import com.example.spectrum.Wallpapers
import com.example.spectrum.aurora.gl.AuroraDiagnostics
import com.example.spectrum.aurora.model.AuroraConfig
import com.example.spectrum.aurora.model.AuroraConfigStore
import com.example.spectrum.ui.components.PrismFloatingBottomBar
import com.example.spectrum.ui.components.PrismTab
import com.example.spectrum.ui.screens.AuroraDirectorScreen
import com.example.spectrum.ui.screens.CustomizeScreen
import com.example.spectrum.ui.screens.StudioScreen
import com.example.spectrum.ui.screens.SystemScreen
import com.example.spectrum.ui.theme.LocalPrismRainbow
import com.example.spectrum.ui.theme.PrismColors
import com.example.spectrum.ui.theme.PrismNeonTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val UI_PREFS = "prysm_ui_prefs"
private const val KEY_SLIDERS_LOCKED = "sliders_locked"

/**
 * Scoped state holder so mutating slider configs in Customize ONLY recomposes Customize
 * instead of invalidating PrismApp, HorizontalPager, or sibling screens.
 * Also debounces SharedPreferences persistence on Dispatchers.IO to keep slider drags 120 FPS.
 */
@Stable
private class PrismUiStateHolder(
    private val appContext: Context,
    private val scope: CoroutineScope
) {
    var isWallpaperActive by mutableStateOf(Wallpapers.isActive(appContext))
    var activeKind by mutableStateOf(ModeStore.get(appContext))
    var hasAudioPermission by mutableStateOf(
        appContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    )
    var is16BitActive by mutableStateOf(PlaybackCaptureHub.active)
    var spektremConfig by mutableStateOf(TuningStore.read(appContext))
    var auroraConfig by mutableStateOf(AuroraConfigStore.read(appContext))
    var slidersLocked by mutableStateOf(
        appContext.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE).getBoolean(KEY_SLIDERS_LOCKED, false)
    )

    private var specSaveJob: Job? = null
    private var aurSaveJob: Job? = null

    fun refreshAll() {
        isWallpaperActive = Wallpapers.isActive(appContext)
        activeKind = ModeStore.get(appContext)
        hasAudioPermission = appContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        is16BitActive = PlaybackCaptureHub.active
        spektremConfig = TuningStore.read(appContext)
        auroraConfig = AuroraConfigStore.read(appContext)
        SwitchWidgetProvider.refresh(appContext)
    }

    fun toggleSlidersLocked() {
        val next = !slidersLocked
        slidersLocked = next
        appContext.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SLIDERS_LOCKED, next)
            .apply()
    }

    fun updateSpektrem(next: SpectrumConfig) {
        val prev = spektremConfig
        spektremConfig = next
        val widgetDirty = prev.theme != next.theme || prev.style != next.style || prev.showPeaks != next.showPeaks
        specSaveJob?.cancel()
        specSaveJob = scope.launch(Dispatchers.IO) {
            delay(40L)
            TuningStore.write(appContext, next)
            if (widgetDirty) {
                SwitchWidgetProvider.refresh(appContext)
            }
        }
    }

    fun updateAurora(next: AuroraConfig, saveCustomLook: Boolean) {
        auroraConfig = next
        aurSaveJob?.cancel()
        aurSaveJob = scope.launch(Dispatchers.IO) {
            delay(40L)
            AuroraConfigStore.write(appContext, next, saveCustomLook = saveCustomLook)
        }
    }

    fun updateAuroraSyncMs(nextMs: Int) {
        val updated = auroraConfig.copy(syncDelayMs = nextMs)
        updateAurora(updated, saveCustomLook = false)
    }

    fun resetAurora() {
        aurSaveJob?.cancel()
        auroraConfig = AuroraConfigStore.resetLookToDefault(appContext)
    }
}

/**
 * Unified Prism Neon Compose shell with smooth HorizontalPager tab swiping:
 *  0: Studio (Home cards for Spectrum & Aurora)
 *  1: Customize (LazyColumn Spectrum & Aurora editors with thumb-only grab + lock)
 *  2: Director (Pinned GLES 3.0 stage + Scenario Director, mounted only when settled)
 *  3: System (LazyColumn audio health, 16-bit capture & off-thread diagnostics)
 */
@Composable
fun PrismApp(
    initialTab: PrismTab = PrismTab.STUDIO,
    initialCustomizeKind: Wallpapers.Kind? = null
) {
    val context = LocalContext.current
    val appContext = remember(context) { context.applicationContext }
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val tabs = PrismTab.entries

    val uiState = remember(appContext) { PrismUiStateHolder(appContext, scope) }

    val pagerState = rememberPagerState(
        initialPage = initialTab.ordinal,
        pageCount = { tabs.size }
    )
    var editingKind by rememberSaveable {
        mutableStateOf(initialCustomizeKind ?: ModeStore.get(appContext))
    }
    var lastSyncedActiveKind by rememberSaveable { mutableStateOf(uiState.activeKind) }
    LaunchedEffect(uiState.activeKind) {
        if (uiState.activeKind != lastSyncedActiveKind) {
            lastSyncedActiveKind = uiState.activeKind
            editingKind = uiState.activeKind
        }
    }

    // Smooth click-glide indicator for distant tab jumps (avoids dragging intermediate pages)
    val clickGlowPos = remember { Animatable(initialTab.ordinal.toFloat()) }
    var useClickGlow by remember { mutableStateOf(false) }
    var navJob by remember { mutableStateOf<Job?>(null) }
    // Cold-start with 0 offscreen pages, then pre-warm all 4 lightweight shells after 350ms idle
    // so every tab swipe/tap has ZERO composition spike and preserves scroll position!
    var warmBeyondPages by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        delay(350L)
        warmBeyondPages = 3
    }

    fun navigateToTab(tab: PrismTab) {
        val target = tab.ordinal
        val current = pagerState.currentPage
        if (target == current && !useClickGlow) return

        navJob?.cancel()
        navJob = scope.launch {
            val distance = abs(target - current)
            if (distance == 1) {
                // Adjacent tab: silky 540ms page + neon glow glide together
                useClickGlow = false
                pagerState.animateScrollToPage(
                    page = target,
                    animationSpec = tween(durationMillis = 540, easing = FastOutSlowInEasing)
                )
            } else {
                // Distant tab (e.g. Studio -> System): jump page cleanly (no intermediate stutter)
                // while smoothly sweeping the bottom neon glow over 560ms!
                val startPos = if (useClickGlow) clickGlowPos.value
                else pagerState.currentPage + pagerState.currentPageOffsetFraction
                clickGlowPos.snapTo(startPos)
                useClickGlow = true
                pagerState.scrollToPage(target)
                try {
                    clickGlowPos.animateTo(
                        targetValue = target.toFloat(),
                        animationSpec = tween(durationMillis = 560, easing = FastOutSlowInEasing)
                    )
                } finally {
                    useClickGlow = false
                }
            }
        }
    }

    // If user begins a manual finger swipe while a click-glide is running, hand off immediately
    LaunchedEffect(pagerState.isScrollInProgress) {
        if (pagerState.isScrollInProgress && useClickGlow) {
            navJob?.cancel()
            useClickGlow = false
        }
    }

    LaunchedEffect(initialTab, initialCustomizeKind) {
        if (initialCustomizeKind != null) editingKind = initialCustomizeKind
        if (pagerState.currentPage != initialTab.ordinal) {
            useClickGlow = false
            pagerState.scrollToPage(initialTab.ordinal)
        }
    }

    DisposableEffect(lifecycleOwner) {
        AuroraDiagnostics.init(appContext)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) uiState.refreshAll()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        PlaybackCaptureHub.stateListener = {
            scope.launch(Dispatchers.Main.immediate) {
                uiState.is16BitActive = PlaybackCaptureHub.active
            }
        }
        onDispose {
            PlaybackCaptureHub.stateListener = null
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        uiState.refreshAll()
    }

    val selectedTab by remember { derivedStateOf { tabs[pagerState.currentPage] } }
    val isSettledOnDirector by remember {
        derivedStateOf {
            pagerState.settledPage == PrismTab.LAB.ordinal && !pagerState.isScrollInProgress
        }
    }

    // Back from any non-Studio tab glides smoothly back to Studio
    BackHandler(enabled = selectedTab != PrismTab.STUDIO) {
        navigateToTab(PrismTab.STUDIO)
    }

    // Whole-UI Aurora Rainbow mode activates whenever Aurora is active or selected in Customize
    val spectrumAccent = PrismColors.forSpectrumTheme(uiState.spektremConfig.theme)
    val isAuroraUiMode = if (selectedTab == PrismTab.CUSTOMIZE) {
        editingKind == Wallpapers.Kind.AURORA
    } else {
        uiState.activeKind == Wallpapers.Kind.AURORA
    }
    val tabAccents = remember(isAuroraUiMode, editingKind, spectrumAccent) {
        if (isAuroraUiMode) {
            PrismColors.AuroraTabAccents
        } else {
            listOf(
                spectrumAccent,
                if (editingKind == Wallpapers.Kind.SPECTRUM) spectrumAccent else PrismColors.AuroraAmber,
                spectrumAccent,
                spectrumAccent
            )
        }
    }
    val bottomContentPadding = remember { PaddingValues(bottom = 112.dp) }

    PrismNeonTheme {
        CompositionLocalProvider(LocalPrismRainbow provides isAuroraUiMode) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(PrismColors.Obsidian)
                    .statusBarsPadding()
            ) {
                HorizontalPager(
                    state = pagerState,
                    beyondViewportPageCount = warmBeyondPages,
                    key = { it },
                    modifier = Modifier.fillMaxSize()
                ) { page ->
                    when (tabs[page]) {
                        PrismTab.STUDIO -> StudioScreen(
                            isWallpaperActive = uiState.isWallpaperActive,
                            activeKind = uiState.activeKind,
                            hasAudioPermission = uiState.hasAudioPermission,
                            is16BitActive = uiState.is16BitActive,
                            spectrumConfig = uiState.spektremConfig,
                            spectrumAccent = spectrumAccent,
                            onRequestAudioPermission = { permissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                            onOpenCustomize = { kind ->
                                editingKind = kind
                                navigateToTab(PrismTab.CUSTOMIZE)
                            },
                            onRefreshState = uiState::refreshAll,
                            contentBottomPadding = bottomContentPadding
                        )

                        PrismTab.CUSTOMIZE -> CustomizeScreen(
                            editingKind = editingKind,
                            onSelectEditingKind = { editingKind = it },
                            slidersLocked = uiState.slidersLocked,
                            onToggleSlidersLocked = uiState::toggleSlidersLocked,
                            isWallpaperActive = uiState.isWallpaperActive,
                            activeKind = uiState.activeKind,
                            spektremConfig = uiState.spektremConfig,
                            onUpdateSpektrem = uiState::updateSpektrem,
                            auroraConfig = uiState.auroraConfig,
                            onUpdateAurora = uiState::updateAurora,
                            onResetAurora = uiState::resetAurora,
                            onOpenDirector = { navigateToTab(PrismTab.LAB) },
                            contentBottomPadding = bottomContentPadding
                        )

                        PrismTab.LAB -> AuroraDirectorScreen(
                            isStageActive = isSettledOnDirector,
                            hasAudioPermission = uiState.hasAudioPermission,
                            auroraConfig = uiState.auroraConfig,
                            appAccent = if (isAuroraUiMode) PrismColors.AuroraTabAccents[2] else spectrumAccent,
                            onUpdateSyncMs = uiState::updateAuroraSyncMs,
                            onRequestAudioPermission = { permissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                            contentBottomPadding = bottomContentPadding
                        )

                        PrismTab.SYSTEM -> SystemScreen(
                            hasAudioPermission = uiState.hasAudioPermission,
                            is16BitActive = uiState.is16BitActive,
                            auroraConfig = uiState.auroraConfig,
                            appAccent = if (isAuroraUiMode) PrismColors.AuroraTabAccents[3] else spectrumAccent,
                            onRequestAudioPermission = { permissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                            onRefreshState = uiState::refreshAll,
                            contentBottomPadding = bottomContentPadding
                        )
                    }
                }

                PrismFloatingBottomBar(
                    selectedTab = selectedTab,
                    indicatorPosProvider = {
                        if (useClickGlow) clickGlowPos.value
                        else pagerState.currentPage + pagerState.currentPageOffsetFraction
                    },
                    tabAccents = tabAccents,
                    rainbowMode = isAuroraUiMode,
                    onSelectTab = { tab ->
                        if (tab == PrismTab.CUSTOMIZE && selectedTab != PrismTab.CUSTOMIZE) {
                            editingKind = uiState.activeKind
                        }
                        navigateToTab(tab)
                    },
                    modifier = Modifier.align(Alignment.BottomCenter)
                )
            }
        }
    }
}
