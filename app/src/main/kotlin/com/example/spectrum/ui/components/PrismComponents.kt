package com.example.spectrum.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.spectrum.ui.theme.LocalPrismAccent
import com.example.spectrum.ui.theme.LocalPrismRainbow
import com.example.spectrum.ui.theme.PrismColors
import kotlin.math.abs
import kotlin.math.roundToInt

private val CardShape = RoundedCornerShape(20.dp)
private val GroupTopShape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
private val GroupMiddleShape = RoundedCornerShape(0.dp)
private val GroupBottomShape = RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp)
private val ButtonShape = RoundedCornerShape(14.dp)
private val SegmentContainerShape = RoundedCornerShape(14.dp)
private val SegmentItemShape = RoundedCornerShape(11.dp)
private val DefaultCardPadding = PaddingValues(16.dp)
private val TickMarkColor = PrismColors.TextTertiary.copy(alpha = 0.75f)
private val MeterRefColor = PrismColors.TextPrimary.copy(alpha = 0.85f)
private val DividerSubtle = PrismColors.BorderSubtle.copy(alpha = 0.5f)

enum class CardGroupPosition { SINGLE, TOP, MIDDLE, BOTTOM }

/** Elevated OLED smoked-glass card with optional neon or Aurora rainbow highlight border. */
@Composable
fun PrismCard(
    modifier: Modifier = Modifier,
    highlightColor: Color? = null,
    rainbow: Boolean = LocalPrismRainbow.current,
    contentPadding: PaddingValues = DefaultCardPadding,
    content: @Composable ColumnScope.() -> Unit
) {
    val useRainbow = rainbow && highlightColor != null
    val bgMod = when {
        useRainbow -> Modifier.background(PrismColors.Surface1, CardShape)
        highlightColor != null -> {
            val brush = remember(highlightColor) {
                Brush.verticalGradient(listOf(highlightColor.copy(alpha = 0.08f), PrismColors.Surface1))
            }
            Modifier.background(brush, CardShape)
        }
        else -> Modifier.background(PrismColors.Surface1, CardShape)
    }
    val borderMod = if (useRainbow) {
        Modifier.border(1.dp, PrismColors.AuroraRainbowBorderBrush, CardShape)
    } else {
        Modifier.border(1.dp, highlightColor?.copy(alpha = 0.55f) ?: PrismColors.BorderSubtle, CardShape)
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(bgMod)
            .then(borderMod)
            .padding(contentPadding),
        content = content
    )
}

/**
 * Lightweight grouped card item for LazyColumn so multi-slider cards can be split into
 * 1 item per slider (preventing multi-slider jank spikes during scrolling).
 */
@Composable
fun PrismGroupedItem(
    position: CardGroupPosition,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = when (position) {
        CardGroupPosition.SINGLE -> CardShape
        CardGroupPosition.TOP -> GroupTopShape
        CardGroupPosition.MIDDLE -> GroupMiddleShape
        CardGroupPosition.BOTTOM -> GroupBottomShape
    }
    val topPad = if (position == CardGroupPosition.TOP || position == CardGroupPosition.SINGLE) 14.dp else 4.dp
    val bottomPad = if (position == CardGroupPosition.BOTTOM || position == CardGroupPosition.SINGLE) 14.dp else 4.dp
    val showBottomDivider = position == CardGroupPosition.TOP || position == CardGroupPosition.MIDDLE

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(PrismColors.Surface1, shape)
            .drawBehind {
                val stroke = 1.dp.toPx()
                val border = PrismColors.BorderSubtle
                val inset = 16.dp.toPx()
                drawLine(border, Offset(stroke * 0.5f, 0f), Offset(stroke * 0.5f, size.height), stroke)
                drawLine(border, Offset(size.width - stroke * 0.5f, 0f), Offset(size.width - stroke * 0.5f, size.height), stroke)
                if (position == CardGroupPosition.TOP || position == CardGroupPosition.SINGLE) {
                    drawLine(border, Offset(inset, stroke * 0.5f), Offset(size.width - inset, stroke * 0.5f), stroke)
                }
                if (position == CardGroupPosition.BOTTOM || position == CardGroupPosition.SINGLE) {
                    drawLine(border, Offset(inset, size.height - stroke * 0.5f), Offset(size.width - inset, size.height - stroke * 0.5f), stroke)
                }
                if (showBottomDivider) {
                    drawLine(DividerSubtle, Offset(inset, size.height - stroke * 0.5f), Offset(size.width - inset, size.height - stroke * 0.5f), stroke)
                }
            }
            .padding(start = 16.dp, end = 16.dp, top = topPad, bottom = bottomPad),
        content = content
    )
}

/** Uppercase section kicker with optional trailing badge or action. */
@Composable
fun PrismSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 18.dp, bottom = 8.dp, start = 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title.uppercase(),
            style = MaterialTheme.typography.labelMedium,
            color = PrismColors.TextSecondary
        )
        trailing?.invoke()
    }
}

/** Glowing neon status pill with optional live dot and Aurora rainbow styling. */
@Composable
fun PrismStatusBadge(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = LocalPrismAccent.current,
    showDot: Boolean = true,
    rainbow: Boolean = LocalPrismRainbow.current
) {
    val bgMod = if (rainbow) {
        Modifier
            .background(PrismColors.AuroraRainbowSoftBrush, CircleShape)
            .border(1.dp, PrismColors.AuroraRainbowBorderBrush, CircleShape)
    } else {
        Modifier
            .background(color.copy(alpha = 0.14f), CircleShape)
            .border(1.dp, color.copy(alpha = 0.45f), CircleShape)
    }
    Row(
        modifier = modifier
            .then(bgMod)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showDot) {
            val dotMod = if (rainbow) {
                Modifier.size(6.dp).background(PrismColors.AuroraRainbowBrush, CircleShape)
            } else {
                Modifier.size(6.dp).background(color, CircleShape)
            }
            Box(modifier = dotMod)
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = text.uppercase(),
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
            color = if (rainbow) PrismColors.TextPrimary else color,
            maxLines = 1
        )
    }
}

/** Primary neon pill button with haptic feedback (supports sleek Aurora rainbow fill). */
@Composable
fun PrismNeonButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Color = LocalPrismAccent.current,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    rainbow: Boolean = LocalPrismRainbow.current
) {
    val haptic = LocalHapticFeedback.current
    if (rainbow && enabled) {
        Row(
            modifier = modifier
                .height(48.dp)
                .clip(ButtonShape)
                .background(PrismColors.AuroraRainbowBrush, ButtonShape)
                .clickable {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                }
                .padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = PrismColors.OnAccent, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = text,
                color = PrismColors.OnAccent,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    } else {
        Button(
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
            enabled = enabled,
            modifier = modifier.height(48.dp),
            shape = ButtonShape,
            colors = ButtonDefaults.buttonColors(
                containerColor = accent,
                contentColor = PrismColors.OnAccent,
                disabledContainerColor = PrismColors.Surface2,
                disabledContentColor = PrismColors.TextTertiary
            ),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 0.dp)
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = text,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** Sleek obsidian outlined/surface secondary button. */
@Composable
fun PrismSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    tint: Color = PrismColors.TextPrimary,
    borderColor: Color = PrismColors.BorderStrong,
    enabled: Boolean = true
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(46.dp),
        shape = ButtonShape,
        border = BorderStroke(1.dp, if (enabled) borderColor else PrismColors.BorderSubtle),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = PrismColors.Surface2.copy(alpha = 0.65f),
            contentColor = tint,
            disabledContentColor = PrismColors.TextTertiary
        ),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp)
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = text,
            fontWeight = FontWeight.Medium,
            fontSize = 13.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** Equal-width neon segmented pill control (zero animation-frame recomposition). */
@Composable
fun PrismSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    accent: Color = LocalPrismAccent.current,
    enabled: Boolean = true,
    rainbow: Boolean = LocalPrismRainbow.current
) {
    val haptic = LocalHapticFeedback.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(PrismColors.Surface2, SegmentContainerShape)
            .border(1.dp, PrismColors.BorderSubtle, SegmentContainerShape)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            val fg = if (selected) PrismColors.OnAccent else PrismColors.TextSecondary
            val itemBg = when {
                selected && rainbow -> Modifier.background(PrismColors.AuroraRainbowBrush, SegmentItemShape)
                selected -> Modifier.background(accent, SegmentItemShape)
                else -> Modifier
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(38.dp)
                    .then(itemBg)
                    .clickable(enabled = enabled) {
                        if (!selected) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelect(index)
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    color = if (enabled) fg else fg.copy(alpha = 0.45f),
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/** Horizontal scrollable neon chips row (instant state, zero animation recompositions). */
@Composable
fun PrismChipRow(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    accent: Color = LocalPrismAccent.current,
    rainbow: Boolean = LocalPrismRainbow.current
) {
    val haptic = LocalHapticFeedback.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        labels.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            if (selected && rainbow) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(PrismColors.AuroraRainbowBrush, CircleShape)
                        .clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelect(index)
                        }
                ) {
                    Text(
                        text = label,
                        color = PrismColors.OnAccent,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
            } else {
                Surface(
                    shape = CircleShape,
                    color = if (selected) accent else PrismColors.Surface2,
                    border = BorderStroke(1.dp, if (selected) accent else PrismColors.BorderSubtle),
                    modifier = Modifier.clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSelect(index)
                    }
                ) {
                    Text(
                        text = label,
                        color = if (selected) PrismColors.OnAccent else PrismColors.TextPrimary,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
            }
        }
    }
}

/**
 * Option 4 Accident-Proof, Ultra-Lightweight Single-Node Neon Slider:
 *  - NO tap-to-jump: accidental taps or scroll brushes anywhere on the track are 100% ignored.
 *  - THUMB-ONLY GRAB: must touch within ~34dp of the glowing thumb handle AND drag horizontally
 *    past touch slop to move the value; vertical drags pass straight to LazyColumn scrolling.
 *  - LOCK SUPPORT: when [locked] is true, both dragging and value-pill reset are disabled cleanly.
 *  - SINGLE pointerInput + drawBehind: minimal nodes, zero allocations during drag.
 */
@Composable
fun PrismNeonSlider(
    title: String,
    hint: String,
    value: Int,
    min: Int,
    max: Int,
    onValueChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    step: Int = 5,
    unit: String = "%",
    defaultValue: Int? = null,
    accent: Color = LocalPrismAccent.current,
    locked: Boolean = false,
    rainbow: Boolean = LocalPrismRainbow.current,
    format: ((Int) -> String)? = null
) {
    val haptic = LocalHapticFeedback.current
    val snapped = (min + (((value - min).toFloat() / step).roundToInt() * step)).coerceIn(min, max)
    val isDefault = defaultValue != null && snapped == defaultValue
    val valueText = format?.invoke(snapped) ?: "$snapped$unit"
    val fraction = if (max > min) ((snapped - min).toFloat() / (max - min).toFloat()).coerceIn(0f, 1f) else 0f
    val tickFraction = if (defaultValue != null && max > min) {
        ((defaultValue - min).toFloat() / (max - min).toFloat()).coerceIn(0f, 1f)
    } else -1f

    var isGrabbed by remember { mutableStateOf(false) }

    val latestSnapped by rememberUpdatedState(snapped)
    val latestFraction by rememberUpdatedState(fraction)
    val latestOnChange by rememberUpdatedState(onValueChange)
    val latestLocked by rememberUpdatedState(locked)

    val activeColor = if (locked) accent.copy(alpha = 0.42f) else accent

    Column(modifier = modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = if (locked) PrismColors.TextSecondary else PrismColors.TextPrimary
            )
            val canReset = !locked && defaultValue != null && !isDefault
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .background(if (isDefault || locked) PrismColors.Surface2 else accent.copy(alpha = 0.14f), CircleShape)
                    .border(
                        1.dp,
                        if (isDefault || locked) PrismColors.BorderSubtle else accent.copy(alpha = 0.45f),
                        CircleShape
                    )
                    .clickable(enabled = canReset) {
                        if (defaultValue != null) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onValueChange(defaultValue)
                        }
                    }
                    .padding(horizontal = 10.dp, vertical = 3.dp)
            ) {
                Text(
                    text = valueText,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = if (isDefault || locked) PrismColors.TextSecondary else accent
                )
                if (canReset) {
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "↺",
                        fontSize = 11.sp,
                        color = accent.copy(alpha = 0.8f)
                    )
                }
            }
        }

        // Single-node accident-proof thumb-only horizontal drag track
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(38.dp)
                .pointerInput(min, max, step) {
                    val padPx = 12.dp.toPx()
                    val grabRadiusPx = 34.dp.toPx()

                    fun emitForX(xPx: Float) {
                        val usable = (size.width - padPx * 2f).coerceAtLeast(1f)
                        val f = ((xPx - padPx) / usable).coerceIn(0f, 1f)
                        val raw = min + f * (max - min)
                        val next = (min + (((raw - min) / step).roundToInt() * step)).coerceIn(min, max)
                        if (next != latestSnapped) {
                            if (defaultValue != null && next == defaultValue) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            latestOnChange(next)
                        }
                    }

                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (latestLocked) return@awaitEachGesture

                        // Accident guard: only respond if finger lands on/near the thumb handle
                        val usableW = (size.width - padPx * 2f).coerceAtLeast(1f)
                        val thumbX = padPx + usableW * latestFraction
                        if (abs(down.position.x - thumbX) > grabRadiusPx) {
                            return@awaitEachGesture
                        }

                        // Wait for intentional horizontal drag (vertical scrolls pass cleanly through!)
                        val dragStart = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ ->
                            change.consume()
                        } ?: return@awaitEachGesture

                        isGrabbed = true
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        emitForX(dragStart.position.x)
                        try {
                            horizontalDrag(dragStart.id) { change ->
                                change.consume()
                                emitForX(change.position.x)
                            }
                        } finally {
                            isGrabbed = false
                        }
                    }
                }
                .drawBehind {
                    val pad = 12.dp.toPx()
                    val usableW = (size.width - pad * 2f).coerceAtLeast(1f)
                    val cy = size.height * 0.5f
                    val trackH = 4.dp.toPx()
                    val trackR = CornerRadius(trackH * 0.5f, trackH * 0.5f)
                    val thumbX = pad + usableW * fraction

                    // Inactive track
                    drawRoundRect(
                        color = PrismColors.Surface3,
                        topLeft = Offset(pad, cy - trackH * 0.5f),
                        size = Size(usableW, trackH),
                        cornerRadius = trackR
                    )
                    // Active neon track (Aurora rainbow gradient when rainbow mode is active)
                    if (thumbX > pad) {
                        if (rainbow) {
                            drawRoundRect(
                                brush = if (locked) PrismColors.AuroraRainbowLockedBrush else PrismColors.AuroraRainbowBrush,
                                topLeft = Offset(pad, cy - trackH * 0.5f),
                                size = Size(thumbX - pad, trackH),
                                cornerRadius = trackR
                            )
                        } else {
                            drawRoundRect(
                                color = activeColor,
                                topLeft = Offset(pad, cy - trackH * 0.5f),
                                size = Size(thumbX - pad, trackH),
                                cornerRadius = trackR
                            )
                        }
                    }
                    // Default tick mark
                    if (tickFraction >= 0f) {
                        val tx = pad + usableW * tickFraction
                        drawLine(
                            color = TickMarkColor,
                            start = Offset(tx, cy - 6.dp.toPx()),
                            end = Offset(tx, cy + 6.dp.toPx()),
                            strokeWidth = 1.5.dp.toPx()
                        )
                    }
                    val thumbColor = if (rainbow) {
                        if (locked) PrismColors.TextSecondary else PrismColors.TextPrimary
                    } else activeColor
                    // Soft neon thumb halo (expands when actively grabbed, hidden when locked)
                    if (!locked) {
                        drawCircle(
                            color = (if (rainbow) PrismColors.SystemViolet else accent).copy(alpha = if (isGrabbed) 0.36f else 0.24f),
                            radius = (if (isGrabbed) 16.dp else 12.dp).toPx(),
                            center = Offset(thumbX, cy)
                        )
                    }
                    // Crisp thumb core
                    drawCircle(
                        color = thumbColor,
                        radius = (if (isGrabbed) 8.5.dp else 7.dp).toPx(),
                        center = Offset(thumbX, cy)
                    )
                }
        )

        Text(
            text = hint,
            style = MaterialTheme.typography.bodySmall,
            color = PrismColors.TextSecondary
        )
    }
}

/** Clean setting toggle row with title, subtitle, and neon Material3 switch. */
@Composable
fun PrismToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    accent: Color = LocalPrismAccent.current
) {
    val haptic = LocalHapticFeedback.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onCheckedChange(!checked)
            }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(2.dp))
            Text(text = subtitle, style = MaterialTheme.typography.bodySmall)
        }
        Switch(
            checked = checked,
            onCheckedChange = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onCheckedChange(it)
            },
            colors = SwitchDefaults.colors(
                checkedThumbColor = PrismColors.OnAccent,
                checkedTrackColor = accent,
                uncheckedThumbColor = PrismColors.TextSecondary,
                uncheckedTrackColor = PrismColors.Surface2,
                uncheckedBorderColor = PrismColors.BorderStrong
            )
        )
    }
}

/** Glowing horizontal level meter using drawWithCache (zero per-frame Brush allocations). */
@Composable
fun PrismMeterBar(
    label: String,
    valueText: String,
    fraction: Float,
    color: Color,
    modifier: Modifier = Modifier,
    referenceFraction: Float? = null,
    height: Dp = 8.dp
) {
    Column(modifier = modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = label, style = MaterialTheme.typography.bodyMedium, color = PrismColors.TextPrimary)
            Text(
                text = valueText,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = color
            )
        }
        Spacer(Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(height)
                .clip(CircleShape)
                .background(PrismColors.Surface2, CircleShape)
                .drawWithCache {
                    val brush = Brush.horizontalGradient(listOf(color.copy(alpha = 0.65f), color))
                    val strokePx = 1.5.dp.toPx()
                    onDrawBehind {
                        val fillW = size.width * fraction.coerceIn(0f, 1f)
                        if (fillW > 0f) {
                            drawRect(
                                brush = brush,
                                size = size.copy(width = fillW.coerceAtLeast(size.height))
                            )
                        }
                        if (referenceFraction != null) {
                            val rx = size.width * referenceFraction.coerceIn(0f, 1f)
                            drawLine(
                                color = MeterRefColor,
                                start = Offset(rx, 0f),
                                end = Offset(rx, size.height),
                                strokeWidth = strokePx
                            )
                        }
                    }
                }
        )
    }
}
