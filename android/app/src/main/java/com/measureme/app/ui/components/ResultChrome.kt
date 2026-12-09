package com.measureme.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.measureme.app.ui.icons.MmIcons
import com.measureme.app.ui.theme.Mm
import com.measureme.app.ui.theme.MmMotion
import com.measureme.app.ui.theme.MmType

/*
 * Result-screen chrome: the paper card, the static scene, the pill button and
 * the small layout helper that lets a cut-out sit on top of the hero number
 * without pretending it is an interactive layer.
 */

/**
 * Place [amount] of the child's height underneath whatever follows it. The
 * child still draws at its measured size; only the parent's flow is reduced.
 * This is how the hero number and the portrait overlap without an offset hack.
 */
fun Modifier.overlapBy(amount: Dp): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val overlap = amount.roundToPx().coerceAtMost(placeable.height)
    layout(placeable.width, placeable.height - overlap) {
        placeable.placeRelative(0, 0)
    }
}

/**
 * The result surface: 28 dp corners, paper fill, one hairline and a wide,
 * low-opacity ink shadow. The shadow is the only elevation; there is no
 * decorative border stack.
 */
@Composable
fun PaperCard(
    modifier: Modifier = Modifier,
    corner: Dp = 28.dp,
    contentPadding: PaddingValues = PaddingValues(20.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(corner)
    Column(
        modifier = modifier
            .shadow(
                elevation = 24.dp,
                shape = shape,
                clip = false,
                ambientColor = Mm.Ink.copy(alpha = 0.12f),
                spotColor = Mm.Ink.copy(alpha = 0.12f),
            )
            .clip(shape)
            .background(Mm.Surface)
            .border(1.dp, Mm.Ink.copy(alpha = 0.08f), shape)
            .padding(contentPadding),
        content = content,
    )
}

/**
 * The house pill action. Filled is the one primary action; outlined is for
 * sheet-level actions. Press uses the shared spring; keyboard focus gets a
 * visible accent border rather than a colour-only cue.
 */
@Composable
fun PaperPillButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
    textStyle: TextStyle = MmType.button,
    minHeight: Dp = 48.dp,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()
    val reduced = rememberReducedMotion()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = if (reduced) snap() else MmMotion.Press,
        label = "pillPress",
    )
    val haptics = LocalHapticFeedback.current

    Row(
        modifier = modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .heightIn(min = minHeight)
            .clip(CircleShape)
            .background(if (filled) Mm.Accent else Mm.Surface)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = when {
                    focused -> Mm.Accent
                    filled -> Color.Transparent
                    else -> Mm.Line
                },
                shape = CircleShape,
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                },
            )
            .padding(horizontal = 22.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = textStyle.copy(
                color = if (filled) Mm.OnAccent else Mm.Ink,
            ),
        )
    }
}

/** A small paper pill that names a verdict without relying on colour alone. */
@Composable
fun VerdictPill(
    label: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .shadow(
                elevation = 12.dp,
                shape = CircleShape,
                clip = false,
                ambientColor = Mm.Ink.copy(alpha = 0.12f),
                spotColor = Mm.Ink.copy(alpha = 0.12f),
            )
            .clip(CircleShape)
            .background(Mm.Paper.copy(alpha = 0.92f))
            .border(1.dp, Mm.Ink.copy(alpha = 0.08f), CircleShape)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = MmIcons.Check,
            contentDescription = null,
            tint = Mm.Accent,
            modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(label, style = MmType.label.copy(color = Mm.Ink))
    }
}
