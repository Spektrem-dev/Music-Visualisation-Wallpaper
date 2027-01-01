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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.LinearScale
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.spectrum.IdleStyle
import com.example.spectrum.PlaybackCaptureActivity
import com.example.spectrum.PlaybackCaptureHub
import com.example.spectrum.PlaybackCaptureService
import com.example.spectrum.SetupActivity
import com.example.spectrum.SpectrumConfig
import com.example.spectrum.SpectrumStyle
import com.example.spectrum.SpectrumTheme
import com.example.spectrum.TuningStore
import com.example.spectrum.Wallpapers
import com.example.spectrum.aurora.model.AuroraConfig
import com.example.spectrum.ui.components.PrismCard
import com.example.spectrum.ui.components.PrismNeonButton
import com.example.spectrum.ui.components.PrismNeonSlider
import com.example.spectrum.ui.components.PrismSecondaryButton
import com.example.spectrum.ui.components.PrismSectionHeader
import com.example.spectrum.ui.components.PrismSegmentedControl
import com.example.spectrum.ui.components.PrismToggleRow
import com.example.spectrum.ui.components.SpektremLivePreview
import com.example.spectrum.ui.theme.PrismColors

@Composable
fun CustomizeScreen(
    editingKind: Wallpapers.Kind,
    onSelectEditingKind: (Wallpapers.Kind) -> Unit,
    isWallpaperActive: Boolean,
    activeKind: Wallpapers.Kind,
    is16BitActive: Boolean,
    spektremConfig: SpectrumConfig,
    onUpdateSpektrem: (SpectrumConfig) -> Unit,
    auroraConfig: AuroraConfig,
    onUpdateAurora: (AuroraConfig, Boolean) -> Unit,
    onResetAurora: () -> Unit,
    onOpenDirector: () -> Unit,
    onRefreshState: () -> Unit,
    contentBottomPadding: PaddingValues = PaddingValues(bottom = 104.dp)
) {
    val context = LocalContext.current
    val accent = PrismColors.forKind(editingKind)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 12.dp)
            .padding(contentBottomPadding)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    text = if (editingKind == Wallpapers.Kind.AURORA) "Aurora Studio" else "Customize",
                    style = MaterialTheme.typography.headlineLarge
                )
                Text(
                    text = "Tap any modified value pill to reset to default",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        PrismSegmentedControl(
            options = listOf("Spektrem", "Aurora"),
            selectedIndex = if (editingKind == Wallpapers.Kind.SPECTRUM) 0 else 1,
            accent = accent,
            onSelect = { idx ->
                onSelectEditingKind(if (idx == 0) Wallpapers.Kind.SPECTRUM else Wallpapers.Kind.AURORA)
            }
        )

        Spacer(Modifier.height(14.dp))

        if (editingKind == Wallpapers.Kind.SPECTRUM) {
            SpektremLivePreview(
                config = spektremConfig,
                modifier = Modifier.fillMaxWidth().height(124.dp)
            )
            Spacer(Modifier.height(6.dp))
            SpektremEditor(
                config = spektremConfig,
                is16BitActive = is16BitActive,
                isCurrentActive = isWallpaperActive && activeKind == Wallpapers.Kind.SPECTRUM,
                isWallpaperApplied = isWallpaperActive,
                onUpdate = onUpdateSpektrem,
                onReset = { onUpdateSpektrem(TuningStore.DEFAULTS) },
                onToggle16Bit = {
                    if (PlaybackCaptureHub.active) {
                        PlaybackCaptureService.stop(context)
                        onRefreshState()
                    } else {
                        context.startActivity(Intent(context, PlaybackCaptureActivity::class.java))
                    }
                },
                onApplyOrSwitch = {
                    context.startActivity(
                        Intent(context, SetupActivity::class.java)
                            .putExtra(SetupActivity.EXTRA_TARGET, Wallpapers.Kind.SPECTRUM.key)
                    )
                }
            )
        } else {
            AuroraStudioEditor(
                config = auroraConfig,
                isCurrentActive = isWallpaperActive && activeKind == Wallpapers.Kind.AURORA,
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
}

/**
 * Spektrem customization UI preserved intact from prism-neon-ui-rebuild.
 */
@Composable
private fun SpektremEditor(
    config: SpectrumConfig,
    is16BitActive: Boolean,
    isCurrentActive: Boolean,
    isWallpaperApplied: Boolean,
    onUpdate: (SpectrumConfig) -> Unit,
    onReset: () -> Unit,
    onToggle16Bit: () -> Unit,
    onApplyOrSwitch: () -> Unit
) {
    val accent = PrismColors.SpektremCyan
    val defaults = TuningStore.DEFAULTS
    val barCounts = remember { listOf(32, 48, 64) }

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
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (selected) accent.copy(alpha = 0.16f) else PrismColors.Surface2)
                        .border(
                            1.dp,
                            if (selected) accent.copy(alpha = 0.6f) else PrismColors.BorderSubtle,
                            RoundedCornerShape(14.dp)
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
        val idleStyles = IdleStyle.entries
        PrismSegmentedControl(
            options = idleStyles.map { it.label },
            selectedIndex = idleStyles.indexOf(config.idleStyle).coerceAtLeast(0),
            accent = accent,
            onSelect = { idx -> onUpdate(config.copy(idleStyle = idleStyles[idx])) }
        )
        Spacer(Modifier.height(6.dp))
        Text(config.idleStyle.summary, style = MaterialTheme.typography.bodySmall)
    }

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
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (selected) edge.copy(alpha = 0.16f) else PrismColors.Surface2)
                        .border(
                            1.5.dp,
                            if (selected) edge else PrismColors.BorderSubtle,
                            RoundedCornerShape(14.dp)
                        )
                        .clickable { onUpdate(config.copy(theme = theme)) }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(Brush.radialGradient(listOf(core, edge)))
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

    PrismSectionHeader("Geometry & Motion")
    PrismCard {
        Text("Bar Density", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(6.dp))
        PrismSegmentedControl(
            options = barCounts.map { "$it bars" },
            selectedIndex = barCounts.indexOf(config.barCount).coerceAtLeast(0),
            accent = accent,
            onSelect = { idx -> onUpdate(config.copy(barCount = barCounts[idx])) }
        )
        Spacer(Modifier.height(8.dp))

        PrismNeonSlider(
            title = "Height",
            hint = "Maximum vertical span on screen.",
            value = config.heightPct,
            min = 30,
            max = 100,
            defaultValue = defaults.heightPct,
            accent = accent,
            onValueChange = { onUpdate(config.copy(heightPct = it)) }
        )
        PrismNeonSlider(
            title = "Smoothness",
            hint = "0% = snappy transients, 100% = calm gliding decay.",
            value = config.smoothnessPct,
            min = 0,
            max = 100,
            defaultValue = defaults.smoothnessPct,
            accent = accent,
            onValueChange = { onUpdate(config.copy(smoothnessPct = it)) }
        )
        PrismNeonSlider(
            title = "Glow",
            hint = "0% = crisp flat minimalist, higher = soft luminous halo.",
            value = config.glowPct,
            min = 0,
            max = 100,
            defaultValue = defaults.glowPct,
            accent = accent,
            onValueChange = { onUpdate(config.copy(glowPct = it)) }
        )

        Spacer(Modifier.height(4.dp))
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

    PrismSectionHeader("Frequency Balance")
    PrismCard {
        PrismNeonSlider(
            title = "Bass",
            hint = "Low end on the left (45–220 Hz).",
            value = config.bassPct,
            min = 0,
            max = 200,
            defaultValue = defaults.bassPct,
            accent = accent,
            onValueChange = { onUpdate(config.copy(bassPct = it)) }
        )
        PrismNeonSlider(
            title = "Vocals & Mids",
            hint = "Voices and instruments in the center (380 Hz–3 kHz).",
            value = config.vocalPct,
            min = 0,
            max = 200,
            defaultValue = defaults.vocalPct,
            accent = accent,
            onValueChange = { onUpdate(config.copy(vocalPct = it)) }
        )
        PrismNeonSlider(
            title = "Treble",
            hint = "Hi-hats and highs on the right (5.5–12 kHz).",
            value = config.treblePct,
            min = 0,
            max = 200,
            defaultValue = defaults.treblePct,
            accent = accent,
            onValueChange = { onUpdate(config.copy(treblePct = it)) }
        )
    }

    PrismSectionHeader("Audio Engine")
    PrismCard(highlightColor = if (is16BitActive) PrismColors.LabMint else null) {
        Text(
            "Uses 8-bit Visualizer by default. Enable 16-bit playback capture for cleaner dynamics and zero quantization noise.",
            style = MaterialTheme.typography.bodySmall
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Status: ${PlaybackCaptureHub.status}",
            style = MaterialTheme.typography.bodySmall,
            color = if (is16BitActive) PrismColors.LabMint else PrismColors.TextSecondary,
            fontWeight = FontWeight.Medium
        )
        Spacer(Modifier.height(12.dp))
        PrismSecondaryButton(
            text = if (is16BitActive) "Stop 16-Bit Capture" else "Enable 16-Bit Capture",
            icon = Icons.Rounded.HighQuality,
            tint = if (is16BitActive) PrismColors.LabMint else PrismColors.TextPrimary,
            borderColor = if (is16BitActive) PrismColors.LabMint.copy(alpha = 0.5f) else PrismColors.BorderStrong,
            onClick = onToggle16Bit,
            modifier = Modifier.fillMaxWidth()
        )
    }

    Spacer(Modifier.height(16.dp))
    if (!isCurrentActive) {
        PrismNeonButton(
            text = if (isWallpaperApplied) "Switch to Spektrem" else "Apply Spektrem",
            icon = Icons.Rounded.Bolt,
            accent = accent,
            onClick = onApplyOrSwitch,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(10.dp))
    }
    PrismSecondaryButton(
        text = "Reset Spektrem to Defaults",
        icon = Icons.Rounded.RestartAlt,
        onClick = onReset,
        modifier = Modifier.fillMaxWidth()
    )
}
