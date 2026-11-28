package com.measureme.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.measureme.app.pipeline.Tilt
import com.measureme.app.ui.theme.Mm
import com.measureme.app.ui.theme.MmElevation
import com.measureme.app.ui.theme.MmMotion
import com.measureme.app.ui.theme.MmType
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** Pill-shaped chip: selected = accent border, never colour alone. Press scales to 0.97. */
@Composable
fun MmChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = if (rememberReducedMotion()) snap() else MmMotion.Press,
        label = "chipPress",
    )

    Box(
        modifier = modifier
            .height(44.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            )
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) Mm.Surface else Color.Transparent)
            .border(
                if (selected) 2.dp else 1.dp,
                if (selected) Mm.Accent else Mm.Line,
                RoundedCornerShape(16.dp),
            ),
    ) {
        Text(
            text = label,
            style = MmType.label.copy(
                color = if (selected) Mm.Accent else Mm.Ink2,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            ),
            textAlign = TextAlign.Center,
            modifier = Modifier.align(Alignment.Center),
        )
    }
}

/**
 * Level chip for the Horizon hint row: accent when the phone is within
 * ±3° on both axes, neutral ink otherwise. Never colour alone, the label
 * spells the state out too.
 */
@Composable
fun MmLevelIndicator(
    tilt: Tilt?,
    modifier: Modifier = Modifier,
) {
    val level = tilt != null && abs(tilt.pitchDeg) <= 3.0 && abs(tilt.rollDeg) <= 3.0
    val label = when {
        tilt == null -> "Level"
        level -> "Level"
        else -> "Tilt ${max(abs(tilt.pitchDeg), abs(tilt.rollDeg)).roundToInt()}°"
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Mm.Surface)
            .border(1.dp, if (level) Mm.Accent else Mm.Line, RoundedCornerShape(999.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            text = label,
            style = MmType.label.copy(color = if (level) Mm.Accent else Mm.Ink2),
        )
    }
}

/** ± stepper for camera height: 44 dp round −/+ targets, integer cm readout. */
@Composable
fun MmNumberStepper(
    value: Float,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    range: ClosedFloatingPointRange<Float> = 60f..220f,
    step: Float = 1f,
    unit: String = "cm",
) {
    Row(
        modifier = modifier.height(48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        StepperButton(symbol = "−", contentDescription = "Decrease", onClick = {
            onChange((value - step).coerceIn(range))
        })
        Text(
            text = "${value.roundToInt()} $unit",
            style = MmType.label.copy(color = Mm.Ink),
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f),
        )
        StepperButton(symbol = "+", contentDescription = "Increase", onClick = {
            onChange((value + step).coerceIn(range))
        })
    }
}

@Composable
private fun StepperButton(
    symbol: String,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .background(Mm.Surface)
            .border(1.dp, Mm.Line, androidx.compose.foundation.shape.CircleShape)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .semantics {
                this.contentDescription = contentDescription
                role = Role.Button
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(text = symbol, style = MmType.label.copy(color = Mm.Ink))
    }
}

/** 72 dp shutter, accent disc, inner white ring, press spring 0.97 + haptic. */
@Composable
fun MmShutterButton(
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String = "Take photo",
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.97f else 1f,
        animationSpec = if (rememberReducedMotion()) snap() else MmMotion.Press,
        label = "shutterPress",
    )

    Box(
        modifier = modifier
            .size(72.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .alpha(if (enabled) 1f else Mm.DisabledAlpha)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .background(Mm.Accent)
            .shadow(
                MmElevation.ButtonAccent, androidx.compose.foundation.shape.CircleShape,
                ambientColor = Mm.Accent.copy(alpha = 0.35f),
                spotColor = Mm.Accent.copy(alpha = 0.35f),
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick,
            )
            .semantics {
                this.contentDescription = contentDescription
                role = Role.Button
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(28.dp)
                .border(3.dp, Mm.OnAccent, androidx.compose.foundation.shape.CircleShape),
        )
    }
}
