package com.example.spectrum.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.spectrum.ui.theme.PrismColors
import kotlin.math.abs
import kotlin.math.floor

enum class PrismTab(val label: String, val icon: ImageVector) {
    STUDIO("Studio", Icons.Rounded.AutoAwesome),
    CUSTOMIZE("Customize", Icons.Rounded.Tune),
    LAB("Director", Icons.Rounded.GraphicEq),
    SYSTEM("System", Icons.Rounded.Shield)
}

private val PillOuterShape = RoundedCornerShape(28.dp)
private val BarBackgroundColor = Color(0xF50E0E17)
private val BarBorderColor = PrismColors.BorderStrong.copy(alpha = 0.85f)

/**
 * Floating 4-button OLED neon pill navigation bar.
 *
 * [indicatorPosProvider] returns a continuous Float in 0f..(tabs.size - 1)f:
 *  - Tracks your finger 1:1 while swiping HorizontalPager.
 *  - Glides smoothly over ~540ms when clicking tabs (even across distant tabs without dragging
 *    intermediate pages through the viewport!).
 *  - Zero heap allocations per draw frame (no radialGradient/List allocations inside drawBehind).
 */
@Composable
fun PrismFloatingBottomBar(
    selectedTab: PrismTab,
    indicatorPosProvider: () -> Float,
    tabAccents: List<Color>,
    onSelectTab: (PrismTab) -> Unit,
    modifier: Modifier = Modifier,
    rainbowMode: Boolean = false
) {
    val haptic = LocalHapticFeedback.current
    val tabs = PrismTab.entries

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        val barBorderMod = if (rainbowMode) {
            Modifier.border(1.dp, PrismColors.AuroraRainbowBorderSubtleBrush, PillOuterShape)
        } else {
            Modifier.border(1.dp, BarBorderColor, PillOuterShape)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .clip(PillOuterShape)
                .background(BarBackgroundColor, PillOuterShape)
                .then(barBorderMod)
                .padding(6.dp)
                .drawBehind {
                    val pos = indicatorPosProvider().coerceIn(0f, (tabs.size - 1).toFloat())
                    val leftIdx = floor(pos).toInt().coerceIn(0, tabs.size - 1)
                    val rightIdx = (leftIdx + 1).coerceIn(0, tabs.size - 1)
                    val frac = pos - leftIdx
                    val glowColor = lerp(tabAccents[leftIdx], tabAccents[rightIdx], frac)

                    val slotW = size.width / tabs.size
                    val x = pos * slotW
                    val radiusPx = 22.dp.toPx()
                    val cr = CornerRadius(radiusPx, radiusPx)
                    val haloPad = 3.dp.toPx()
                    val halfStroke = 0.5.dp.toPx()

                    if (rainbowMode) {
                        // Sleek iridescent rainbow pill glow + rainbow hairline stroke (zero allocations)
                        drawRoundRect(
                            brush = PrismColors.AuroraRainbowSoftBrush,
                            topLeft = Offset(x, 0f),
                            size = Size(slotW, size.height),
                            cornerRadius = cr
                        )
                        drawRoundRect(
                            brush = PrismColors.AuroraRainbowBorderBrush,
                            topLeft = Offset(x + halfStroke, halfStroke),
                            size = Size(slotW - halfStroke * 2f, size.height - halfStroke * 2f),
                            cornerRadius = cr,
                            style = Stroke(width = 1.2.dp.toPx())
                        )
                    } else {
                        // Zero-allocation soft outer neon glow
                        drawRoundRect(
                            color = glowColor.copy(alpha = 0.09f),
                            topLeft = Offset((x - haloPad).coerceAtLeast(0f), 0f),
                            size = Size((slotW + haloPad * 2f).coerceAtMost(size.width), size.height),
                            cornerRadius = cr
                        )
                        // Gliding neon pill fill
                        drawRoundRect(
                            color = glowColor.copy(alpha = 0.19f),
                            topLeft = Offset(x, 0f),
                            size = Size(slotW, size.height),
                            cornerRadius = cr
                        )
                        // Crisp neon pill border
                        drawRoundRect(
                            color = glowColor.copy(alpha = 0.65f),
                            topLeft = Offset(x + halfStroke, halfStroke),
                            size = Size(slotW - halfStroke * 2f, size.height - halfStroke * 2f),
                            cornerRadius = cr,
                            style = Stroke(width = 1.dp.toPx())
                        )
                    }
                },
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabs.forEachIndexed { index, tab ->
                val selected = tab == selectedTab
                val fgColor = if (selected) tabAccents[index] else PrismColors.TextSecondary
                val interactionSource = remember { MutableInteractionSource() }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null
                        ) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelectTab(tab)
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = tab.label,
                        tint = fgColor,
                        modifier = Modifier
                            .size(21.dp)
                            .graphicsLayer {
                                val dist = abs(indicatorPosProvider() - index).coerceIn(0f, 1f)
                                val scale = 1.0f + (1.0f - dist) * 0.10f
                                scaleX = scale
                                scaleY = scale
                            }
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = tab.label,
                        color = fgColor,
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }
        }
    }
}
