package com.example.spectrum.ui.screens

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LinearScale
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.spectrum.IdleStyle
import com.example.spectrum.SetupActivity
import com.example.spectrum.SpectrumConfig
import com.example.spectrum.SpectrumStyle
import com.example.spectrum.SpectrumTheme
import com.example.spectrum.TuningStore
import com.example.spectrum.Wallpapers
import com.example.spectrum.aurora.model.AuroraConfig
import com.example.spectrum.aurora.model.AuroraDirectorBus
import com.example.spectrum.aurora.model.AuroraInstrumentId
import com.example.spectrum.aurora.model.AuroraOrganId
import com.example.spectrum.aurora.model.AuroraTelemetryHub
import com.example.spectrum.aurora.model.ModulationStrength
import com.example.spectrum.ui.components.CardGroupPosition
import com.example.spectrum.ui.components.PrismCard
import com.example.spectrum.ui.components.PrismGroupedItem
import com.example.spectrum.ui.components.PrismNeonButton
import com.example.spectrum.ui.components.PrismNeonSlider
import com.example.spectrum.ui.components.PrismSecondaryButton
import com.example.spectrum.ui.components.PrismSectionHeader
import com.example.spectrum.ui.components.PrismSegmentedControl
import com.example.spectrum.ui.components.PrismToggleRow
import com.example.spectrum.ui.theme.LocalPrismRainbow
import com.example.spectrum.ui.theme.PrismColors

private val ModeOptions = listOf("Spectrum", "Aurora")
private val BarCounts = listOf(32, 48, 64)
private val BarCountLabels = listOf("32 bars", "48 bars", "64 bars")
private val IdleStyleLabels = IdleStyle.entries.map { it.label }
private val StyleTileShape = RoundedCornerShape(14.dp)

@Composable
fun CustomizeScreen(
    editingKind: Wallpapers.Kind,
    onSelectEditingKind: (Wallpapers.Kind) -> Unit,
    slidersLocked: Boolean,
    onToggleSlidersLocked: () -> Unit,
    isWallpaperActive: Boolean,
    activeKind: Wallpapers.Kind,
    spektremConfig: SpectrumConfig,
    onUpdateSpektrem: (SpectrumConfig) -> Unit,
    auroraConfig: AuroraConfig,
    onUpdateAurora: (AuroraConfig, Boolean) -> Unit,
    onResetAurora: () -> Unit,
    onOpenDirector: () -> Unit,
    contentBottomPadding: PaddingValues = PaddingValues(bottom = 104.dp)
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val spectrumAccent = PrismColors.forSpectrumTheme(spektremConfig.theme)
    val accent = if (editingKind == Wallpapers.Kind.SPECTRUM) spectrumAccent else PrismColors.AuroraAmber

    var auroraSectionIdx by rememberSaveable { mutableIntStateOf(0) }
    var enabledMask by remember { mutableIntStateOf(AuroraDirectorBus.enabledOrgansMask) }
    var soloOrgan by remember { mutableStateOf(AuroraDirectorBus.soloOrgan) }
    var pickerInstrument by remember { mutableStateOf<AuroraInstrumentId?>(null) }
    var pickerDefaultStrength by remember { mutableStateOf(ModulationStrength.MEDIUM) }

    val needsStudioTelemetry = editingKind == Wallpapers.Kind.AURORA && auroraSectionIdx == 1
    DisposableEffect(needsStudioTelemetry) {
        if (needsStudioTelemetry) {
            AuroraTelemetryHub.acquireObserver()
        }
        onDispose {
            if (needsStudioTelemetry) {
                AuroraTelemetryHub.releaseObserver()
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 12.dp,
            bottom = contentBottomPadding.calculateBottomPadding()
        )
    ) {
        item(key = "header", contentType = "header") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    val rainbowMode = LocalPrismRainbow.current
                    Text(
                        text = if (editingKind == Wallpapers.Kind.AURORA) "Aurora Studio" else "Customize",
                        style = if (rainbowMode) {
                            MaterialTheme.typography.headlineLarge.copy(brush = PrismColors.AuroraTitleBrush)
                        } else {
                            MaterialTheme.typography.headlineLarge
                        }
                    )
                    Text(
                        text = if (slidersLocked) "Sliders locked · safe to scroll"
                        else "Grab thumb to slide · tap value to reset",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (slidersLocked) PrismColors.Warning else PrismColors.TextSecondary
                    )
                }

                // Option 4 Global Slider Lock Pill
                val lockColor = if (slidersLocked) PrismColors.Warning else PrismColors.TextSecondary
                Row(
                    modifier = Modifier
                        .background(
                            if (slidersLocked) PrismColors.Warning.copy(alpha = 0.16f) else PrismColors.Surface2,
                            CircleShape
                        )
                        .border(
                            1.dp,
                            if (slidersLocked) PrismColors.Warning.copy(alpha = 0.6f) else PrismColors.BorderStrong,
                            CircleShape
                        )
                        .clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onToggleSlidersLocked()
                        }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (slidersLocked) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                        contentDescription = if (slidersLocked) "Unlock sliders" else "Lock sliders",
                        tint = lockColor,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = if (slidersLocked) "LOCKED" else "LOCK",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.6.sp,
                        color = lockColor
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            PrismSegmentedControl(
                options = ModeOptions,
                selectedIndex = if (editingKind == Wallpapers.Kind.SPECTRUM) 0 else 1,
                accent = accent,
                onSelect = { idx ->
                    onSelectEditingKind(if (idx == 0) Wallpapers.Kind.SPECTRUM else Wallpapers.Kind.AURORA)
                }
            )
            Spacer(Modifier.height(14.dp))
        }

        if (editingKind == Wallpapers.Kind.SPECTRUM) {
            spectrumEditorItems(
                config = spektremConfig,
                accent = spectrumAccent,
                slidersLocked = slidersLocked,
                isCurrentActive = isWallpaperActive && (activeKind == Wallpapers.Kind.SPECTRUM),
                isWallpaperApplied = isWallpaperActive,
                onUpdate = onUpdateSpektrem,
                onReset = { onUpdateSpektrem(TuningStore.DEFAULTS) },
                onApplyOrSwitch = {
                    context.startActivity(
                        Intent(context, SetupActivity::class.java)
                            .putExtra(SetupActivity.EXTRA_TARGET, Wallpapers.Kind.SPECTRUM.key)
                    )
                }
            )
        } else {
            auroraStudioItems(
                context = context,
                config = auroraConfig,
                slidersLocked = slidersLocked,
                sectionIdx = auroraSectionIdx,
                onSelectSection = { auroraSectionIdx = it },
                enabledMask = enabledMask,
                soloOrgan = soloOrgan,
                onToggleOrgan = { organ ->
                    val cur = (AuroraDirectorBus.enabledOrgansMask and organ.bit) != 0
                    AuroraDirectorBus.setOrganEnabled(organ, !cur)
                    enabledMask = AuroraDirectorBus.enabledOrgansMask
                },
                onSoloOrgan = { organ ->
                    AuroraDirectorBus.toggleSolo(organ)
                    soloOrgan = AuroraDirectorBus.soloOrgan
                },
                onResetOrgans = {
                    AuroraDirectorBus.enabledOrgansMask = AuroraOrganId.ALL_BITS
                    AuroraDirectorBus.soloOrgan = null
                    enabledMask = AuroraDirectorBus.enabledOrgansMask
                    soloOrgan = null
                },
                onPickInstrumentTarget = { inst, defStrength ->
                    pickerDefaultStrength = defStrength
                    pickerInstrument = inst
                },
                isCurrentActive = isWallpaperActive && (activeKind == Wallpapers.Kind.AURORA),
                isWallpaperApplied = isWallpaperActive,
                onUpdate = onUpdateAurora,
                onReset = onResetAurora,
                onOpenDirector = onOpenDirector,
                onApplyOrSwitch = {
                    context.startActivity(
                        Intent(context, SetupActivity::class.java)
                            .putExtra(SetupActivity.EXTRA_TARGET, Wallpapers.Kind.AURORA.key)
                    )
                }
            )
        }
    }

    pickerInstrument?.let { activeInst ->
        AuroraTargetPickerSheet(
            activeInst = activeInst,
            config = auroraConfig,
            defaultStrength = pickerDefaultStrength,
            accent = PrismColors.AuroraAmber,
            onDismiss = { pickerInstrument = null },
            onSelectTarget = { nextEncoded ->
                onUpdateAurora(auroraConfig.copy(patchEncoded = nextEncoded), false)
                pickerInstrument = null
            }
        )
    }
}

private fun LazyListScope.spectrumEditorItems(
    config: SpectrumConfig,
    accent: Color,
    slidersLocked: Boolean,
    isCurrentActive: Boolean,
    isWallpaperApplied: Boolean,
    onUpdate: (SpectrumConfig) -> Unit,
    onReset: () -> Unit,
    onApplyOrSwitch: () -> Unit
) {
    val defaults = TuningStore.DEFAULTS

    item(key = "spec_style", contentType = "card") {
        PrismSectionHeader("Visual Style")
        PrismCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SpectrumStyle.entries.forEach { style ->
                    val selected = config.style == style
                    val icon: ImageVector = when (style) {
                        SpectrumStyle.BARS -> Icons.Rounded.BarChart
                        SpectrumStyle.WAVEFORM -> Icons.Rounded.GraphicEq
                        SpectrumStyle.HORIZON -> Icons.Rounded.LinearScale
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .background(if (selected) accent.copy(alpha = 0.16f) else PrismColors.Surface2, StyleTileShape)
                            .border(
                                1.dp,
                                if (selected) accent.copy(alpha = 0.6f) else PrismColors.BorderSubtle,
                                StyleTileShape
                            )
                            .clickable { onUpdate(config.copy(style = style)) }
                            .padding(vertical = 12.dp, horizontal = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = style.label,
                            tint = if (selected) accent else PrismColors.TextSecondary,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = style.label,
                            fontSize = 12.5.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) accent else PrismColors.TextPrimary
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(config.style.summary, style = MaterialTheme.typography.bodySmall)

            Spacer(Modifier.height(14.dp))
            Text("Idle Animation", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(6.dp))
            PrismSegmentedControl(
                options = IdleStyleLabels,
                selectedIndex = IdleStyle.entries.indexOf(config.idleStyle).coerceAtLeast(0),
                accent = accent,
                onSelect = { idx -> onUpdate(config.copy(idleStyle = IdleStyle.entries[idx])) }
            )
            Spacer(Modifier.height(6.dp))
            Text(config.idleStyle.summary, style = MaterialTheme.typography.bodySmall)
        }
    }

    item(key = "spec_theme", contentType = "card") {
        PrismSectionHeader("OLED Color Theme")
        PrismCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SpectrumTheme.entries.forEach { theme ->
                    val selected = config.theme == theme
                    val core = Color(theme.coreR, theme.coreG, theme.coreB)
                    val edge = Color(theme.edgeR, theme.edgeG, theme.edgeB)
                    Column(
                        modifier = Modifier
                            .background(if (selected) edge.copy(alpha = 0.16f) else PrismColors.Surface2, StyleTileShape)
                            .border(
                                1.5.dp,
                                if (selected) edge else PrismColors.BorderSubtle,
                                StyleTileShape
                            )
                            .clickable { onUpdate(config.copy(theme = theme)) }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .background(Brush.radialGradient(listOf(core, edge)), CircleShape)
                                .border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape)
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = theme.label,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) PrismColors.TextPrimary else PrismColors.TextSecondary
                        )
                    }
                }
            }
        }
    }

    item(key = "spec_geom_hdr", contentType = "header") {
        PrismSectionHeader("Geometry & Motion")
    }
    item(key = "spec_density", contentType = "segment") {
        PrismGroupedItem(CardGroupPosition.TOP) {
            Text("Bar Density", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(6.dp))
            PrismSegmentedControl(
                options = BarCountLabels,
                selectedIndex = BarCounts.indexOf(config.barCount).coerceAtLeast(0),
                accent = accent,
                onSelect = { idx -> onUpdate(config.copy(barCount = BarCounts[idx])) }
            )
            Spacer(Modifier.height(4.dp))
        }
    }
    item(key = "spec_s_height", contentType = "slider") {
        PrismGroupedItem(CardGroupPosition.MIDDLE) {
            PrismNeonSlider("Height", "Maximum vertical span on screen.", config.heightPct, 30, 100, { onUpdate(config.copy(heightPct = it)) }, defaultValue = defaults.heightPct, accent = accent, locked = slidersLocked)
        }
    }
    item(key = "spec_s_smooth", contentType = "slider") {
        PrismGroupedItem(CardGroupPosition.MIDDLE) {
            PrismNeonSlider("Smoothness", "0% = snappy transients, 100% = calm gliding decay.", config.smoothnessPct, 0, 100, { onUpdate(config.copy(smoothnessPct = it)) }, defaultValue = defaults.smoothnessPct, accent = accent, locked = slidersLocked)
        }
    }
    item(key = "spec_s_glow", contentType = "slider") {
        PrismGroupedItem(CardGroupPosition.MIDDLE) {
            PrismNeonSlider("Glow", "0% = crisp flat minimalist, higher = soft luminous halo.", config.glowPct, 0, 100, { onUpdate(config.copy(glowPct = it)) }, defaultValue = defaults.glowPct, accent = accent, locked = slidersLocked)
        }
    }
    item(key = "spec_toggles", contentType = "toggles") {
        PrismGroupedItem(CardGroupPosition.BOTTOM) {
            PrismToggleRow(
                title = "Peak Caps",
                subtitle = "Floating peak indicators above each bar (Bars style).",
                checked = config.showPeaks,
                accent = accent,
                onCheckedChange = { onUpdate(config.copy(showPeaks = it)) }
            )
            PrismToggleRow(
                title = "Page-Swipe Spin",
                subtitle = "360° spin with a 2× zoom sweep on home screen page swipes.",
                checked = config.scrollTilt,
                accent = accent,
                onCheckedChange = { onUpdate(config.copy(scrollTilt = it)) }
            )
        }
    }

    item(key = "spec_bal_hdr", contentType = "header") {
        PrismSectionHeader("Frequency Balance")
    }
    item(key = "spec_s_bass", contentType = "slider") {
        PrismGroupedItem(CardGroupPosition.TOP) {
            PrismNeonSlider("Bass", "Low end on the left (45–220 Hz).", config.bassPct, 0, 200, { onUpdate(config.copy(bassPct = it)) }, defaultValue = defaults.bassPct, accent = accent, locked = slidersLocked)
        }
    }
    item(key = "spec_s_mid", contentType = "slider") {
        PrismGroupedItem(CardGroupPosition.MIDDLE) {
            PrismNeonSlider("Vocals & Mids", "Voices and instruments in the center (380 Hz–3 kHz).", config.vocalPct, 0, 200, { onUpdate(config.copy(vocalPct = it)) }, defaultValue = defaults.vocalPct, accent = accent, locked = slidersLocked)
        }
    }
    item(key = "spec_s_treb", contentType = "slider") {
        PrismGroupedItem(CardGroupPosition.BOTTOM) {
            PrismNeonSlider("Treble", "Hi-hats and highs on the right (5.5–12 kHz).", config.treblePct, 0, 200, { onUpdate(config.copy(treblePct = it)) }, defaultValue = defaults.treblePct, accent = accent, locked = slidersLocked)
        }
    }

    item(key = "spec_footer", contentType = "actions") {
        Spacer(Modifier.height(16.dp))
        if (!isCurrentActive) {
            PrismNeonButton(
                text = if (isWallpaperApplied) "Switch to Spectrum" else "Apply Spectrum",
                icon = Icons.Rounded.Bolt,
                accent = accent,
                onClick = onApplyOrSwitch,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
        }
        PrismSecondaryButton(
            text = "Reset Spectrum to Defaults",
            icon = Icons.Rounded.RestartAlt,
            onClick = onReset,
            modifier = Modifier.fillMaxWidth()
        )
    }
}
