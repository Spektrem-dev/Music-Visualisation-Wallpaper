package com.example.spectrum.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.spectrum.ui.theme.LocalPrismAccent
import com.example.spectrum.ui.theme.PrismColors
import kotlin.math.roundToInt

/** Elevated OLED smoked-glass card with optional neon highlight border. */
@Composable
fun PrismCard(
    modifier: Modifier = Modifier,
    highlightColor: Color? = null,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(20.dp)
    val borderColor = highlightColor?.copy(alpha = 0.55f) ?: PrismColors.BorderSubtle
    val bgBrush = if (highlightColor != null) {
        Brush.verticalGradient(
            listOf(
                highlightColor.copy(alpha = 0.08f),
                PrismColors.Surface1
            )
        )
    } else {
        Brush.verticalGradient(listOf(PrismColors.Surface1, PrismColors.Surface1))
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bgBrush, shape)
            .border(1.dp, borderColor, shape)
            .padding(contentPadding),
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

/** Glowing neon status pill with optional live dot. */
@Composable
fun PrismStatusBadge(
    text: String,
    color: Color = LocalPrismAccent.current,
    showDot: Boolean = true,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(color.copy(alpha = 0.14f))
            .border(1.dp, color.copy(alpha = 0.45f), CircleShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showDot) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(color)
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = text.uppercase(),
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** Primary neon pill button with haptic feedback. */
@Composable
fun PrismNeonButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Color = LocalPrismAccent.current,
    icon: ImageVector? = null,
    enabled: Boolean = true
) {
    val haptic = LocalHapticFeedback.current
    Button(
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        enabled = enabled,
        modifier = modifier.height(48.dp),
        shape = RoundedCornerShape(14.dp),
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
        shape = RoundedCornerShape(14.dp),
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

/** Equal-width neon segmented pill control. */
@Composable
fun PrismSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    accent: Color = LocalPrismAccent.current,
    enabled: Boolean = true
) {
    val haptic = LocalHapticFeedback.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(PrismColors.Surface2)
            .border(1.dp, PrismColors.BorderSubtle, RoundedCornerShape(14.dp))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            val bg by animateColorAsState(
                targetValue = if (selected) accent else Color.Transparent,
                animationSpec = tween(200),
                label = "segBg"
            )
            val fg by animateColorAsState(
                targetValue = if (selected) PrismColors.OnAccent else PrismColors.TextSecondary,
                animationSpec = tween(200),
                label = "segFg"
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(38.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(bg)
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

/** Horizontal scrollable neon chips row. */
@Composable
fun PrismChipRow(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    accent: Color = LocalPrismAccent.current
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
            val bg by animateColorAsState(
                if (selected) accent else PrismColors.Surface2,
                tween(180),
                label = "chipBg"
            )
            val border by animateColorAsState(
                if (selected) accent else PrismColors.BorderSubtle,
                tween(180),
                label = "chipBorder"
            )
            val fg by animateColorAsState(
                if (selected) PrismColors.OnAccent else PrismColors.TextPrimary,
                tween(180),
                label = "chipFg"
            )
            Surface(
                shape = CircleShape,
                color = bg,
                border = BorderStroke(1.dp, border),
                modifier = Modifier.clickable {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onSelect(index)
                }
            ) {
                Text(
                    text = label,
                    color = fg,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
        }
    }
}

/**
 * Tactile neon slider with default-value tick mark, monospace value badge,
 * and tap-value-to-reset-to-default convenience.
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
    format: ((Int) -> String)? = null
) {
    val haptic = LocalHapticFeedback.current
    val snapped = (min + ((value - min).toFloat() / step).roundToInt() * step).coerceIn(min, max)
    val isDefault = defaultValue != null && snapped == defaultValue
    val valueText = format?.invoke(snapped) ?: "$snapped$unit"

    Column(modifier = modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = PrismColors.TextPrimary
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (isDefault) PrismColors.Surface2 else accent.copy(alpha = 0.14f))
                    .border(
                        1.dp,
                        if (isDefault) PrismColors.BorderSubtle else accent.copy(alpha = 0.45f),
                        CircleShape
                    )
                    .clickable(enabled = defaultValue != null && !isDefault) {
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
                    color = if (isDefault) PrismColors.TextSecondary else accent
                )
                if (defaultValue != null && !isDefault) {
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "↺",
                        fontSize = 11.sp,
                        color = accent.copy(alpha = 0.8f)
                    )
                }
            }
        }

        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (defaultValue != null && max > min) {
                val fraction = ((defaultValue - min).toFloat() / (max - min).toFloat()).coerceIn(0f, 1f)
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp)
                        .height(20.dp)
                ) {
                    val x = size.width * fraction
                    drawLine(
                        color = PrismColors.TextTertiary.copy(alpha = 0.7f),
                        start = Offset(x, size.height * 0.25f),
                        end = Offset(x, size.height * 0.75f),
                        strokeWidth = 2.dp.toPx()
                    )
                }
            }
            Slider(
                value = snapped.toFloat(),
                onValueChange = { raw ->
                    val next = (min + ((raw - min) / step).roundToInt() * step).coerceIn(min, max)
                    if (next != snapped) {
                        if (defaultValue != null && next == defaultValue) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        onValueChange(next)
                    }
                },
                valueRange = min.toFloat()..max.toFloat(),
                colors = SliderDefaults.colors(
                    thumbColor = accent,
                    activeTrackColor = accent,
                    inactiveTrackColor = PrismColors.Surface3
                ),
                modifier = Modifier.fillMaxWidth()
            )
        }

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

/** Glowing horizontal level meter with optional reference notch. */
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
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(height)
                .clip(CircleShape)
                .background(PrismColors.Surface2)
        ) {
            val fillW = size.width * fraction.coerceIn(0f, 1f)
            if (fillW > 0f) {
                drawRect(
                    brush = Brush.horizontalGradient(listOf(color.copy(alpha = 0.65f), color)),
                    size = size.copy(width = fillW.coerceAtLeast(size.height))
                )
            }
            if (referenceFraction != null) {
                val rx = size.width * referenceFraction.coerceIn(0f, 1f)
                drawLine(
                    color = PrismColors.TextPrimary.copy(alpha = 0.85f),
                    start = Offset(rx, 0f),
                    end = Offset(rx, size.height),
                    strokeWidth = 1.5.dp.toPx()
                )
            }
        }
    }
}
