package com.measureme.app.ui.screens

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.measureme.app.R
import com.measureme.app.ui.components.PrivacyLine
import com.measureme.app.ui.components.rememberReducedMotion
import com.measureme.app.ui.theme.Mm
import com.measureme.app.ui.theme.MmMotion
import com.measureme.app.ui.theme.MmShapes
import com.measureme.app.ui.theme.MmType

/**
 * StartScreen as one photograph read top to bottom: type on the paper at the
 * top, the sheet and phone in the middle, the action on the paper at the
 * bottom. The plate breathes slowly while the screen idles behind the scrims.
 */
@Composable
fun StartScreen(onStart: () -> Unit) {
    val reduced = rememberReducedMotion()

    // One loop drives both values; reduced motion pins the plate at rest.
    val breath = rememberInfiniteTransition(label = "startBreath")
    val scale = breath.animateFloat(
        initialValue = 1f,
        targetValue = 1.05f,
        animationSpec = infiniteRepeatable(
            animation = tween(7000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "breathScale",
    )
    val rise = breath.animateFloat(
        initialValue = 0f,
        targetValue = -15f,
        animationSpec = infiniteRepeatable(
            animation = tween(7000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "breathRise",
    )

    Box(Modifier.fillMaxSize().background(Mm.Surface)) {
        // 1. Full-bleed plate, centred: paper on the left, phone on the right.
        //    The breath is read in the draw phase, so it never recomposes.
        Image(
            painter = painterResource(id = R.drawable.hero_asset),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val s = if (reduced) 1f else scale.value
                    scaleX = s
                    scaleY = s
                    translationY = if (reduced) 0f else rise.value
                },
        )

        // 2. Paper under the type at the top and under the action at the
        //    bottom; the plate shows through the middle band.
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.55f)
                .drawBehind {
                    drawRect(Brush.verticalGradient(listOf(Mm.Surface, Color.Transparent)))
                },
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.42f)
                .drawBehind {
                    drawRect(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.55f to Mm.Surface.copy(alpha = 0.94f),
                            1f to Mm.Surface,
                        ),
                    )
                },
        )

        // 3. Type at the top, action at the bottom, on the 24 dp margin.
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(start = 24.dp, end = 24.dp, top = 28.dp, bottom = 32.dp),
        ) {
            Text(text = "MeasureMe", style = MmType.wordmark)

            Spacer(Modifier.height(48.dp))

            Text(
                text = "Measure yourself,\nhonestly.",
                style = MmType.headline.copy(fontSize = 48.sp, lineHeight = 52.sp),
            )

            Spacer(Modifier.height(16.dp))

            // Held narrow so the copy never reaches the phone's edge; paper
            // carries the type, the plate stays clear.
            Text(
                text = "Hold an A4 sheet, notebook, or wallet flat against your chest, stand tall, and we'll take it from there.",
                style = MmType.subtitle.copy(fontSize = 16.sp, lineHeight = 26.sp),
                color = Mm.Ink2,
                modifier = Modifier.fillMaxWidth(0.5f),
            )

            Spacer(Modifier.weight(1f))

            MeasureButton(
                label = "Measure now",
                onClick = onStart,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(14.dp))

            PrivacyLine(Modifier.fillMaxWidth())
        }
    }
}

// ---------------------------------------------------------------------------
// MeasureButton
// ---------------------------------------------------------------------------

/**
 * 56 dp accent button with a die-cut white inner edge. Press scales the whole
 * control to 0.97 on the house press spring, with a soft haptic tick.
 */
@Composable
private fun MeasureButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val reduced = rememberReducedMotion()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = if (reduced) snap() else MmMotion.Press,
        label = "measureButtonPress",
    )
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(pressed) {
        if (pressed) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    Box(
        modifier = modifier
            .height(56.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .shadow(
                14.dp,
                MmShapes.Button,
                clip = false,
                ambientColor = Mm.Accent.copy(alpha = 0.25f),
                spotColor = Mm.Accent.copy(alpha = 0.45f),
            )
            .clip(MmShapes.Button)
            .background(Mm.Accent)
            // Die-cut highlight: a white-to-transparent gradient border drawn
            // inside the clip.
            .border(
                1.dp,
                Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.28f), Color.Transparent)),
                MmShapes.Button,
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MmType.button.copy(
                fontSize = 17.sp,
                lineHeight = 22.sp,
                color = Mm.OnAccent,
            ),
            textAlign = TextAlign.Center,
        )
    }
}

/* fontWeight note: MmType.button is Inter 15/20 semibold; the 17/22 size bump
 * keeps it semibold via copy, and letterSpacing carries over from the token. */
