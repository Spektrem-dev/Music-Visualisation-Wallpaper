package com.example.spectrum.ui.screens

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.spectrum.PlaybackCaptureActivity
import com.example.spectrum.PlaybackCaptureHub
import com.example.spectrum.PlaybackCaptureService
import com.example.spectrum.SetupActivity
import com.example.spectrum.SpectrumConfig
import com.example.spectrum.SwitchWidgetProvider
import com.example.spectrum.Wallpapers
import com.example.spectrum.aurora.model.AuroraConfig
import com.example.spectrum.ui.components.AuroraCardThumbnailPreview
import com.example.spectrum.ui.components.PrismCard
import com.example.spectrum.ui.components.PrismNeonButton
import com.example.spectrum.ui.components.PrismSecondaryButton
import com.example.spectrum.ui.components.PrismSectionHeader
import com.example.spectrum.ui.components.PrismStatusBadge
import com.example.spectrum.ui.components.SpektremLivePreview
import com.example.spectrum.ui.theme.PrismColors

@Composable
fun StudioScreen(
    isWallpaperActive: Boolean,
    activeKind: Wallpapers.Kind,
    hasAudioPermission: Boolean,
    is16BitActive: Boolean,
    spektremConfig: SpectrumConfig,
    auroraConfig: AuroraConfig,
    onRequestAudioPermission: () -> Unit,
    onOpenCustomize: (Wallpapers.Kind) -> Unit,
    onOpenDirector: () -> Unit,
    onRefreshState: () -> Unit,
    contentBottomPadding: PaddingValues = PaddingValues(bottom = 104.dp)
) {
    val context = LocalContext.current
    var showWidgetGuide by remember { mutableStateOf(false) }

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
                    text = "Prysm",
                    style = MaterialTheme.typography.headlineLarge
                )
                Text(
                    text = "Live Music Wallpapers",
                    style = MaterialTheme.typography.bodySmall,
                    color = PrismColors.TextSecondary
                )
            }
            PrismStatusBadge(
                text = if (isWallpaperActive) "${activeKind.label} Live" else "Not Applied",
                color = if (isWallpaperActive) PrismColors.forKind(activeKind) else PrismColors.TextSecondary,
                showDot = true
            )
        }

        if (!hasAudioPermission) {
            Spacer(Modifier.height(14.dp))
            PrismCard(highlightColor = PrismColors.Warning) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(PrismColors.Warning.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MicOff,
                            contentDescription = null,
                            tint = PrismColors.Warning,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Audio access needed",
                            style = MaterialTheme.typography.titleSmall,
                            color = PrismColors.TextPrimary
                        )
                        Text(
                            text = "Allow audio so Prysm reacts to your music instead of staying idle.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                PrismNeonButton(
                    text = "Allow Audio Access",
                    onClick = onRequestAudioPermission,
                    accent = PrismColors.Warning,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        if (!isWallpaperActive) {
            Spacer(Modifier.height(14.dp))
            PrismCard {
                Text("Quick Start", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                QuickStartStep("1", "Tap Apply on Spektrem or Aurora below")
                QuickStartStep("2", "Confirm \"Set wallpaper\" in the system preview")
                QuickStartStep("3", "Choose Home screen — switching afterwards is instant")
            }
        }

        PrismSectionHeader(title = "Live Wallpapers")

        WallpaperHeroCard(
            kind = Wallpapers.Kind.SPECTRUM,
            tagline = "Minimalist geometric bars, waveform & horizon on pure OLED black.",
            subtitleBadge = "OLED Geometric",
            isCurrentActive = isWallpaperActive && activeKind == Wallpapers.Kind.SPECTRUM,
            isWallpaperApplied = isWallpaperActive,
            preview = {
                SpektremLivePreview(
                    config = spektremConfig,
                    modifier = Modifier.fillMaxWidth().height(116.dp)
                )
            },
            onApplyOrSwitch = { launchSetup(context, Wallpapers.Kind.SPECTRUM.key) },
            onCustomize = { onOpenCustomize(Wallpapers.Kind.SPECTRUM) }
        )

        Spacer(Modifier.height(14.dp))

        WallpaperHeroCard(
            kind = Wallpapers.Kind.AURORA,
            tagline = "Portrait-fitted Royal 197 ribbons, reaction-diffusion trails & native instrument organs.",
            subtitleBadge = "Royal 197 · GLES 3.0",
            isCurrentActive = isWallpaperActive && activeKind == Wallpapers.Kind.AURORA,
            isWallpaperApplied = isWallpaperActive,
            preview = {
                AuroraCardThumbnailPreview(
                    config = auroraConfig,
                    modifier = Modifier.fillMaxWidth().height(116.dp)
                )
            },
            onApplyOrSwitch = { launchSetup(context, Wallpapers.Kind.AURORA.key) },
            onCustomize = { onOpenCustomize(Wallpapers.Kind.AURORA) }
        )

        PrismSectionHeader(title = "Quick Tools")

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            QuickToolTile(
                title = "Switch Widget",
                subtitle = "1×1 instant toggle",
                icon = Icons.Rounded.Widgets,
                accent = PrismColors.SpektremCyan,
                modifier = Modifier.weight(1f),
                onClick = {
                    val manager = AppWidgetManager.getInstance(context)
                    if (manager.isRequestPinAppWidgetSupported) {
                        manager.requestPinAppWidget(
                            ComponentName(context, SwitchWidgetProvider::class.java),
                            null,
                            null
                        )
                    } else {
                        showWidgetGuide = true
                    }
                }
            )
            QuickToolTile(
                title = if (is16BitActive) "16-Bit Active" else "16-Bit Audio",
                subtitle = if (is16BitActive) "Tap to stop" else "Hi-res capture",
                icon = Icons.Rounded.HighQuality,
                accent = if (is16BitActive) PrismColors.LabMint else PrismColors.AuroraAmber,
                highlighted = is16BitActive,
                modifier = Modifier.weight(1f),
                onClick = {
                    if (PlaybackCaptureHub.active) {
                        PlaybackCaptureService.stop(context)
                        onRefreshState()
                    } else {
                        context.startActivity(Intent(context, PlaybackCaptureActivity::class.java))
                    }
                }
            )
        }

        Spacer(Modifier.height(12.dp))

        PrismCard(
            modifier = Modifier.clickable { onOpenDirector() },
            contentPadding = PaddingValues(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(PrismColors.LabMint.copy(alpha = 0.14f))
                        .border(1.dp, PrismColors.LabMint.copy(alpha = 0.4f), RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = PrismColors.LabMint,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Aurora Scenario Director", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Live GLES 3.0 stage, scenario triggers, instrument pads & 1-tap AI Snapshot",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = "Open Scenario Director",
                    tint = PrismColors.LabMint,
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        Text(
            text = appVersionLabel(context),
            style = MaterialTheme.typography.bodySmall,
            color = PrismColors.TextTertiary,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        )
    }

    if (showWidgetGuide) {
        AlertDialog(
            onDismissRequest = { showWidgetGuide = false },
            containerColor = PrismColors.Surface1,
            titleContentColor = PrismColors.TextPrimary,
            textContentColor = PrismColors.TextSecondary,
            title = { Text("Add Prysm Switch Widget") },
            text = {
                Text("Long-press an empty spot on your home screen, open Widgets, and drag \"Prysm switch\" onto your home screen.")
            },
            confirmButton = {
                TextButton(onClick = { showWidgetGuide = false }) {
                    Text("Got it", color = PrismColors.SpektremCyan)
                }
            }
        )
    }
}

@Composable
private fun WallpaperHeroCard(
    kind: Wallpapers.Kind,
    tagline: String,
    subtitleBadge: String,
    isCurrentActive: Boolean,
    isWallpaperApplied: Boolean,
    preview: @Composable () -> Unit,
    onApplyOrSwitch: () -> Unit,
    onCustomize: () -> Unit
) {
    val accent = PrismColors.forKind(kind)
    PrismCard(highlightColor = if (isCurrentActive) accent else null) {
        Box(modifier = Modifier.fillMaxWidth().clickable { onCustomize() }) {
            preview()
            if (isCurrentActive) {
                PrismStatusBadge(
                    text = "Active",
                    color = accent,
                    modifier = Modifier.align(Alignment.TopEnd).padding(10.dp)
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = kind.label,
                style = MaterialTheme.typography.headlineSmall
            )
            Text(
                text = subtitleBadge,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                color = accent.copy(alpha = 0.85f)
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = tagline,
            style = MaterialTheme.typography.bodyMedium
        )
        Spacer(Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (!isCurrentActive) {
                PrismNeonButton(
                    text = if (isWallpaperApplied) "Switch" else "Apply",
                    icon = Icons.Rounded.Bolt,
                    accent = accent,
                    onClick = onApplyOrSwitch,
                    modifier = Modifier.weight(1f)
                )
            }
            PrismSecondaryButton(
                text = if (kind == Wallpapers.Kind.AURORA) "Aurora Studio" else "Customize",
                icon = Icons.Rounded.Tune,
                tint = if (isCurrentActive) accent else PrismColors.TextPrimary,
                borderColor = if (isCurrentActive) accent.copy(alpha = 0.5f) else PrismColors.BorderStrong,
                onClick = onCustomize,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun QuickToolTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false
) {
    PrismCard(
        modifier = modifier.clickable { onClick() },
        highlightColor = if (highlighted) accent else null,
        contentPadding = PaddingValues(14.dp)
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(accent.copy(alpha = 0.14f))
                .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.height(10.dp))
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(2.dp))
        Text(subtitle, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun QuickStartStep(number: String, text: String) {
    Row(
        modifier = Modifier.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(PrismColors.SpektremCyan.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = number,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                color = PrismColors.SpektremCyan
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = PrismColors.TextPrimary)
    }
}

private fun launchSetup(context: Context, target: String) {
    context.startActivity(
        Intent(context, SetupActivity::class.java).putExtra(SetupActivity.EXTRA_TARGET, target)
    )
}

private fun appVersionLabel(context: Context): String = try {
    val info = context.packageManager.getPackageInfo(context.packageName, 0)
    val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
    "Prysm v${info.versionName ?: "?"} ($code)"
} catch (_: Exception) {
    "Prysm"
}
