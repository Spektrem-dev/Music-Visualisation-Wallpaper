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
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.MicOff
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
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
import com.example.spectrum.shizuku.ShizukuAudioClient
import com.example.spectrum.ui.components.BrailleArt
import com.example.spectrum.ui.components.PrismCard
import com.example.spectrum.ui.components.PrismNeonButton
import com.example.spectrum.ui.components.PrismSecondaryButton
import com.example.spectrum.ui.components.PrismSectionHeader
import com.example.spectrum.ui.components.PrismStatusBadge
import com.example.spectrum.ui.theme.LocalPrismRainbow
import com.example.spectrum.ui.theme.PrismColors

private val AsciiCanvasShape = RoundedCornerShape(14.dp)

@Composable
fun StudioScreen(
    isWallpaperActive: Boolean,
    activeKind: Wallpapers.Kind,
    hasAudioPermission: Boolean,
    is16BitActive: Boolean,
    spectrumConfig: SpectrumConfig,
    spectrumAccent: Color,
    onRequestAudioPermission: () -> Unit,
    onOpenCustomize: (Wallpapers.Kind) -> Unit,
    onRefreshState: () -> Unit,
    contentBottomPadding: PaddingValues = PaddingValues(bottom = 104.dp),
) {
    val context = LocalContext.current
    val rainbowMode = LocalPrismRainbow.current
    var showWidgetGuide by remember { mutableStateOf(false) }

    val spectrumBraille = remember(spectrumConfig.style) {
        BrailleArt.renderStudioSpectrum(style = spectrumConfig.style)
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
            Text(
                text = "Prysm",
                style = if (rainbowMode) {
                    MaterialTheme.typography.headlineLarge.copy(brush = PrismColors.AuroraTitleBrush)
                } else {
                    MaterialTheme.typography.headlineLarge
                }
            )
            PrismStatusBadge(
                text = if (isWallpaperActive) "${activeKind.label} Live" else "Not Applied",
                color = if (isWallpaperActive) PrismColors.forKind(activeKind, spectrumConfig.theme) else PrismColors.TextSecondary,
                showDot = true,
                rainbow = isWallpaperActive && activeKind == Wallpapers.Kind.AURORA
            )
        }

        if (!hasAudioPermission) {
            Spacer(Modifier.height(14.dp))
            PrismCard(highlightColor = PrismColors.Warning) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .background(PrismColors.Warning.copy(alpha = 0.16f), CircleShape),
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
                            text = "Allow audio so Prysm reacts to your music.",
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
                QuickStartStep("1", "Tap Apply on Spectrum or Aurora", spectrumAccent)
                QuickStartStep("2", "Confirm \"Set wallpaper\" in the preview", spectrumAccent)
                QuickStartStep("3", "Choose Home screen — switching afterwards is instant", spectrumAccent)
            }
        }

        PrismSectionHeader(title = "Wallpapers")

        // Spectrum Card — high-res Unicode Braille Mirrored Equalizer in active Spectrum color
        WallpaperHeroCard(
            kind = Wallpapers.Kind.SPECTRUM,
            brailleArt = spectrumBraille,
            accent = spectrumAccent,
            useAuroraRainbow = false,
            subtitleTag = spectrumConfig.theme.label,
            isCurrentActive = isWallpaperActive && (activeKind == Wallpapers.Kind.SPECTRUM),
            isWallpaperApplied = isWallpaperActive,
            onApplyOrSwitch = { launchSetup(context, Wallpapers.Kind.SPECTRUM.key) },
            onCustomize = { onOpenCustomize(Wallpapers.Kind.SPECTRUM) }
        )

        Spacer(Modifier.height(14.dp))

        // Aurora Card — interwoven 3-ribbon Aurora Borealis Unicode Braille in celestial rainbow
        WallpaperHeroCard(
            kind = Wallpapers.Kind.AURORA,
            brailleArt = BrailleArt.CARD_AURORA_RIBBONS,
            accent = PrismColors.AuroraAmber,
            useAuroraRainbow = true,
            subtitleTag = "Celestial",
            isCurrentActive = isWallpaperActive && (activeKind == Wallpapers.Kind.AURORA),
            isWallpaperApplied = isWallpaperActive,
            onApplyOrSwitch = { launchSetup(context, Wallpapers.Kind.AURORA.key) },
            onCustomize = { onOpenCustomize(Wallpapers.Kind.AURORA) }
        )

        PrismSectionHeader(title = "Tools")

        val audioTileAccent = when {
            is16BitActive -> PrismColors.LabMint
            rainbowMode -> PrismColors.AuroraTabAccents[0]
            else -> spectrumAccent
        }
        val widgetTileAccent = if (rainbowMode) PrismColors.AuroraTabAccents[1] else spectrumAccent

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            QuickToolTile(
                title = if (is16BitActive) "16-Bit Active" else "16-Bit Audio",
                subtitle = when {
                    is16BitActive && ShizukuAudioClient.shizukuActive -> "Shizuku · tap to stop"
                    is16BitActive -> "Tap to stop"
                    ShizukuAudioClient.isShizukuRunning() -> "Shizuku · no prompt"
                    else -> "Hi-res capture"
                },
                icon = Icons.Rounded.HighQuality,
                accent = audioTileAccent,
                highlighted = is16BitActive,
                modifier = Modifier.weight(1f),
                onClick = {
                    if (PlaybackCaptureHub.active || ShizukuAudioClient.shizukuActive) {
                        if (ShizukuAudioClient.shizukuActive) {
                            ShizukuAudioClient.stop()
                        } else {
                            PlaybackCaptureService.stop(context)
                        }
                        onRefreshState()
                    } else if (ShizukuAudioClient.start(context)) {
                        onRefreshState()
                    } else {
                        context.startActivity(Intent(context, PlaybackCaptureActivity::class.java))
                    }
                }
            )
            QuickToolTile(
                title = "Switch Widget",
                subtitle = "2×2 Braille",
                icon = Icons.Rounded.Widgets,
                accent = widgetTileAccent,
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
        }

        Spacer(Modifier.height(16.dp))
        val versionLabel = remember(context) { appVersionLabel(context) }
        Text(
            text = versionLabel,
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
                Text("Long-press an empty spot on your home screen, open Widgets → Prysm, and drag \"Prysm Switch\" onto your home screen (2×2 widget).")
            },
            confirmButton = {
                TextButton(onClick = { showWidgetGuide = false }) {
                    Text("Got it", color = spectrumAccent)
                }
            }
        )
    }
}

@Composable
private fun WallpaperHeroCard(
    kind: Wallpapers.Kind,
    brailleArt: String,
    accent: Color,
    useAuroraRainbow: Boolean,
    subtitleTag: String,
    isCurrentActive: Boolean,
    isWallpaperApplied: Boolean,
    onApplyOrSwitch: () -> Unit,
    onCustomize: () -> Unit
) {
    PrismCard(
        highlightColor = if (isCurrentActive) accent else null,
        rainbow = useAuroraRainbow,
        contentPadding = PaddingValues(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = kind.label,
                    style = MaterialTheme.typography.headlineSmall,
                    color = PrismColors.TextPrimary
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = subtitleTag,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (useAuroraRainbow) PrismColors.TextSecondary else accent.copy(alpha = 0.8f)
                )
            }
            if (isCurrentActive) {
                PrismStatusBadge(
                    text = "Active",
                    color = accent,
                    showDot = true,
                    rainbow = useAuroraRainbow
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        val canvasBorderModifier = if (useAuroraRainbow) {
            Modifier.border(
                1.dp,
                if (isCurrentActive) PrismColors.AuroraRainbowBorderBrush else PrismColors.AuroraRainbowBorderSubtleBrush,
                AsciiCanvasShape
            )
        } else {
            Modifier.border(
                1.dp,
                accent.copy(alpha = if (isCurrentActive) 0.55f else 0.24f),
                AsciiCanvasShape
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(126.dp)
                .background(Color.Black, AsciiCanvasShape)
                .then(canvasBorderModifier)
                .clickable { onCustomize() },
            contentAlignment = Alignment.Center
        ) {
            // Unobstructed Unicode Braille dot-matrix art (zero bitmaps)
            val artStyle = if (useAuroraRainbow) {
                TextStyle(
                    brush = PrismColors.AuroraRainbowBrush,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Normal,
                    fontSize = 11.5.sp,
                    lineHeight = 12.2.sp
                )
            } else {
                TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Normal,
                    fontSize = 9.6.sp,
                    lineHeight = 10.2.sp,
                    color = accent.copy(alpha = if (isCurrentActive) 0.96f else 0.84f)
                )
            }
            Text(
                text = brailleArt,
                softWrap = false,
                style = artStyle
            )
        }

        Spacer(Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (!isCurrentActive) {
                PrismNeonButton(
                    text = if (isWallpaperApplied) "Switch" else "Apply",
                    icon = Icons.Rounded.Bolt,
                    accent = accent,
                    rainbow = useAuroraRainbow,
                    onClick = onApplyOrSwitch,
                    modifier = Modifier.weight(1f)
                )
            }
            PrismSecondaryButton(
                text = "Customize",
                icon = Icons.Rounded.Tune,
                tint = if (isCurrentActive) (if (useAuroraRainbow) PrismColors.TextPrimary else accent) else PrismColors.TextPrimary,
                borderColor = if (isCurrentActive) (if (useAuroraRainbow) PrismColors.SystemViolet.copy(alpha = 0.6f) else accent.copy(alpha = 0.5f)) else PrismColors.BorderStrong,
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
                .background(accent.copy(alpha = 0.14f), RoundedCornerShape(10.dp))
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
private fun QuickStartStep(number: String, text: String, accent: Color) {
    Row(
        modifier = Modifier.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .background(accent.copy(alpha = 0.16f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = number,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                color = accent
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
