package com.example.spectrum.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.spectrum.ui.theme.LocalPrismAccent
import com.example.spectrum.ui.theme.PrismColors

enum class PrismTab(val label: String, val icon: ImageVector) {
    STUDIO("Studio", Icons.Rounded.AutoAwesome),
    CUSTOMIZE("Customize", Icons.Rounded.Tune),
    LAB("Director", Icons.Rounded.GraphicEq),
    SYSTEM("System", Icons.Rounded.Shield)
}

/** Floating 4-button OLED neon pill navigation bar. */
@Composable
fun PrismFloatingBottomBar(
    selectedTab: PrismTab,
    onSelectTab: (PrismTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = LocalPrismAccent.current
    val haptic = LocalHapticFeedback.current
    val pillShape = RoundedCornerShape(28.dp)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(16.dp, pillShape, ambientColor = accent.copy(alpha = 0.25f), spotColor = accent.copy(alpha = 0.35f))
                .clip(pillShape)
                .background(Color(0xF00E0E17))
                .border(1.dp, PrismColors.BorderStrong.copy(alpha = 0.85f), pillShape)
                .padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PrismTab.entries.forEach { tab ->
                val selected = tab == selectedTab
                val itemBg by animateColorAsState(
                    targetValue = if (selected) accent.copy(alpha = 0.16f) else Color.Transparent,
                    animationSpec = tween(220),
                    label = "navBg"
                )
                val itemBorder by animateColorAsState(
                    targetValue = if (selected) accent.copy(alpha = 0.42f) else Color.Transparent,
                    animationSpec = tween(220),
                    label = "navBorder"
                )
                val contentColor by animateColorAsState(
                    targetValue = if (selected) accent else PrismColors.TextSecondary,
                    animationSpec = tween(220),
                    label = "navFg"
                )
                val itemShape = RoundedCornerShape(22.dp)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(itemShape)
                        .background(itemBg)
                        .border(1.dp, itemBorder, itemShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            if (!selected) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelectTab(tab)
                            }
                        }
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = tab.label,
                        tint = contentColor,
                        modifier = Modifier.size(21.dp)
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = tab.label,
                        color = contentColor,
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }
        }
    }
}
