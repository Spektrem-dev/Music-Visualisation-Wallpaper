package com.example.spectrum.ui.screens

import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.Uri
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.spectrum.TestTones
import com.example.spectrum.aurora.gl.AuroraLiveStageView
import com.example.spectrum.aurora.model.AuroraConfig
import com.example.spectrum.aurora.model.AuroraDirectorBus
import com.example.spectrum.aurora.model.AuroraInstrumentId
import com.example.spectrum.aurora.model.AuroraTelemetryHub
import com.example.spectrum.aurora.model.AuroraTraceRecorder
import com.example.spectrum.aurora.model.ScenarioSnapshotFormatter
import com.example.spectrum.aurora.model.SyntheticScenario
import com.example.spectrum.ui.components.PrismCard
import com.example.spectrum.ui.components.PrismChipRow
import com.example.spectrum.ui.components.PrismNeonButton
import com.example.spectrum.ui.components.PrismSecondaryButton
import com.example.spectrum.ui.components.PrismSectionHeader
import com.example.spectrum.ui.components.PrismStatusBadge
import com.example.spectrum.ui.components.PrismToggleRow
import com.example.spectrum.ui.theme.PrismColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Aurora Scenario Director & AI Communication Hub.
 *
 * Lets the user:
 *  1. Watch the real OpenGL ES 3.0 Aurora stage while playing real music OR firing built-in scenarios.
 *  2. Trigger individual instruments (Kick, Snare, Hi-Hat, Drop) on demand and inspect live organ attributions.
 *  3. Write a 1-line note about what happened / what should happen and copy a structured AI Scenario Snapshot
 *     in one tap (or record a 50 Hz CSV trace).
 */
@Composable
fun AuroraDirectorScreen(
    hasAudioPermission: Boolean,
    auroraConfig: AuroraConfig,
    onUpdateSyncMs: (Int) -> Unit,
    onRequestAudioPermission: () -> Unit,
    contentBottomPadding: PaddingValues = PaddingValues(bottom = 104.dp)
) {
    val context = LocalContext.current
    val accent = PrismColors.LabMint
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    var telemetry by remember { mutableStateOf(AuroraTelemetryHub.latest) }
    var activeSim by remember { mutableStateOf(AuroraDirectorBus.syntheticScenario) }
    var mirrorToWallpaper by remember { mutableStateOf(AuroraDirectorBus.applyToWallpaper) }
    var scenarioNote by rememberSaveable { mutableStateOf("") }
    var showSnapshotPreview by rememberSaveable { mutableStateOf(false) }

    var isRecording by remember { mutableStateOf(AuroraTraceRecorder.recording) }
    var recordedRows by remember { mutableStateOf(AuroraTraceRecorder.rows) }
    var recordedSec by remember { mutableStateOf(AuroraTraceRecorder.keptSeconds) }
    var savedTraceUri by remember { mutableStateOf<Uri?>(null) }

    var playingTone by remember { mutableStateOf<TestTones.Test?>(null) }
    var audioTrack by remember { mutableStateOf<AudioTrack?>(null) }

    fun stopTone() {
        try {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.release()
        } catch (_: Exception) {}
        audioTrack = null
        playingTone = null
    }

    DisposableEffect(Unit) {
        onDispose { stopTone() }
    }

    LaunchedEffect(Unit) {
        while (true) {
            telemetry = AuroraTelemetryHub.latest
            activeSim = AuroraDirectorBus.syntheticScenario
            mirrorToWallpaper = AuroraDirectorBus.applyToWallpaper
            isRecording = AuroraTraceRecorder.recording
            recordedRows = AuroraTraceRecorder.rows
            recordedSec = AuroraTraceRecorder.keptSeconds
            delay(45L)
        }
    }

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
                Text("Scenario Director", style = MaterialTheme.typography.headlineLarge)
                Text(
                    text = "Control scenarios, trigger instruments & snapshot for AI",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            PrismStatusBadge(
                text = telemetry.scenario.label,
                color = PrismColors.AuroraAmber
            )
        }

        if (!hasAudioPermission && activeSim == SyntheticScenario.LIVE_AUDIO) {
            Spacer(Modifier.height(12.dp))
            PrismCard(highlightColor = PrismColors.Warning) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.MicOff, contentDescription = null, tint = PrismColors.Warning, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "Grant audio access to analyse real music, or pick a simulated scenario below.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(10.dp))
                PrismNeonButton(
                    text = "Allow Audio Access",
                    accent = PrismColors.Warning,
                    onClick = onRequestAudioPermission,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        // Live OpenGL ES 3.0 Stage
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(196.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(Color.Black)
                .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(20.dp))
        ) {
            AuroraLiveStageView(
                config = auroraConfig,
                modifier = Modifier.fillMaxSize()
            )
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                PrismStatusBadge(
                    text = if (telemetry.bpm > 0f) "${telemetry.bpm.toInt()} BPM (${String.format(Locale.US, "%.2fx", telemetry.tempoScale)})" else "Listening BPM",
                    color = accent
                )
                PrismStatusBadge(
                    text = "Zoom ${String.format(Locale.US, "%.2fx", telemetry.warpField.beatZoomQ3)}",
                    color = PrismColors.AuroraAmber,
                    showDot = false
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(10.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(PrismColors.Obsidian.copy(alpha = 0.78f))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = if (telemetry.attributions.isNotEmpty()) telemetry.attributions.joinToString(" · ")
                    else "${telemetry.sourceLabel} · WakeEnv ${String.format(Locale.US, "%.2f", telemetry.wakeEnvelope)}",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.5.sp,
                    color = PrismColors.TextSecondary,
                    maxLines = 1
                )
            }
        }

        // 1. AI Scenario Snapshot Bridge
        PrismSectionHeader("1-Tap Scenario Snapshot (Explain to AI)")
        PrismCard(highlightColor = accent) {
            Text(
                "Play or simulate the exact scenario you want to change, add a quick note if helpful, and copy the snapshot into chat.",
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = scenarioNote,
                onValueChange = { scenarioNote = it },
                placeholder = {
                    Text(
                        "Optional note (e.g. \"Make Middle Ribbon wider during Build-Up\")",
                        fontSize = 12.5.sp,
                        color = PrismColors.TextTertiary
                    )
                },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = accent,
                    unfocusedBorderColor = PrismColors.BorderStrong,
                    focusedContainerColor = PrismColors.Surface2,
                    unfocusedContainerColor = PrismColors.Surface2,
                    focusedTextColor = PrismColors.TextPrimary,
                    unfocusedTextColor = PrismColors.TextPrimary,
                    cursorColor = accent
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                PrismNeonButton(
                    text = "Copy Scenario for AI",
                    icon = Icons.Rounded.ContentCopy,
                    accent = accent,
                    onClick = {
                        val snapshot = ScenarioSnapshotFormatter.formatForAi(
                            telemetry = telemetry,
                            config = auroraConfig,
                            userNote = scenarioNote
                        )
                        copyToClipboard(context, "Aurora Scenario Snapshot", snapshot)
                        Toast.makeText(context, "Copied! Paste into chat to explain this moment.", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.weight(1.3f)
                )
                PrismSecondaryButton(
                    text = if (showSnapshotPreview) "Hide Text" else "Inspect",
                    onClick = { showSnapshotPreview = !showSnapshotPreview },
                    modifier = Modifier.weight(0.7f)
                )
            }

            if (showSnapshotPreview) {
                Spacer(Modifier.height(10.dp))
                val previewText = ScenarioSnapshotFormatter.formatForAi(
                    telemetry = telemetry,
                    config = auroraConfig,
                    userNote = scenarioNote
                )
                SelectionContainer {
                    Text(
                        text = previewText,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.5.sp,
                        lineHeight = 15.sp,
                        color = PrismColors.TextPrimary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(PrismColors.Obsidian)
                            .border(1.dp, PrismColors.BorderSubtle, RoundedCornerShape(12.dp))
                            .padding(10.dp)
                    )
                }
            }
        }

        // 2. Scenario Simulator
        PrismSectionHeader("Scenario Simulator")
        PrismCard {
            val scenarios = SyntheticScenario.entries
            PrismChipRow(
                labels = scenarios.map { it.label },
                selectedIndex = scenarios.indexOf(activeSim).coerceAtLeast(0),
                accent = PrismColors.AuroraAmber,
                onSelect = { idx ->
                    AuroraDirectorBus.syntheticScenario = scenarios[idx]
                    activeSim = scenarios[idx]
                }
            )
            Spacer(Modifier.height(8.dp))
            Text(activeSim.summary, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(6.dp))
            PrismToggleRow(
                title = "Mirror Director to Home Wallpaper",
                subtitle = "Applies organ solos and simulated scenarios to your live home wallpaper too.",
                checked = mirrorToWallpaper,
                accent = PrismColors.AuroraAmber,
                onCheckedChange = {
                    AuroraDirectorBus.applyToWallpaper = it
                    mirrorToWallpaper = it
                }
            )
        }

        // 3. Interactive 3x3 Instrument Pads + Detector Veto Diagnostics
        PrismSectionHeader("Interactive Instrument Pads (Tap Hits to Fire)")
        PrismCard(contentPadding = PaddingValues(12.dp)) {
            val allInst = AuroraInstrumentId.entries
            for (row in 0 until 3) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    for (col in 0 until 3) {
                        val inst = allInst[row * 3 + col]
                        val v = telemetry.instrument(inst).coerceIn(0f, 1f)
                        val padColor = if (inst.isHit) PrismColors.AuroraAmber else accent
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .background(padColor.copy(alpha = 0.06f + 0.30f * v))
                                .border(
                                    1.dp,
                                    padColor.copy(alpha = 0.25f + 0.65f * v),
                                    RoundedCornerShape(14.dp)
                                )
                                .clickable(enabled = inst.isHit) {
                                    AuroraDirectorBus.fireManualTrigger(inst)
                                }
                                .padding(horizontal = 10.dp, vertical = 10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = inst.label,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = PrismColors.TextPrimary
                                )
                                Text(
                                    text = if (inst.isHit) "TAP" else "LVL",
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = padColor
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = String.format(Locale.US, "%.2f", v),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = padColor
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Kick[${telemetry.lastKickReason}] · Snare[${telemetry.lastSnareReason}] · HiHat[${telemetry.lastHatReason}]",
                fontFamily = FontFamily.Monospace,
                fontSize = 10.5.sp,
                color = PrismColors.TextSecondary
            )
        }

        // 4. 5-Minute 50 Hz CSV Trace Recorder
        PrismSectionHeader("50 Hz Musical Trace Recorder (CSV)")
        PrismCard {
            Text(
                text = if (isRecording) {
                    String.format(Locale.US, "Recording live music: %.1f s kept (%d rows @ 50 Hz)", recordedSec, recordedRows)
                } else if (recordedRows > 0) {
                    String.format(Locale.US, "Stopped: %.1f s captured (%d rows ready to export)", recordedSec, recordedRows)
                } else {
                    "Records up to 5 minutes of non-silent music with all 6 sub-bands, instruments, scenario tags, and Aurora organ values."
                },
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                PrismNeonButton(
                    text = if (isRecording) "Stop & Save CSV" else "Record Trace",
                    icon = if (isRecording) Icons.Rounded.Stop else Icons.Rounded.FiberManualRecord,
                    accent = if (isRecording) PrismColors.Danger else accent,
                    onClick = {
                        if (isRecording) {
                            AuroraTraceRecorder.stop()
                            isRecording = false
                            scope.launch {
                                val uri = withContext(Dispatchers.IO) {
                                    val csv = AuroraTraceRecorder.buildCsv(auroraConfig, scenarioNote)
                                    AuroraTraceRecorder.saveToDownloads(context, csv)
                                }
                                savedTraceUri = uri
                                Toast.makeText(
                                    context,
                                    if (uri != null) "Saved CSV to Downloads/Prysm" else "Could not save CSV",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        } else {
                            savedTraceUri = null
                            AuroraTraceRecorder.start()
                            isRecording = true
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
                if (savedTraceUri != null) {
                    PrismSecondaryButton(
                        text = "Share",
                        icon = Icons.Rounded.Share,
                        onClick = {
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = "text/csv"
                                putExtra(Intent.EXTRA_STREAM, savedTraceUri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(share, "Share Aurora CSV Trace"))
                        }
                    )
                }
            }
        }

        // 5. Speaker Test Tones & Quick Sync Nudge
        PrismSectionHeader("Speaker Test Tones & Sync Nudge")
        PrismCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Sync Delay: ${auroraConfig.syncDelayMs} ms", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(-50, -10, +10, +50).forEach { delta ->
                        SmallPillAction(
                            label = if (delta > 0) "+$delta" else "$delta",
                            active = false,
                            activeColor = accent,
                            onClick = { onUpdateSyncMs((auroraConfig.syncDelayMs + delta).coerceIn(0, 400)) }
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            PrismChipRow(
                labels = remember { TestTones.Test.entries.map { it.label } },
                selectedIndex = playingTone?.ordinal ?: -1,
                accent = accent,
                onSelect = { idx ->
                    val chosen = TestTones.Test.entries[idx]
                    if (playingTone == chosen) {
                        stopTone()
                    } else {
                        stopTone()
                        AuroraDirectorBus.syntheticScenario = SyntheticScenario.LIVE_AUDIO
                        activeSim = SyntheticScenario.LIVE_AUDIO
                        audioTrack = startLoopingTestTone(chosen)
                        playingTone = if (audioTrack != null) chosen else null
                    }
                }
            )
            if (playingTone != null) {
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = playingTone!!.expect,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    SmallPillAction(
                        label = "STOP",
                        active = true,
                        activeColor = PrismColors.Danger,
                        onClick = { stopTone() }
                    )
                }
            }
        }
    }
}

private fun startLoopingTestTone(test: TestTones.Test): AudioTrack? = try {
    val pcm = TestTones.render(test)
    val track = AudioTrack.Builder()
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
        )
        .setAudioFormat(
            AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(TestTones.RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()
        )
        .setTransferMode(AudioTrack.MODE_STATIC)
        .setBufferSizeInBytes(pcm.size * 2)
        .build()
    track.write(pcm, 0, pcm.size)
    track.setLoopPoints(0, pcm.size, -1)
    track.play()
    track
} catch (_: Exception) {
    null
}
