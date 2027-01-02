package com.example.spectrum.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Display
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.spectrum.aurora.model.AuroraConfig
import com.example.spectrum.aurora.model.AuroraConfigStore
import com.example.spectrum.aurora.model.AuroraDirectorBus
import com.example.spectrum.aurora.model.AuroraInstrumentId
import com.example.spectrum.aurora.model.AuroraOrganId
import com.example.spectrum.aurora.model.AuroraPatch
import com.example.spectrum.aurora.model.AuroraTargetId
import com.example.spectrum.aurora.model.AuroraTelemetryHub
import com.example.spectrum.aurora.model.ModulationStrength
import com.example.spectrum.ui.components.CardGroupPosition
import com.example.spectrum.ui.components.PrismCard
import com.example.spectrum.ui.components.PrismChipRow
import com.example.spectrum.ui.components.PrismGroupedItem
import com.example.spectrum.ui.components.PrismMeterBar
import com.example.spectrum.ui.components.PrismNeonButton
import com.example.spectrum.ui.components.PrismNeonSlider
import com.example.spectrum.ui.components.PrismSecondaryButton
import com.example.spectrum.ui.components.PrismSectionHeader
import com.example.spectrum.ui.components.PrismSegmentedControl
import com.example.spectrum.ui.components.PrismStatusBadge
import com.example.spectrum.ui.components.PrismToggleRow
import com.example.spectrum.ui.theme.PrismColors
import java.util.Locale

private val AuroraBaseConfig = AuroraConfigStore.PRESETS.first().config
private val AuroraPresetLabels = AuroraConfigStore.PRESETS.map { it.name } + "Custom"
private val AuroraSectionTabs = listOf("Organs & Look", "Instruments", "Engine & Sync")
private val StarterPatchLabels = AuroraPatch.STARTERS.map { it.label }
private val StrengthLabels = ModulationStrength.entries.map { it.label }
private val FpsChoices = listOf(30, 60, 90)
private val FpsLabels = listOf("30 fps", "60 fps", "90 fps")
private val QualityLabels = listOf("Eco 35%", "Balanced 50%", "Sharp 60%")
private val SyncPresetLabels = listOf("Speaker 0ms", "Wired 45ms", "Earbuds 160ms", "BT Speaker 240ms")
private val RowShape = RoundedCornerShape(12.dp)
private val SheetRowShape = RoundedCornerShape(14.dp)

/**
 * Lazy-emitted Aurora Studio items for [CustomizeScreen].
 * Only visible cards compose on screen — zero upfront 200-node frame drop, zero GL surface startup lag.
 */
fun LazyListScope.auroraStudioItems(
    context: Context,
    config: AuroraConfig,
    slidersLocked: Boolean,
    sectionIdx: Int,
    onSelectSection: (Int) -> Unit,
    enabledMask: Int,
    soloOrgan: AuroraOrganId?,
    onToggleOrgan: (AuroraOrganId) -> Unit,
    onSoloOrgan: (AuroraOrganId) -> Unit,
    onResetOrgans: () -> Unit,
    onPickInstrumentTarget: (AuroraInstrumentId, ModulationStrength) -> Unit,
    isCurrentActive: Boolean,
    isWallpaperApplied: Boolean,
    onUpdate: (AuroraConfig, Boolean) -> Unit,
    onReset: () -> Unit,
    onOpenDirector: () -> Unit,
    onApplyOrSwitch: () -> Unit
) {
    val accent = PrismColors.AuroraAmber

    item(key = "aur_presets_and_tabs", contentType = "presets") {
        val presetIdx = AuroraConfigStore.PRESETS.indexOfFirst { it.config.lookSignature() == config.lookSignature() }
        val activeChip = if (presetIdx >= 0) presetIdx else AuroraConfigStore.PRESETS.size

        PrismCard(contentPadding = PaddingValues(14.dp)) {
            PrismChipRow(
                labels = AuroraPresetLabels,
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

        PrismSegmentedControl(
            options = AuroraSectionTabs,
            selectedIndex = sectionIdx,
            accent = accent,
            onSelect = onSelectSection
        )

        Spacer(Modifier.height(10.dp))
    }

    when (sectionIdx) {
        0 -> {
            item(key = "aur_organs_hdr", contentType = "header") {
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
            }
            val organs = AuroraOrganId.entries
            items(
                count = organs.size,
                key = { i -> "aur_organ_${organs[i].name}" },
                contentType = { "organ_row" }
            ) { idx ->
                val organ = organs[idx]
                val enabled = (enabledMask and organ.bit) != 0
                val isSolo = soloOrgan == organ
                val pos = when {
                    organs.size == 1 -> CardGroupPosition.SINGLE
                    idx == 0 -> CardGroupPosition.TOP
                    idx == organs.lastIndex -> CardGroupPosition.BOTTOM
                    else -> CardGroupPosition.MIDDLE
                }
                PrismGroupedItem(pos) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(if (isSolo) PrismColors.Warning.copy(alpha = 0.12f) else PrismColors.Surface2, RowShape)
                            .border(
                                1.dp,
                                when {
                                    isSolo -> PrismColors.Warning.copy(alpha = 0.6f)
                                    enabled -> PrismColors.BorderSubtle
                                    else -> PrismColors.BorderSubtle.copy(alpha = 0.4f)
                                },
                                RowShape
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

            item(key = "aur_ribbons_hdr", contentType = "header") {
                PrismSectionHeader("Three Aurora Ribbons (Portrait-Fitted)")
            }
            item(key = "aur_s_rib_speed", contentType = "slider") {
                PrismGroupedItem(CardGroupPosition.TOP) {
                    PrismNeonSlider("Ribbon Speed", "How fast Outer, Middle, and Core ribbons flow (auto-scales with song BPM).", config.ribbonSpeedPct, 10, 250, { onUpdate(config.copy(ribbonSpeedPct = it), true) }, defaultValue = AuroraBaseConfig.ribbonSpeedPct, accent = accent, locked = slidersLocked)
                }
            }
            item(key = "aur_s_rib_span", contentType = "slider") {
                PrismGroupedItem(CardGroupPosition.MIDDLE) {
                    PrismNeonSlider("Portrait Span", "100% fits all three ribbons cleanly inside your phone screen with zero side-clipping.", config.ribbonSpanPct, 60, 130, { onUpdate(config.copy(ribbonSpanPct = it), true) }, defaultValue = AuroraBaseConfig.ribbonSpanPct, accent = accent, locked = slidersLocked)
                }
            }
            item(key = "aur_s_crisp", contentType = "slider") {
                PrismGroupedItem(CardGroupPosition.MIDDLE) {
                    PrismNeonSlider(
                        title = "Crispness Ceiling (Anti-Smear)",
                        hint = "Soft-caps ribbon velocity in loud drops so lines stay thin instead of smearing into a blob.",
                        value = config.crispnessLimitPct,
                        min = 105,
                        max = 300,
                        defaultValue = AuroraBaseConfig.crispnessLimitPct,
                        accent = accent,
                        locked = slidersLocked,
                        format = { if (it >= 300) "off" else "$it%" },
                        onValueChange = { onUpdate(config.copy(crispnessLimitPct = it), true) }
                    )
                }
            }
            item(key = "aur_s_bass", contentType = "slider") {
                PrismGroupedItem(CardGroupPosition.MIDDLE) {
                    PrismNeonSlider("Bass Drive", "Low-end pull on ribbon speed and waveform ripple.", config.bassPct, 0, 250, { onUpdate(config.copy(bassPct = it), true) }, defaultValue = AuroraBaseConfig.bassPct, accent = accent, locked = slidersLocked)
                }
            }
            item(key = "aur_s_mid", contentType = "slider") {
                PrismGroupedItem(CardGroupPosition.MIDDLE) {
                    PrismNeonSlider("Mids & Vocals", "Midrange weight feeding beat energy.", config.midPct, 0, 250, { onUpdate(config.copy(midPct = it), true) }, defaultValue = AuroraBaseConfig.midPct, accent = accent, locked = slidersLocked)
                }
            }
            item(key = "aur_s_treb", contentType = "slider") {
                PrismGroupedItem(CardGroupPosition.BOTTOM) {
                    PrismNeonSlider("Highs & Air", "Treble energy feeding beat accents.", config.trebPct, 0, 250, { onUpdate(config.copy(trebPct = it), true) }, defaultValue = AuroraBaseConfig.trebPct, accent = accent, locked = slidersLocked)
                }
            }

            item(key = "aur_warp_hdr", contentType = "header") {
                PrismSectionHeader("Warp Field, Bloom Halo & Kaleidoscope")
            }
            item(key = "aur_s_beat", contentType = "slider") {
                PrismGroupedItem(CardGroupPosition.TOP) {
                    PrismNeonSlider("Beat Zoom (WarpField)", "Radial outward zoom burst on beats (protected by anti-flash wake ramp).", config.beatPulsePct, 0, 250, { onUpdate(config.copy(beatPulsePct = it), true) }, defaultValue = AuroraBaseConfig.beatPulsePct, accent = accent, locked = slidersLocked)
                }
            }
            item(key = "aur_s_motion", contentType = "slider") {
                PrismGroupedItem(CardGroupPosition.MIDDLE) {
                    PrismNeonSlider("Color & Swirl Rate", "Overall rate of palette cycling and organic feedback curl.", config.motionPct, 10, 250, { onUpdate(config.copy(motionPct = it), true) }, defaultValue = AuroraBaseConfig.motionPct, accent = accent, locked = slidersLocked)
                }
            }
            item(key = "aur_s_trails", contentType = "slider") {
                PrismGroupedItem(CardGroupPosition.MIDDLE) {
                    PrismNeonSlider("Trail Persistence", "Length of reaction-diffusion afterimages (50% = original Royal 197).", config.trailsPct, 0, 90, { onUpdate(config.copy(trailsPct = it), true) }, defaultValue = AuroraBaseConfig.trailsPct, accent = accent, locked = slidersLocked)
                }
            }
            item(key = "aur_s_glow", contentType = "slider") {
                PrismGroupedItem(CardGroupPosition.MIDDLE) {
                    PrismNeonSlider("Halo Glow (BloomHalo)", "3-stage soft Gaussian aurora bloom behind sharp ribbons.", config.glowPct, 0, 250, { onUpdate(config.copy(glowPct = it), true) }, defaultValue = AuroraBaseConfig.glowPct, accent = accent, locked = slidersLocked)
                }
            }
            item(key = "aur_s_mirror", contentType = "slider") {
                PrismGroupedItem(CardGroupPosition.MIDDLE) {
                    PrismNeonSlider("Mirror Symmetry (Kaleidoscope)", "100% = full 180° point-symmetry reflection; 0% = single unmirrored field.", config.mirrorPct, 0, 100, { onUpdate(config.copy(mirrorPct = it), true) }, defaultValue = AuroraBaseConfig.mirrorPct, accent = accent, locked = slidersLocked)
                }
            }
            item(key = "aur_s_veil", contentType = "slider") {
                PrismGroupedItem(CardGroupPosition.MIDDLE) {
                    PrismNeonSlider("Veil Contrast (RotatingVeil)", "Strength of the rotating dark gradient shadow that carves depth.", config.veilPct, 0, 200, { onUpdate(config.copy(veilPct = it), true) }, defaultValue = AuroraBaseConfig.veilPct, accent = accent, locked = slidersLocked)
                }
            }
            item(key = "aur_s_bright", contentType = "slider") {
                PrismGroupedItem(CardGroupPosition.BOTTOM) {
                    PrismNeonSlider("Luminance", "Overall aurora output brightness.", config.brightPct, 25, 200, { onUpdate(config.copy(brightPct = it), true) }, defaultValue = AuroraBaseConfig.brightPct, accent = accent, locked = slidersLocked)
                }
            }

            item(key = "aur_idle_hdr", contentType = "header") {
                PrismSectionHeader("Silence & Idle Drift")
            }
            item(key = "aur_s_idle_speed", contentType = "slider") {
                PrismGroupedItem(CardGroupPosition.TOP) {
                    PrismNeonSlider("Idle Drift Speed", "Calm drift speed when no music is playing.", config.idleSpeedPct, 0, 100, { onUpdate(config.copy(idleSpeedPct = it), true) }, defaultValue = AuroraBaseConfig.idleSpeedPct, accent = accent, locked = slidersLocked)
                }
            }
            item(key = "aur_s_idle_bright", contentType = "slider") {
                PrismGroupedItem(CardGroupPosition.BOTTOM) {
                    PrismNeonSlider("Idle Brightness", "Dimmed OLED luminance during silence.", config.idleBrightPct, 5, 100, { onUpdate(config.copy(idleBrightPct = it), true) }, defaultValue = AuroraBaseConfig.idleBrightPct, accent = accent, locked = slidersLocked)
                }
            }
        }

        1 -> {
            val patch = AuroraPatch.parse(config.patchEncoded)
            val encoded = patch.encode()
            val telemetry = AuroraTelemetryHub.latest

            item(key = "aur_patch_header", contentType = "card") {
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
                        "Instruments drive Aurora's real organs directly with dominance-vetoed drum detection.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(12.dp))
                    val starterIdx = AuroraPatch.STARTERS.indexOfFirst {
                        AuroraPatch.parse(it.encoded).encode() == encoded
                    }
                    PrismChipRow(
                        labels = StarterPatchLabels,
                        selectedIndex = starterIdx,
                        accent = accent,
                        onSelect = { idx ->
                            onUpdate(config.copy(patchEncoded = AuroraPatch.STARTERS[idx].encoded), false)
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
                            onClick = { onUpdate(config.copy(patchEncoded = ""), false) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            item(key = "aur_drum_hdr", contentType = "header") {
                PrismSectionHeader("Anti-False-Trigger Drum Trim")
            }
            item(key = "aur_s_kick", contentType = "slider") {
                PrismGroupedItem(CardGroupPosition.TOP) {
                    PrismNeonSlider("Kick Sensitivity (40–130 Hz)", "Status: ${telemetry.lastKickReason}", config.kickSensitivityPct, 50, 150, { onUpdate(config.copy(kickSensitivityPct = it), false) }, defaultValue = 100, accent = accent, locked = slidersLocked)
                }
            }
            item(key = "aur_s_snare", contentType = "slider") {
                PrismGroupedItem(CardGroupPosition.MIDDLE) {
                    PrismNeonSlider("Snare Sensitivity (Broadband Crack)", "Status: ${telemetry.lastSnareReason}", config.snareSensitivityPct, 50, 150, { onUpdate(config.copy(snareSensitivityPct = it), false) }, defaultValue = 100, accent = accent, locked = slidersLocked)
                }
            }
            item(key = "aur_s_hat", contentType = "slider") {
                PrismGroupedItem(CardGroupPosition.BOTTOM) {
                    PrismNeonSlider("Hi-Hat Sensitivity (8–16 kHz Air)", "Status: ${telemetry.lastHatReason}", config.hatSensitivityPct, 50, 150, { onUpdate(config.copy(hatSensitivityPct = it), false) }, defaultValue = 100, accent = accent, locked = slidersLocked)
                }
            }
            item(key = "aur_inst_hdr", contentType = "header") {
                PrismSectionHeader("Instruments → Native Organs")
            }

            items(
                items = AuroraInstrumentId.entries,
                key = { inst -> "aur_inst_${inst.name}" },
                contentType = { "instrument_card" }
            ) { inst ->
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
                            .clip(RowShape)
                            .background(PrismColors.Surface2, RowShape)
                            .border(
                                1.dp,
                                if (route != null) accent.copy(alpha = 0.38f) else PrismColors.BorderSubtle,
                                RowShape
                            )
                            .clickable { onPickInstrumentTarget(inst, ModulationStrength.MEDIUM) }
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
                        options = StrengthLabels,
                        selectedIndex = route?.strength?.code ?: 0,
                        accent = accent,
                        onSelect = { code ->
                            val str = ModulationStrength.fromCode(code) ?: ModulationStrength.OFF
                            if (str == ModulationStrength.OFF) {
                                if (route != null) {
                                    onUpdate(config.copy(patchEncoded = patch.withRoute(inst, AuroraTargetId.NONE, ModulationStrength.OFF).encode()), false)
                                }
                            } else if (route != null) {
                                onUpdate(config.copy(patchEncoded = patch.withRoute(inst, route.target, str).encode()), false)
                            } else {
                                onPickInstrumentTarget(inst, str)
                            }
                        }
                    )
                }
                Spacer(Modifier.height(10.dp))
            }
        }

        2 -> {
            item(key = "aur_engine", contentType = "card") {
                val displayHz = remember(context) {
                    try {
                        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
                        dm?.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate ?: 60f
                    } catch (_: Exception) {
                        60f
                    }
                }
                PrismSectionHeader("OpenGL ES 3.0 Pipeline")
                PrismCard {
                    Text("Target Frame Rate", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(6.dp))
                    PrismSegmentedControl(
                        options = FpsLabels,
                        selectedIndex = FpsChoices.indexOf(AuroraConfigStore.normalizeFps(config.fps)).coerceAtLeast(1),
                        accent = accent,
                        onSelect = { idx -> onUpdate(config.copy(fps = FpsChoices[idx]), false) }
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = if (displayHz >= 85f) "Display supports ${displayHz.toInt()} Hz. Idle automatically rests at 24 fps."
                        else "Display runs at ${displayHz.toInt()} Hz (90 fps activates on >=85 Hz screens during music).",
                        style = MaterialTheme.typography.bodySmall
                    )

                    Spacer(Modifier.height(14.dp))
                    Text("Offscreen Render Scale", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(6.dp))
                    PrismSegmentedControl(
                        options = QualityLabels,
                        selectedIndex = config.quality.coerceIn(0, 2),
                        accent = accent,
                        onSelect = { idx -> onUpdate(config.copy(quality = idx), false) }
                    )

                    Spacer(Modifier.height(8.dp))
                    PrismToggleRow(
                        title = "Automatic Quality Governor",
                        subtitle = "Temporarily steps resolution down under heavy load or thermal throttling.",
                        checked = config.autoQuality,
                        accent = accent,
                        onCheckedChange = { onUpdate(config.copy(autoQuality = it), false) }
                    )
                    PrismToggleRow(
                        title = "16-Bit Half-Float Trails (RGBA16F)",
                        subtitle = "Optional HDR trail precision (uses ~2× GPU memory bandwidth vs default 8-bit).",
                        checked = config.halfFloatFbo,
                        accent = accent,
                        onCheckedChange = { onUpdate(config.copy(halfFloatFbo = it), false) }
                    )
                }
            }

            item(key = "aur_sync", contentType = "sliders") {
                PrismSectionHeader("Bluetooth & Speaker Sync")
                PrismCard {
                    PrismNeonSlider(
                        title = "Visual Sync Delay",
                        hint = "Holds Aurora back so beat pulses land with wireless earbuds (120–240 ms).",
                        value = config.syncDelayMs,
                        min = 0,
                        max = 400,
                        defaultValue = AuroraBaseConfig.syncDelayMs,
                        accent = accent,
                        locked = slidersLocked,
                        format = { if (it == 0) "0 ms (off)" else "$it ms" },
                        onValueChange = { onUpdate(config.copy(syncDelayMs = it), false) }
                    )
                    Spacer(Modifier.height(8.dp))
                    PrismChipRow(
                        labels = SyncPresetLabels,
                        selectedIndex = when (config.syncDelayMs) {
                            0 -> 0; 45 -> 1; 160 -> 2; 240 -> 3; else -> -1
                        },
                        accent = accent,
                        onSelect = { idx ->
                            val ms = intArrayOf(0, 45, 160, 240)[idx]
                            onUpdate(config.copy(syncDelayMs = ms), false)
                        }
                    )
                }
            }
        }
    }

    item(key = "aur_footer", contentType = "actions") {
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
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuroraTargetPickerSheet(
    activeInst: AuroraInstrumentId,
    config: AuroraConfig,
    defaultStrength: ModulationStrength,
    accent: Color,
    onDismiss: () -> Unit,
    onSelectTarget: (String) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val patch = remember(config.patchEncoded) { AuroraPatch.parse(config.patchEncoded) }
    val currentRoute = patch.routeFor(activeInst)
    val targets = remember(activeInst) { listOf(AuroraTargetId.NONE) + AuroraTargetId.availableFor(activeInst) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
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
                            .clip(SheetRowShape)
                            .background(
                                when {
                                    selected -> accent.copy(alpha = 0.16f)
                                    taken -> PrismColors.Surface2.copy(alpha = 0.45f)
                                    else -> PrismColors.Surface2
                                },
                                SheetRowShape
                            )
                            .border(
                                1.dp,
                                if (selected) accent.copy(alpha = 0.55f) else PrismColors.BorderSubtle,
                                SheetRowShape
                            )
                            .clickable(enabled = !taken) {
                                val nextPatch = if (target == AuroraTargetId.NONE) {
                                    patch.withRoute(activeInst, AuroraTargetId.NONE, ModulationStrength.OFF)
                                } else {
                                    patch.withRoute(activeInst, target, currentRoute?.strength ?: defaultStrength)
                                }
                                onSelectTarget(nextPatch.encode())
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

@Composable
internal fun SmallPillAction(
    label: String,
    active: Boolean,
    activeColor: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .background(if (active) activeColor.copy(alpha = 0.20f) else PrismColors.Surface3, CircleShape)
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
