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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import com.example.spectrum.shizuku.ShizukuAudioClient
import com.example.spectrum.ui.components.PrismCard
import com.example.spectrum.ui.components.PrismNeonButton
import com.example.spectrum.ui.components.PrismSecondaryButton
import com.example.spectrum.ui.components.PrismSectionHeader
import com.example.spectrum.ui.components.PrismStatusBadge
import com.example.spectrum.ui.theme.LocalPrismRainbow
import com.example.spectrum.ui.theme.PrismColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val LogBoxShape = RoundedCornerShape(12.dp)

@Composable
fun SystemScreen(
    hasAudioPermission: Boolean,
    is16BitActive: Boolean,
    auroraConfig: AuroraConfig,
    appAccent: Color = PrismColors.SpektremCyan,
    onRequestAudioPermission: () -> Unit,
    onRefreshState: () -> Unit,
    contentBottomPadding: PaddingValues = PaddingValues(bottom = 104.dp)
) {
    val context = LocalContext.current
    val accent = appAccent
    val scope = rememberCoroutineScope()

    var audioProbeResult by remember {
        mutableStateOf("Tap Test Audio Capture while music plays to verify Visualizer(0) output mix access.")
    }
    var probing by remember { mutableStateOf(false) }
    var diagRefreshTick by remember { mutableIntStateOf(0) }
    var logText by remember { mutableStateOf("Loading diagnostics…") }
    var disabledStages by remember { mutableStateOf("none") }
    var lastCrashStage by remember { mutableStateOf("") }

    // Offload disk log read to Dispatchers.IO (never block main thread on tab switch)
    LaunchedEffect(diagRefreshTick) {
        val (log, disabled, crash) = withContext(Dispatchers.IO) {
            Triple(
                AuroraDiagnostics.readLog().takeLast(1800),
                AuroraDiagnostics.disabledSummary(),
                AuroraDiagnostics.lastCrashStage()
            )
        }
        logText = log
        disabledStages = disabled
        lastCrashStage = crash
    }

    fun refreshDiagnostics() {
        diagRefreshTick++
        onRefreshState()
    }

    val versionText = remember(context) {
        try {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
            "Prysm v${info.versionName ?: "?"} ($code) · Aurora Clean-Slate Engine"
        } catch (_: Exception) {
            "Prysm · Aurora Clean-Slate Engine"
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
        item(key = "sys_header", contentType = "header") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    val rainbowMode = LocalPrismRainbow.current
                    Text(
                        text = "System & Health",
                        style = if (rainbowMode) {
                            MaterialTheme.typography.headlineLarge.copy(brush = PrismColors.AuroraTitleBrush)
                        } else {
                            MaterialTheme.typography.headlineLarge
                        }
                    )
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
        }

        item(key = "sys_audio", contentType = "card") {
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
        }

        item(key = "sys_16bit", contentType = "card") {
            val shizukuRunning = ShizukuAudioClient.isShizukuRunning()
            val shizukuActive = ShizukuAudioClient.shizukuActive
            PrismSectionHeader("16-Bit High-Resolution Capture")
            PrismCard(highlightColor = if (is16BitActive) PrismColors.LabMint else null) {
                Text(
                    text = "Status: ${PlaybackCaptureHub.status}",
                    style = MaterialTheme.typography.titleSmall,
                    color = if (is16BitActive) PrismColors.LabMint else PrismColors.TextPrimary
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Shizuku: ${ShizukuAudioClient.availabilityLabel()}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (shizukuActive || shizukuRunning) PrismColors.LabMint else PrismColors.TextSecondary
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Shizuku uses AudioPolicy loopback (no screen-recording prompt or notification). MediaProjection remains available as fallback.",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(12.dp))
                if (is16BitActive || shizukuActive) {
                    PrismSecondaryButton(
                        text = "Stop 16-Bit Capture",
                        icon = Icons.Rounded.HighQuality,
                        tint = PrismColors.LabMint,
                        borderColor = PrismColors.LabMint.copy(alpha = 0.5f),
                        onClick = {
                            if (shizukuActive) ShizukuAudioClient.stop()
                            if (PlaybackCaptureHub.active) PlaybackCaptureService.stop(context)
                            refreshDiagnostics()
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    PrismNeonButton(
                        text = if (shizukuRunning) "Enable via Shizuku (No Prompt)" else "Enable via Shizuku (Not Running)",
                        icon = Icons.Rounded.HighQuality,
                        accent = PrismColors.LabMint,
                        enabled = shizukuRunning,
                        onClick = {
                            ShizukuAudioClient.start(context)
                            scope.launch {
                                delay(400L)
                                refreshDiagnostics()
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    PrismSecondaryButton(
                        text = "Enable via Screen Capture (MediaProjection)",
                        icon = Icons.Rounded.HighQuality,
                        onClick = {
                            context.startActivity(Intent(context, PlaybackCaptureActivity::class.java))
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        item(key = "sys_safety", contentType = "card") {
            PrismSectionHeader("Aurora Engine Safety & Fallbacks")
            PrismCard {
                val activeRoutes = remember(auroraConfig.patchEncoded) {
                    AuroraPatch.parse(auroraConfig.patchEncoded).routes.size
                }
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
        }

        item(key = "sys_log", contentType = "log") {
            PrismSectionHeader("Aurora Diagnostics Log")
            PrismCard {
                Text(
                    text = logText,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    lineHeight = 15.5.sp,
                    color = PrismColors.TextPrimary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(PrismColors.Obsidian, LogBoxShape)
                        .border(1.dp, PrismColors.BorderSubtle, LogBoxShape)
                        .padding(10.dp)
                )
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
                            scope.launch {
                                val fullLog = withContext(Dispatchers.IO) { AuroraDiagnostics.readLog() }
                                copyToClipboard(context, "Aurora Diagnostics Log", fullLog)
                                Toast.makeText(context, "Log copied", Toast.LENGTH_SHORT).show()
                            }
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
        }

        item(key = "sys_footer", contentType = "footer") {
            Spacer(Modifier.height(16.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                Text(
                    text = versionText,
                    style = MaterialTheme.typography.bodySmall,
                    color = PrismColors.TextTertiary
                )
            }
        }
    }
}
