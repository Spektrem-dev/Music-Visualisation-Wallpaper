package com.example.spectrum.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.example.spectrum.SpectrumConfig
import com.example.spectrum.SpectrumStyle
import com.example.spectrum.aurora.model.AuroraConfig
import com.example.spectrum.ui.theme.PrismColors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Lightweight animated Compose Canvas preview for Spektrem (preserved from prism-neon-ui-rebuild).
 */
@Composable
fun SpektremLivePreview(
    config: SpectrumConfig,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "spektremPreview")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "spektremPhase"
    )

    val coreColor = Color(config.theme.coreR, config.theme.coreG, config.theme.coreB)
    val edgeColor = Color(config.theme.edgeR, config.theme.edgeG, config.theme.edgeB)
    val glowAlpha = (config.glowPct / 100f).coerceIn(0f, 1f) * 0.45f
    val heightScale = (config.heightPct / 100f).coerceIn(0.3f, 1f)
    val barsToDraw = (config.barCount / 2).coerceIn(16, 36)

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color.Black)
            .border(1.dp, edgeColor.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val cy = h * 0.5f

            if (glowAlpha > 0.02f) {
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(edgeColor.copy(alpha = glowAlpha * 0.45f), Color.Transparent),
                        center = Offset(w * 0.5f, cy),
                        radius = w * 0.65f
                    )
                )
            }

            fun barAmp(i: Int): Float {
                val u = i.toFloat() / (barsToDraw - 1).coerceAtLeast(1)
                val envelope = sin(u * PI).toFloat().coerceAtLeast(0.18f)
                val bassBoost = if (u < 0.33f) config.bassPct / 100f else if (u < 0.66f) config.vocalPct / 100f else config.treblePct / 100f
                val wave1 = 0.5f + 0.5f * sin(phase * 2f + i * 0.42f)
                val wave2 = 0.5f + 0.5f * cos(phase * 3f - i * 0.28f)
                val raw = (0.22f + 0.78f * (wave1 * 0.65f + wave2 * 0.35f)) * envelope * bassBoost.coerceIn(0.25f, 1.5f)
                return (raw * heightScale * 0.44f * h).coerceIn(3f, h * 0.44f)
            }

            when (config.style) {
                SpectrumStyle.BARS -> {
                    val padX = w * 0.08f
                    val usableW = w - padX * 2f
                    val step = usableW / barsToDraw
                    val barW = (step * 0.56f).coerceAtLeast(2f)
                    for (i in 0 until barsToDraw) {
                        val x = padX + i * step + (step - barW) * 0.5f
                        val amp = barAmp(i)
                        if (glowAlpha > 0.02f) {
                            drawRoundRect(
                                color = edgeColor.copy(alpha = glowAlpha),
                                topLeft = Offset(x - barW * 0.35f, cy - amp - 2f),
                                size = Size(barW * 1.7f, amp * 2f + 4f),
                                cornerRadius = CornerRadius(barW, barW)
                            )
                        }
                        drawRoundRect(
                            brush = Brush.verticalGradient(
                                colors = listOf(edgeColor, coreColor, edgeColor),
                                startY = cy - amp,
                                endY = cy + amp
                            ),
                            topLeft = Offset(x, cy - amp),
                            size = Size(barW, amp * 2f),
                            cornerRadius = CornerRadius(barW * 0.5f, barW * 0.5f)
                        )
                        if (config.showPeaks) {
                            val peakOffset = amp + 5.dp.toPx()
                            drawCircle(
                                color = coreColor.copy(alpha = 0.9f),
                                radius = barW * 0.42f,
                                center = Offset(x + barW * 0.5f, (cy - peakOffset).coerceAtLeast(4f))
                            )
                            drawCircle(
                                color = coreColor.copy(alpha = 0.9f),
                                radius = barW * 0.42f,
                                center = Offset(x + barW * 0.5f, (cy + peakOffset).coerceAtMost(h - 4f))
                            )
                        }
                    }
                }

                SpectrumStyle.WAVEFORM -> {
                    val padX = w * 0.06f
                    val usableW = w - padX * 2f
                    val topPath = Path()
                    val botPath = Path()
                    for (i in 0 until barsToDraw) {
                        val x = padX + (i.toFloat() / (barsToDraw - 1)) * usableW
                        val amp = barAmp(i)
                        if (i == 0) {
                            topPath.moveTo(x, cy - amp)
                            botPath.moveTo(x, cy + amp)
                        } else {
                            topPath.lineTo(x, cy - amp)
                            botPath.lineTo(x, cy + amp)
                        }
                    }
                    if (glowAlpha > 0.02f) {
                        drawPath(topPath, edgeColor.copy(alpha = glowAlpha), style = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round))
                        drawPath(botPath, edgeColor.copy(alpha = glowAlpha), style = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round))
                    }
                    drawPath(topPath, coreColor, style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round))
                    drawPath(botPath, edgeColor, style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round))
                }

                SpectrumStyle.HORIZON -> {
                    drawLine(
                        color = edgeColor.copy(alpha = 0.35f),
                        start = Offset(w * 0.06f, cy),
                        end = Offset(w * 0.94f, cy),
                        strokeWidth = 1.dp.toPx()
                    )
                    val padX = w * 0.08f
                    val usableW = w - padX * 2f
                    val step = usableW / barsToDraw
                    for (i in 0 until barsToDraw) {
                        val x = padX + i * step + step * 0.5f
                        val amp = barAmp(i) * 0.85f
                        drawCircle(
                            color = coreColor,
                            radius = 2.2.dp.toPx(),
                            center = Offset(x, cy - amp)
                        )
                        drawCircle(
                            color = edgeColor.copy(alpha = 0.85f),
                            radius = 2.2.dp.toPx(),
                            center = Offset(x, cy + amp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Lightweight animated card thumbnail for the Home Studio card (real OpenGL ES 3.0 stage runs in Aurora Studio & Director).
 */
@Composable
fun AuroraCardThumbnailPreview(
    config: AuroraConfig,
    modifier: Modifier = Modifier
) {
    val speedScale = ((config.motionPct + config.ribbonSpeedPct) / 200f).coerceIn(0.35f, 2.2f)
    val duration = (4600 / speedScale).toInt().coerceIn(1800, 9000)

    val transition = rememberInfiniteTransition(label = "auroraCardPreview")
    val t by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = duration, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "auroraCardPhase"
    )

    val bright = (config.brightPct / 100f).coerceIn(0.3f, 1.5f)
    val glow = (config.glowPct / 100f).coerceIn(0f, 2f)
    val mirror = (config.mirrorPct / 100f).coerceIn(0f, 1f)
    val trails = (config.trailsPct / 90f).coerceIn(0.15f, 1f)
    val span = (config.ribbonSpanPct / 100f).coerceIn(0.6f, 1.25f)

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color.Black)
            .border(1.dp, PrismColors.AuroraAmber.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val cx = w * 0.5f
            val cy = h * 0.5f

            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFFFF7A2F).copy(alpha = (0.20f * glow * bright).coerceAtMost(0.45f)),
                        Color(0xFF8B5CF6).copy(alpha = (0.14f * trails * bright).coerceAtMost(0.32f)),
                        Color.Transparent
                    ),
                    center = Offset(cx + cos(t) * w * 0.14f, cy + sin(t) * h * 0.14f),
                    radius = w * 0.68f
                )
            )

            val ribbonColors = listOf(
                Color(0xFFFFB04D),
                Color(0xFFFF5E7E),
                Color(0xFF38BDF8)
            )
            val spans = floatArrayOf(0.38f, 0.24f, 0.12f)

            ribbonColors.forEachIndexed { idx, baseColor ->
                val path = Path()
                val mirroredPath = Path()
                val steps = 40
                val baseSpan = spans[idx] * span
                for (i in 0..steps) {
                    val u = i.toFloat() / steps
                    val angle = u * 2.5f * PI.toFloat() + t + idx * 1.4f
                    val rx = w * baseSpan * (0.72f + 0.28f * sin(t + idx))
                    val ry = h * baseSpan * (0.72f + 0.28f * cos(t * 1.3f + idx))
                    val px = cx + cos(angle) * rx * sin(u * PI.toFloat() + 0.4f)
                    val py = cy + sin(angle * 1.3f + idx) * ry
                    if (i == 0) {
                        path.moveTo(px, py)
                        mirroredPath.moveTo(w - px, h - py)
                    } else {
                        path.lineTo(px, py)
                        mirroredPath.lineTo(w - px, h - py)
                    }
                }
                val strokeAlpha = (0.78f * bright).coerceIn(0.25f, 1f)
                val haloAlpha = (0.26f * glow * trails * bright).coerceIn(0.05f, 0.5f)
                drawPath(path, baseColor.copy(alpha = haloAlpha), style = Stroke(width = 10.dp.toPx(), cap = StrokeCap.Round))
                drawPath(path, baseColor.copy(alpha = strokeAlpha), style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round))

                if (mirror > 0.05f) {
                    drawPath(mirroredPath, baseColor.copy(alpha = haloAlpha * mirror), style = Stroke(width = 9.dp.toPx(), cap = StrokeCap.Round))
                    drawPath(mirroredPath, baseColor.copy(alpha = strokeAlpha * mirror * 0.85f), style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
                }
            }

            val pulse = 0.5f + 0.5f * abs(sin(t * 2f))
            drawCircle(
                color = PrismColors.AuroraAmber.copy(alpha = (0.18f * pulse * bright).coerceAtMost(0.35f)),
                radius = minOf(w, h) * (0.14f + 0.12f * pulse),
                center = Offset(cx, cy),
                style = Stroke(width = 1.5.dp.toPx())
            )
        }
    }
}
