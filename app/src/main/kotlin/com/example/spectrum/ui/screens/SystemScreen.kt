package com.example.spectrum.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.spectrum.FftCapture
import com.example.spectrum.PlaybackCaptureActivity
import com.example.spectrum.PlaybackCaptureHub
import com.example.spectrum.PlaybackCaptureService
import com.example.spectrum.Spectrum
import com.example.spectrum.aurora.gl.AuroraDiagnostics
import com.example.spectrum.aurora.model.AuroraConfig
import com.example.spectrum.aurora.model.AuroraPatch
import com.example.spectrum.ui.components.PrismCard
import com.example.spectrum.ui.components.PrismNeonButton
import com.example.spectrum.ui.components.PrismSecondaryButton
import com.example.spectrum.ui.components.PrismSectionHeader
import com.example.spectrum.ui.components.PrismStatusBadge
import com.example.spectrum.ui.theme.PrismColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun SystemScreen(
    hasAudioPermission: Boolean,
    is16BitActive: Boolean,
    auroraConfig: AuroraConfig,
    onRequestAudioPermission: () -> Unit,
    onRefreshState: () -> Unit,
    contentBottomPadding: PaddingValues = PaddingValues(bottom = 104.dp)
) {
    val context = LocalContext.current
    val accent = PrismColors.SystemViolet
    val scope = rememberCoroutineScope()

    var audioProbeResult by remember {
        mutableStateOf("Tap Test Audio Capture while music plays to verify Visualizer(0) output mix access.")
    }
    var probing by remember { mutableStateOf(false) }
    var logText by remember { mutableStateOf(AuroraDiagnostics.readLog().takeLast(4000)) }
    var disabledStages by remember { mutableStateOf(AuroraDiagnostics.disabledSummary()) }
    var lastCrashStage by remember { mutableStateOf(AuroraDiagnostics.lastCrashStage()) }

    fun refreshDiagnostics() {
        logText = AuroraDiagnostics.readLog().takeLast(4000)
        disabledStages = AuroraDiagnostics.disabledSummary()
        lastCrashStage = AuroraDiagnostics.lastCrashStage()
        onRefreshState()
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
                Text("System & Health", style = MaterialTheme.typography.headlineLarge)
                Text(
                    text = "Audio capture verification, crash safety & engine logs",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            PrismStatusBadge(
                text = if (hasAudioPermission) "Audio Ready" else "No Audio",
                color = if (hasAudioPermission) PrismColors.LabMint else PrismColors.Warning
            )
        }

        PrismSectionHeader("Audio Capture Health")
        PrismCard {
            Text(
                text = if (hasAudioPermission) "RECORD_AUDIO permission: Granted"
                else "RECORD_AUDIO permission: Missing (wallpapers run in quiet idle mode)",
                style = MaterialTheme.typography.titleSmall,
                color = if (hasAudioPermission) PrismColors.LabMint else PrismColors.Warning
            )
            Spacer(Modifier.height(6.dp))
            Text(text = audioProbeResult, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(12.dp))

            if (!hasAudioPermission) {
                PrismNeonButton(
                    text = "Grant Audio Permission",
                    accent = PrismColors.Warning,
                    onClick = onRequestAudioPermission,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                PrismNeonButton(
                    text = if (probing) "Testing…" else "Test Audio Capture",
                    icon = Icons.Rounded.GraphicEq,
                    accent = accent,
                    enabled = !probing && hasAudioPermission,
                    onClick = {
                        probing = true
                        audioProbeResult = "Sampling global audio mix…"
                        scope.launch {
                            val cap = FftCapture(context, Spectrum.CAPTURE_SIZE)
                            cap.start()
                            delay(650L)
                            var received = false
                            repeat(10) { if (cap.poll() != null) received = true }
                            val status = cap.status
                            val rate = cap.samplingRateHz
                            cap.release()
                            audioProbeResult = if (received) {
                                "Audio signal received ($rate Hz · $status)."
                            } else {
                                "No signal detected ($status). Start music playback and test again."
                            }
                            probing = false
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
                PrismSecondaryButton(
                    text = "App Info",
                    icon = Icons.Rounded.Settings,
                    onClick = {
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                        )
                    }
                )
            }
        }

        PrismSectionHeader("16-Bit High-Resolution Capture")
        PrismCard(highlightColor = if (is16BitActive) PrismColors.LabMint else null) {
            Text(
                text = "Status: ${PlaybackCaptureHub.status}",
                style = MaterialTheme.typography.titleSmall,
                color = if (is16BitActive) PrismColors.LabMint else PrismColors.TextPrimary
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Optional Android 10+ AudioPlaybackCapture bypasses 8-bit Visualizer quantization for ultra-clean sub-bass and treble dynamics.",
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(Modifier.height(12.dp))
            PrismSecondaryButton(
                text = if (is16BitActive) "Stop 16-Bit Capture" else "Enable 16-Bit Capture",
                icon = Icons.Rounded.HighQuality,
                tint = if (is16BitActive) PrismColors.LabMint else PrismColors.TextPrimary,
                borderColor = if (is16BitActive) PrismColors.LabMint.copy(alpha = 0.5f) else PrismColors.BorderStrong,
                onClick = {
                    if (PlaybackCaptureHub.active) {
                        PlaybackCaptureService.stop(context)
                        refreshDiagnostics()
                    } else {
                        context.startActivity(Intent(context, PlaybackCaptureActivity::class.java))
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )
        }

        PrismSectionHeader("Aurora Engine Safety & Fallbacks")
        PrismCard {
            val activeRoutes = AuroraPatch.parse(auroraConfig.patchEncoded).routes.size
            Text("Active native organ routes: $activeRoutes", style = MaterialTheme.typography.bodyMedium)
            Text("Auto-disabled GPU stages: $disabledStages", style = MaterialTheme.typography.bodyMedium)
            if (lastCrashStage.isNotBlank()) {
                Text(
                    text = "Last recorded crash breadcrumb: \"$lastCrashStage\"",
                    style = MaterialTheme.typography.bodySmall,
                    color = PrismColors.Warning
                )
            }
            Spacer(Modifier.height(10.dp))
            PrismSecondaryButton(
                text = "Re-enable All GPU Stages",
                icon = Icons.Rounded.Refresh,
                onClick = {
                    AuroraDiagnostics.reenableAllStages()
                    refreshDiagnostics()
                    Toast.makeText(context, "All Aurora GPU stages enabled", Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.fillMaxWidth()
            )
        }

        PrismSectionHeader("Aurora Diagnostics Log")
        PrismCard {
            SelectionContainer {
                Text(
                    text = logText,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    lineHeight = 15.5.sp,
                    color = PrismColors.TextPrimary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(PrismColors.Obsidian)
                        .border(1.dp, PrismColors.BorderSubtle, RoundedCornerShape(12.dp))
                        .padding(10.dp)
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PrismNeonButton(
                    text = "Copy Log",
                    icon = Icons.Rounded.ContentCopy,
                    accent = accent,
                    onClick = {
                        copyToClipboard(context, "Aurora Diagnostics Log", AuroraDiagnostics.readLog())
                        Toast.makeText(context, "Log copied", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.weight(1f)
                )
                PrismSecondaryButton(
                    text = "Refresh",
                    onClick = ::refreshDiagnostics
                )
                PrismSecondaryButton(
                    text = "Clear",
                    icon = Icons.Rounded.DeleteOutline,
                    onClick = {
                        AuroraDiagnostics.clearLog()
                        refreshDiagnostics()
                    }
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        val ver = remember {
            try {
                val info = context.packageManager.getPackageInfo(context.packageName, 0)
                val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
                "Prysm v${info.versionName ?: "?"} ($code) · Aurora Clean-Slate Engine"
            } catch (_: Exception) {
                "Prysm · Aurora Clean-Slate Engine"
            }
        }
        Text(
            text = ver,
            style = MaterialTheme.typography.bodySmall,
            color = PrismColors.TextTertiary,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        )
    }
}
