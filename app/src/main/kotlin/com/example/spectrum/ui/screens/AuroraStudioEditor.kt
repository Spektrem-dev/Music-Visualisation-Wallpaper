package com.example.spectrum.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Display
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.spectrum.aurora.gl.AuroraLiveStageView
import com.example.spectrum.aurora.model.AuroraConfig
import com.example.spectrum.aurora.model.AuroraConfigStore
import com.example.spectrum.aurora.model.AuroraDirectorBus
import com.example.spectrum.aurora.model.AuroraInstrumentId
import com.example.spectrum.aurora.model.AuroraOrganId
import com.example.spectrum.aurora.model.AuroraPatch
import com.example.spectrum.aurora.model.AuroraTargetId
import com.example.spectrum.aurora.model.AuroraTelemetryHub
import com.example.spectrum.aurora.model.ModulationStrength
import com.example.spectrum.aurora.model.ScenarioSnapshotFormatter
import com.example.spectrum.ui.components.PrismCard
import com.example.spectrum.ui.components.PrismChipRow
import com.example.spectrum.ui.components.PrismMeterBar
import com.example.spectrum.ui.components.PrismNeonButton
import com.example.spectrum.ui.components.PrismNeonSlider
import com.example.spectrum.ui.components.PrismSecondaryButton
import com.example.spectrum.ui.components.PrismSectionHeader
import com.example.spectrum.ui.components.PrismSegmentedControl
import com.example.spectrum.ui.components.PrismStatusBadge
import com.example.spectrum.ui.components.PrismToggleRow
import com.example.spectrum.ui.theme.PrismColors
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * Clean-slate Aurora Studio UI built in the Prism Neon design language specifically around
 * the rebuilt "$$$ Royal - Mashup (197)" organ & instrument architecture.
 */
@Composable
fun AuroraStudioEditor(
    config: AuroraConfig,
    isCurrentActive: Boolean,
    isWallpaperApplied: Boolean,
    onUpdate: (AuroraConfig, Boolean) -> Unit,
    onReset: () -> Unit,
    onOpenDirector: () -> Unit,
    onApplyOrSwitch: () -> Unit
) {
    val context = LocalContext.current
    val accent = PrismColors.AuroraAmber
    val base = remember { AuroraConfigStore.PRESETS.first().config }

    var sectionIdx by rememberSaveable { mutableIntStateOf(0) }
    var telemetry by remember { mutableStateOf(AuroraTelemetryHub.latest) }
    var enabledMask by remember { mutableIntStateOf(AuroraDirectorBus.enabledOrgansMask) }
    var soloOrgan by remember { mutableStateOf(AuroraDirectorBus.soloOrgan) }

    LaunchedEffect(Unit) {
        while (true) {
            telemetry = AuroraTelemetryHub.latest
            enabledMask = AuroraDirectorBus.enabledOrgansMask
            soloOrgan = AuroraDirectorBus.soloOrgan
            delay(50L)
        }
    }

    // 1. Real OpenGL ES 3.0 Live Aurora Stage
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(210.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(Color.Black)
            .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(20.dp))
    ) {
        AuroraLiveStageView(
            config = config,
            modifier = Modifier.fillMaxSize()
        )

        // Top-left live Scenario & BPM HUD
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PrismStatusBadge(
                text = telemetry.scenario.label,
                color = accent
            )
            if (telemetry.bpm > 0f) {
                PrismStatusBadge(
                    text = "${telemetry.bpm.toInt()} BPM",
                    color = PrismColors.LabMint,
                    showDot = false
                )
            }
        }

        // Top-right 1-Tap Copy AI Snapshot chip
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(10.dp)
                .clip(CircleShape)
                .background(PrismColors.Obsidian.copy(alpha = 0.78f))
                .border(1.dp, PrismColors.LabMint.copy(alpha = 0.5f), CircleShape)
                .clickable {
                    val report = ScenarioSnapshotFormatter.formatForAi(telemetry, config)
                    copyToClipboard(context, "Aurora Scenario Snapshot", report)
                    Toast.makeText(context, "Scenario Snapshot copied for AI", Toast.LENGTH_SHORT).show()
                }
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.ContentCopy,
                contentDescription = "Copy Scenario Snapshot",
                tint = PrismColors.LabMint,
                modifier = Modifier.size(13.dp)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = "SNAPSHOT",
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.6.sp,
                color = PrismColors.LabMint
            )
        }

        // Bottom live attribution strip (when soloed or active modulations are running)
        val bottomNote = when {
            soloOrgan != null -> "SOLO: ${soloOrgan!!.label} (tap Solo again to exit)"
            telemetry.attributions.isNotEmpty() -> telemetry.attributions.take(2).joinToString(" · ")
            else -> "Portrait-Fit Royal 197 · ${telemetry.sourceLabel}"
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(10.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(PrismColors.Obsidian.copy(alpha = 0.74f))
                .padding(horizontal = 10.dp, vertical = 4.dp)
        ) {
            Text(
                text = bottomNote,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.5.sp,
                color = if (soloOrgan != null) PrismColors.Warning else PrismColors.TextSecondary,
                maxLines = 1
            )
        }
    }

    Spacer(Modifier.height(12.dp))

    // 2. Style Presets Strip
    val presetIdx = remember(config) {
        AuroraConfigStore.PRESETS.indexOfFirst { it.config.lookSignature() == config.lookSignature() }
    }
    val activeChip = if (presetIdx >= 0) presetIdx else AuroraConfigStore.PRESETS.size

    PrismCard(contentPadding = PaddingValues(14.dp)) {
        PrismChipRow(
            labels = remember { AuroraConfigStore.PRESETS.map { it.name } + "Custom" },
            selectedIndex = activeChip,
            accent = accent,
            onSelect = { idx ->
                if (idx < AuroraConfigStore.PRESETS.size) {
                    onUpdate(config.withLookOf(AuroraConfigStore.PRESETS[idx].config), false)
                } else {
                    val saved = AuroraConfigStore.readCustomLook(context)
                    if (saved != null) onUpdate(config.withLookOf(saved), false)
                }
            }
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = if (activeChip < AuroraConfigStore.PRESETS.size) AuroraConfigStore.PRESETS[activeChip].summary
            else "Your custom organ & look balance (kept safe while previewing presets).",
            style = MaterialTheme.typography.bodySmall
        )
    }

    Spacer(Modifier.height(12.dp))

    // 3. Three Clean Purpose-Built Studio Sections
    PrismSegmentedControl(
        options = listOf("Organs & Look", "Instruments", "Engine & Sync"),
        selectedIndex = sectionIdx,
        accent = accent,
        onSelect = { sectionIdx = it }
    )

    Spacer(Modifier.height(10.dp))

    when (sectionIdx) {
        0 -> AuroraOrgansAndLookSection(
            config = config,
            base = base,
            accent = accent,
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
            onUpdate = { onUpdate(it, true) }
        )

        1 -> AuroraInstrumentsSection(
            config = config,
            telemetry = telemetry,
            accent = accent,
            onOpenDirector = onOpenDirector,
            onUpdate = { onUpdate(it, false) }
        )

        2 -> AuroraEngineAndSyncSection(
            config = config,
            base = base,
            accent = accent,
            onUpdate = { onUpdate(it, false) }
        )
    }

    Spacer(Modifier.height(16.dp))
    if (!isCurrentActive) {
        PrismNeonButton(
            text = if (isWallpaperApplied) "Switch Home Wallpaper to Aurora" else "Apply Aurora Wallpaper",
            icon = Icons.Rounded.Bolt,
            accent = accent,
            onClick = onApplyOrSwitch,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(10.dp))
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        PrismSecondaryButton(
            text = "Scenario Director",
            icon = Icons.Rounded.GraphicEq,
            tint = PrismColors.LabMint,
            borderColor = PrismColors.LabMint.copy(alpha = 0.45f),
            onClick = onOpenDirector,
            modifier = Modifier.weight(1f)
        )
        PrismSecondaryButton(
            text = "Reset Look",
            icon = Icons.Rounded.RestartAlt,
            onClick = onReset,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun AuroraOrgansAndLookSection(
    config: AuroraConfig,
    base: AuroraConfig,
    accent: Color,
    enabledMask: Int,
    soloOrgan: AuroraOrganId?,
    onToggleOrgan: (AuroraOrganId) -> Unit,
    onSoloOrgan: (AuroraOrganId) -> Unit,
    onResetOrgans: () -> Unit,
    onUpdate: (AuroraConfig) -> Unit
) {
    PrismSectionHeader(
        title = "Aurora Organs (Isolate & Inspect)",
        trailing = if (soloOrgan != null || enabledMask != AuroraOrganId.ALL_BITS) {
            {
                Text(
                    text = "Reset Organs",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = PrismColors.Warning,
                    modifier = Modifier.clickable { onResetOrgans() }
                )
            }
        } else null
    )

    PrismCard(contentPadding = PaddingValues(12.dp)) {
        Text(
            "Solo or mute any organ of Royal 197 in the live stage above to see exactly what each layer contributes.",
            style = MaterialTheme.typography.bodySmall
        )
        Spacer(Modifier.height(10.dp))

        AuroraOrganId.entries.forEach { organ ->
            val enabled = (enabledMask and organ.bit) != 0
            val isSolo = soloOrgan == organ
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (isSolo) PrismColors.Warning.copy(alpha = 0.12f) else PrismColors.Surface2)
                    .border(
                        1.dp,
                        when {
                            isSolo -> PrismColors.Warning.copy(alpha = 0.6f)
                            enabled -> PrismColors.BorderSubtle
                            else -> PrismColors.BorderSubtle.copy(alpha = 0.4f)
                        },
                        RoundedCornerShape(12.dp)
                    )
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = organ.label,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (enabled) PrismColors.TextPrimary else PrismColors.TextTertiary
                    )
                    Text(
                        text = organ.role,
                        fontSize = 11.sp,
                        color = PrismColors.TextSecondary,
                        maxLines = 1
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallPillAction(
                        label = "SOLO",
                        active = isSolo,
                        activeColor = PrismColors.Warning,
                        onClick = { onSoloOrgan(organ) }
                    )
                    SmallPillAction(
                        label = if (enabled) "ON" else "OFF",
                        active = enabled,
                        activeColor = accent,
                        onClick = { onToggleOrgan(organ) }
                    )
                }
            }
        }
    }

    PrismSectionHeader("Three Aurora Ribbons (Portrait-Fitted)")
    PrismCard {
        PrismNeonSlider(
            title = "Ribbon Speed",
            hint = "How fast Outer, Middle, and Core ribbons flow (auto-scales with song BPM).",
            value = config.ribbonSpeedPct,
            min = 10,
            max = 250,
            defaultValue = base.ribbonSpeedPct,
            accent = accent,
            onValueChange = { onUpdate(config.copy(ribbonSpeedPct = it)) }
        )
        PrismNeonSlider(
            title = "Portrait Span",
            hint = "100% fits all three ribbons cleanly inside your phone screen with zero side-clipping.",
            value = config.ribbonSpanPct,
            min = 60,
            max = 130,
            defaultValue = base.ribbonSpanPct,
            accent = accent,
            onValueChange = { onUpdate(config.copy(ribbonSpanPct = it)) }
        )
        PrismNeonSlider(
            title = "Crispness Ceiling (Anti-Smear)",
            hint = "Soft-caps ribbon velocity in loud drops so lines stay thin instead of smearing into a blob.",
            value = config.crispnessLimitPct,
            min = 105,
            max = 300,
            defaultValue = base.crispnessLimitPct,
            accent = accent,
            format = { if (it >= 300) "off" else "$it%" },
            onValueChange = { onUpdate(config.copy(crispnessLimitPct = it)) }
        )
        PrismNeonSlider(
            title = "Bass Drive",
            hint = "Low-end pull on ribbon speed and waveform ripple.",
            value = config.bassPct,
            min = 0,
            max = 250,
            defaultValue = base.bassPct,
            accent = accent,
            onValueChange = { onUpdate(config.copy(bassPct = it)) }
        )
        PrismNeonSlider(
            title = "Mids & Vocals",
            hint = "Midrange weight feeding beat energy.",
            value = config.midPct,
            min = 0,
            max = 250,
            defaultValue = base.midPct,
            accent = accent,
            onValueChange = { onUpdate(config.copy(midPct = it)) }
        )
        PrismNeonSlider(
            title = "Highs & Air",
            hint = "Treble energy feeding beat accents.",
            value = config.trebPct,
            min = 0,
            max = 250,
            defaultValue = base.trebPct,
            accent = accent,
            onValueChange = { onUpdate(config.copy(trebPct = it)) }
        )
    }

    PrismSectionHeader("Warp Field, Bloom Halo & Kaleidoscope")
    PrismCard {
        PrismNeonSlider(
            title = "Beat Zoom (WarpField)",
            hint = "Radial outward zoom burst on beats (protected by anti-flash wake ramp).",
            value = config.beatPulsePct,
            min = 0,
            max = 250,
            defaultValue = base.beatPulsePct,
            accent = accent,
            onValueChange = { onUpdate(config.copy(beatPulsePct = it)) }
        )
        PrismNeonSlider(
            title = "Color & Swirl Rate",
            hint = "Overall rate of palette cycling and organic feedback curl.",
            value = config.motionPct,
            min = 10,
            max = 250,
            defaultValue = base.motionPct,
            accent = accent,
            onValueChange = { onUpdate(config.copy(motionPct = it)) }
        )
        PrismNeonSlider(
            title = "Trail Persistence",
            hint = "Length of reaction-diffusion afterimages (50% = original Royal 197).",
            value = config.trailsPct,
            min = 0,
            max = 90,
            defaultValue = base.trailsPct,
            accent = accent,
            onValueChange = { onUpdate(config.copy(trailsPct = it)) }
        )
        PrismNeonSlider(
            title = "Halo Glow (BloomHalo)",
            hint = "3-stage soft Gaussian aurora bloom behind sharp ribbons.",
            value = config.glowPct,
            min = 0,
            max = 250,
            defaultValue = base.glowPct,
            accent = accent,
            onValueChange = { onUpdate(config.copy(glowPct = it)) }
        )
        PrismNeonSlider(
            title = "Mirror Symmetry (Kaleidoscope)",
            hint = "100% = full 180° point-symmetry reflection; 0% = single unmirrored field.",
            value = config.mirrorPct,
            min = 0,
            max = 100,
            defaultValue = base.mirrorPct,
            accent = accent,
            onValueChange = { onUpdate(config.copy(mirrorPct = it)) }
        )
        PrismNeonSlider(
            title = "Veil Contrast (RotatingVeil)",
            hint = "Strength of the rotating dark gradient shadow that carves depth.",
            value = config.veilPct,
            min = 0,
            max = 200,
            defaultValue = base.veilPct,
            accent = accent,
            onValueChange = { onUpdate(config.copy(veilPct = it)) }
        )
        PrismNeonSlider(
            title = "Luminance",
            hint = "Overall aurora output brightness.",
            value = config.brightPct,
            min = 25,
            max = 200,
            defaultValue = base.brightPct,
            accent = accent,
            onValueChange = { onUpdate(config.copy(brightPct = it)) }
        )
    }

    PrismSectionHeader("Silence & Idle Drift")
    PrismCard {
        PrismNeonSlider(
            title = "Idle Drift Speed",
            hint = "Calm drift speed when no music is playing.",
            value = config.idleSpeedPct,
            min = 0,
            max = 100,
            defaultValue = base.idleSpeedPct,
            accent = accent,
            onValueChange = { onUpdate(config.copy(idleSpeedPct = it)) }
        )
        PrismNeonSlider(
            title = "Idle Brightness",
            hint = "Dimmed OLED luminance during silence.",
            value = config.idleBrightPct,
            min = 10,
            max = 100,
            defaultValue = base.idleBrightPct,
            accent = accent,
            onValueChange = { onUpdate(config.copy(idleBrightPct = it)) }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AuroraInstrumentsSection(
    config: AuroraConfig,
    telemetry: com.example.spectrum.aurora.model.AuroraTelemetry,
    accent: Color,
    onOpenDirector: () -> Unit,
    onUpdate: (AuroraConfig) -> Unit
) {
    val patch = remember(config.patchEncoded) { AuroraPatch.parse(config.patchEncoded) }
    val encoded = remember(patch) { patch.encode() }

    var pickerInstrument by remember { mutableStateOf<AuroraInstrumentId?>(null) }
    var pickerDefaultStrength by remember { mutableStateOf(ModulationStrength.MEDIUM) }

    PrismCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Native Organ Patch Bay", style = MaterialTheme.typography.titleMedium)
            PrismStatusBadge(
                text = if (patch.isEmpty) "Pure 197" else "${patch.routes.size} Mapped",
                color = if (patch.isEmpty) PrismColors.TextSecondary else accent,
                showDot = patch.isNotEmpty
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "Instruments drive Aurora's real organs directly (ribbons, warp field, halo, veil, symmetry) with dominance-vetoed drum detection.",
            style = MaterialTheme.typography.bodySmall
        )
        Spacer(Modifier.height(12.dp))

        val starterIdx = AuroraPatch.STARTERS.indexOfFirst {
            AuroraPatch.parse(it.encoded).encode() == encoded
        }
        PrismChipRow(
            labels = remember { AuroraPatch.STARTERS.map { it.label } },
            selectedIndex = starterIdx,
            accent = accent,
            onSelect = { idx ->
                onUpdate(config.copy(patchEncoded = AuroraPatch.STARTERS[idx].encoded))
            }
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = if (starterIdx >= 0) AuroraPatch.STARTERS[starterIdx].summary
            else "Custom native organ patch (${patch.routes.size} active routes).",
            style = MaterialTheme.typography.bodySmall
        )

        if (patch.isNotEmpty) {
            Spacer(Modifier.height(10.dp))
            PrismSecondaryButton(
                text = "Clear All Instrument Routes",
                icon = Icons.Rounded.DeleteOutline,
                onClick = { onUpdate(config.copy(patchEncoded = "")) },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    PrismSectionHeader("Anti-False-Trigger Drum Trim")
    PrismCard {
        PrismNeonSlider(
            title = "Kick Sensitivity (40–130 Hz)",
            hint = "Status: ${telemetry.lastKickReason}",
            value = config.kickSensitivityPct,
            min = 50,
            max = 150,
            defaultValue = 100,
            accent = accent,
            onValueChange = { onUpdate(config.copy(kickSensitivityPct = it)) }
        )
        PrismNeonSlider(
            title = "Snare Sensitivity (Broadband Crack)",
            hint = "Status: ${telemetry.lastSnareReason}",
            value = config.snareSensitivityPct,
            min = 50,
            max = 150,
            defaultValue = 100,
            accent = accent,
            onValueChange = { onUpdate(config.copy(snareSensitivityPct = it)) }
        )
        PrismNeonSlider(
            title = "Hi-Hat Sensitivity (8–16 kHz Air)",
            hint = "Status: ${telemetry.lastHatReason}",
            value = config.hatSensitivityPct,
            min = 50,
            max = 150,
            defaultValue = 100,
            accent = accent,
            onValueChange = { onUpdate(config.copy(hatSensitivityPct = it)) }
        )
    }

    PrismSectionHeader("Instruments → Native Organs")

    AuroraInstrumentId.entries.forEach { inst ->
        val route = patch.routeFor(inst)
        val liveVal = telemetry.instrument(inst)
        val hitCount = when (inst) {
            AuroraInstrumentId.KICK -> telemetry.kickHits
            AuroraInstrumentId.SNARE -> telemetry.snareHits
            AuroraInstrumentId.HI_HAT -> telemetry.hatHits
            AuroraInstrumentId.DROP -> telemetry.dropHits
            else -> -1
        }

        PrismCard(
            highlightColor = if (route != null) accent else null,
            contentPadding = PaddingValues(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(inst.label, style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (hitCount >= 0) "HIT · #$hitCount" else "CURVE",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.5.sp,
                            color = PrismColors.TextSecondary
                        )
                    }
                    Text(inst.summary, fontSize = 11.5.sp, color = PrismColors.TextSecondary)
                }
                if (inst.isHit) {
                    SmallPillAction(
                        label = "TEST",
                        active = liveVal > 0.35f,
                        activeColor = PrismColors.LabMint,
                        onClick = { AuroraDirectorBus.fireManualTrigger(inst) }
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            PrismMeterBar(
                label = if (route != null) route.target.label else "Unassigned",
                valueText = String.format(Locale.US, "%.2f", liveVal),
                fraction = liveVal,
                color = if (route != null) accent else PrismColors.LabMint,
                height = 6.dp
            )

            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(PrismColors.Surface2)
                    .border(
                        1.dp,
                        if (route != null) accent.copy(alpha = 0.38f) else PrismColors.BorderSubtle,
                        RoundedCornerShape(12.dp)
                    )
                    .clickable {
                        pickerDefaultStrength = ModulationStrength.MEDIUM
                        pickerInstrument = inst
                    }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (route != null) "Target: ${route.target.label}" else "Assign Aurora organ target…",
                    style = MaterialTheme.typography.titleSmall,
                    color = if (route != null) PrismColors.TextPrimary else PrismColors.TextSecondary
                )
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = "Choose target",
                    tint = if (route != null) accent else PrismColors.TextSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }

            Spacer(Modifier.height(8.dp))
            PrismSegmentedControl(
                options = remember { ModulationStrength.entries.map { it.label } },
                selectedIndex = route?.strength?.code ?: 0,
                accent = accent,
                onSelect = { code ->
                    val str = ModulationStrength.fromCode(code) ?: ModulationStrength.OFF
                    if (str == ModulationStrength.OFF) {
                        if (route != null) {
                            onUpdate(config.copy(patchEncoded = patch.withRoute(inst, AuroraTargetId.NONE, ModulationStrength.OFF).encode()))
                        }
                    } else if (route != null) {
                        onUpdate(config.copy(patchEncoded = patch.withRoute(inst, route.target, str).encode()))
                    } else {
                        pickerDefaultStrength = str
                        pickerInstrument = inst
                    }
                }
            )
        }
        Spacer(Modifier.height(10.dp))
    }

    val activeInst = pickerInstrument
    if (activeInst != null) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val currentRoute = patch.routeFor(activeInst)
        val targets = remember(activeInst) { listOf(AuroraTargetId.NONE) + AuroraTargetId.availableFor(activeInst) }

        ModalBottomSheet(
            onDismissRequest = { pickerInstrument = null },
            sheetState = sheetState,
            containerColor = PrismColors.Surface1,
            contentColor = PrismColors.TextPrimary
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp)
            ) {
                Text("${activeInst.label} → Aurora Organ", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (activeInst.isHit) "Transient hit source — burst & continuous organ targets available"
                    else "Continuous curve — smooth organ targets available",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(14.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(400.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    targets.forEach { target ->
                        val owner = if (target == AuroraTargetId.NONE) null else patch.ownerOf(target)
                        val taken = owner != null && owner != activeInst
                        val selected = (target == AuroraTargetId.NONE && currentRoute == null) || currentRoute?.target == target

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    when {
                                        selected -> accent.copy(alpha = 0.16f)
                                        taken -> PrismColors.Surface2.copy(alpha = 0.45f)
                                        else -> PrismColors.Surface2
                                    }
                                )
                                .border(
                                    1.dp,
                                    if (selected) accent.copy(alpha = 0.55f) else PrismColors.BorderSubtle,
                                    RoundedCornerShape(14.dp)
                                )
                                .clickable(enabled = !taken) {
                                    val nextPatch = if (target == AuroraTargetId.NONE) {
                                        patch.withRoute(activeInst, AuroraTargetId.NONE, ModulationStrength.OFF)
                                    } else {
                                        patch.withRoute(activeInst, target, currentRoute?.strength ?: pickerDefaultStrength)
                                    }
                                    onUpdate(config.copy(patchEncoded = nextPatch.encode()))
                                    pickerInstrument = null
                                }
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                                Text(
                                    text = target.label,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = when {
                                        taken -> PrismColors.TextTertiary
                                        selected -> accent
                                        else -> PrismColors.TextPrimary
                                    }
                                )
                                if (target != AuroraTargetId.NONE) {
                                    Text(
                                        text = target.description,
                                        fontSize = 11.sp,
                                        color = PrismColors.TextSecondary
                                    )
                                }
                            }
                            when {
                                selected -> Icon(Icons.Rounded.Check, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                                taken -> Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Rounded.Lock, contentDescription = null, tint = PrismColors.TextTertiary, modifier = Modifier.size(13.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(owner.label, fontSize = 11.sp, color = PrismColors.TextTertiary)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AuroraEngineAndSyncSection(
    config: AuroraConfig,
    base: AuroraConfig,
    accent: Color,
    onUpdate: (AuroraConfig) -> Unit
) {
    val context = LocalContext.current
    val displayHz = remember {
        try {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
            dm?.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate ?: 60f
        } catch (_: Exception) {
            60f
        }
    }
    val fpsChoices = listOf(30, 60, 90)

    PrismSectionHeader("OpenGL ES 3.0 Pipeline")
    PrismCard {
        Text("Target Frame Rate", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(6.dp))
        PrismSegmentedControl(
            options = listOf("30 fps", "60 fps", "90 fps"),
            selectedIndex = fpsChoices.indexOf(AuroraConfigStore.normalizeFps(config.fps)).coerceAtLeast(1),
            accent = accent,
            onSelect = { idx -> onUpdate(config.copy(fps = fpsChoices[idx])) }
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = if (displayHz >= 85f) "Display supports ${displayHz.toInt()} Hz. Idle automatically rests at 30 fps."
            else "Display runs at ${displayHz.toInt()} Hz (90 fps activates on >=85 Hz screens during music).",
            style = MaterialTheme.typography.bodySmall
        )

        Spacer(Modifier.height(14.dp))
        Text("Offscreen Render Scale", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(6.dp))
        PrismSegmentedControl(
            options = listOf("Eco 35%", "Balanced 50%", "Sharp 75%"),
            selectedIndex = config.quality.coerceIn(0, 2),
            accent = accent,
            onSelect = { idx -> onUpdate(config.copy(quality = idx)) }
        )

        Spacer(Modifier.height(8.dp))
        PrismToggleRow(
            title = "Automatic Quality Governor",
            subtitle = "Temporarily steps resolution down under heavy load or thermal throttling.",
            checked = config.autoQuality,
            accent = accent,
            onCheckedChange = { onUpdate(config.copy(autoQuality = it)) }
        )
        PrismToggleRow(
            title = "16-Bit Half-Float Trails (RGBA16F)",
            subtitle = "Eliminates 8-bit trail banding on OLED displays while keeping deep pure blacks.",
            checked = config.halfFloatFbo,
            accent = accent,
            onCheckedChange = { onUpdate(config.copy(halfFloatFbo = it)) }
        )
    }

    PrismSectionHeader("Bluetooth & Speaker Sync")
    PrismCard {
        PrismNeonSlider(
            title = "Visual Sync Delay",
            hint = "Holds Aurora back so beat pulses land with wireless earbuds (120–240 ms).",
            value = config.syncDelayMs,
            min = 0,
            max = 400,
            defaultValue = base.syncDelayMs,
            accent = accent,
            format = { if (it == 0) "0 ms (off)" else "$it ms" },
            onValueChange = { onUpdate(config.copy(syncDelayMs = it)) }
        )
        Spacer(Modifier.height(8.dp))
        PrismChipRow(
            labels = listOf("Speaker 0ms", "Wired 45ms", "Earbuds 160ms", "BT Speaker 240ms"),
            selectedIndex = when (config.syncDelayMs) {
                0 -> 0; 45 -> 1; 160 -> 2; 240 -> 3; else -> -1
            },
            accent = accent,
            onSelect = { idx ->
                val ms = intArrayOf(0, 45, 160, 240)[idx]
                onUpdate(config.copy(syncDelayMs = ms))
            }
        )
    }
}

@Composable
internal fun SmallPillAction(
    label: String,
    active: Boolean,
    activeColor: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (active) activeColor.copy(alpha = 0.20f) else PrismColors.Surface3)
            .border(
                1.dp,
                if (active) activeColor.copy(alpha = 0.65f) else PrismColors.BorderSubtle,
                CircleShape
            )
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.5.sp,
            color = if (active) activeColor else PrismColors.TextSecondary
        )
    }
}

internal fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}
