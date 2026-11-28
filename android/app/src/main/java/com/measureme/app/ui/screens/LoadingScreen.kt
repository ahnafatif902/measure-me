package com.measureme.app.ui.screens

import android.app.Activity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.measureme.app.ui.components.rememberReducedMotion
import com.measureme.app.ui.theme.Mm
import com.measureme.app.ui.theme.MmSpace
import com.measureme.app.ui.theme.MmType

/**
 * The moment between the shutter and the answer.
 *
 * A warm near-black field, a slow terracotta reticle, and one line of real
 * pipeline progress at a time. It is deliberately quiet: the camera has just
 * disappeared, so this screen has to feel like the app is thinking, not
 * loading a web page.
 */
@Composable
fun LoadingScreen(step: Int, modifier: Modifier = Modifier) {
    val reduced = rememberReducedMotion()
    var furthestStep by remember { mutableIntStateOf(stageIndex(step)) }
    LaunchedEffect(step) {
        furthestStep = maxOf(furthestStep, stageIndex(step))
    }

    DarkSystemBars()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Mm.Ink)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = MmSpace.Screen),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.weight(1f))

        Reticle()

        Spacer(Modifier.height(44.dp))

        Text(
            text = "Analyzing...",
            style = MmType.headline.copy(
                fontSize = 32.sp,
                lineHeight = 38.sp,
                color = Mm.Paper,
            ),
            textAlign = TextAlign.Center,
        )

        Spacer(Modifier.height(MmSpace.Gap))

        AnimatedContent(
            targetState = furthestStep,
            transitionSpec = {
                if (reduced) {
                    fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                } else {
                    fadeIn(tween(320)) togetherWith fadeOut(tween(220))
                }
            },
            label = "loadingStep",
        ) { index ->
            Text(
                text = LOADING_STEPS[index],
                style = MmType.body.copy(color = Mm.Paper.copy(alpha = 0.72f)),
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }

        Spacer(Modifier.weight(1f))

        Text(
            text = "Processed on your device.",
            style = MmType.caption.copy(color = Mm.Paper.copy(alpha = 0.42f)),
            textAlign = TextAlign.Center,
        )

        Spacer(Modifier.height(MmSpace.MD))
    }
}

/**
 * A crosshair, not a spinner. The ring breathes, a single halo drifts outward,
 * and the four ticks stay still so the centre feels anchored.
 */
@Composable
private fun Reticle(modifier: Modifier = Modifier) {
    val reduced = rememberReducedMotion()
    val transition = rememberInfiniteTransition(label = "reticle")
    val pulse by transition.animateFloat(
        initialValue = 0.97f,
        targetValue = 1.03f,
        animationSpec = infiniteRepeatable(
            animation = tween(1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "reticlePulse",
    )
    val halo by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(2400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "reticleHalo",
    )
    val scale = if (reduced) 1f else pulse
    val haloProgress = if (reduced) 0f else halo

    Canvas(modifier = modifier.size(220.dp)) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val ring = 56.dp.toPx()

        // A warm bloom under the linework so the reticle sits in the dark
        // instead of floating on top of it.
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Mm.Accent.copy(alpha = 0.20f), Color.Transparent),
                center = center,
                radius = size.minDimension * 0.5f,
            ),
            radius = size.minDimension * 0.5f,
            center = center,
        )

        if (haloProgress > 0f) {
            drawCircle(
                color = Mm.Accent.copy(alpha = (1f - haloProgress) * 0.32f),
                radius = ring * (1f + haloProgress * 0.9f),
                center = center,
                style = Stroke(width = 1.dp.toPx()),
            )
        }

        drawCircle(
            color = Mm.Accent.copy(alpha = 0.92f),
            radius = ring * scale,
            center = center,
            style = Stroke(width = 1.5.dp.toPx()),
        )

        val inner = ring * scale + 12.dp.toPx()
        val outer = inner + 16.dp.toPx()
        listOf(
            Offset(0f, -1f),
            Offset(0f, 1f),
            Offset(-1f, 0f),
            Offset(1f, 0f),
        ).forEach { direction ->
            drawLine(
                color = Mm.Accent.copy(alpha = 0.85f),
                start = center + direction * inner,
                end = center + direction * outer,
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }

        drawCircle(color = Mm.Paper, radius = 2.5.dp.toPx(), center = center)
    }
}

/** The loading field is dark, so the status and navigation icons flip to light
 *  while it is on screen and return to the app's light theme afterwards. */
@Composable
private fun DarkSystemBars() {
    val view = LocalView.current
    val activity = LocalContext.current as? Activity
    DisposableEffect(activity, view) {
        val window = activity?.window
        if (window == null) {
            onDispose { }
        } else {
            val controller = WindowCompat.getInsetsController(window, view)
            val previousStatus = controller.isAppearanceLightStatusBars
            val previousNavigation = controller.isAppearanceLightNavigationBars
            controller.isAppearanceLightStatusBars = false
            controller.isAppearanceLightNavigationBars = false
            onDispose {
                controller.isAppearanceLightStatusBars = previousStatus
                controller.isAppearanceLightNavigationBars = previousNavigation
            }
        }
    }
}

/**
 * The analyzer reports the number of completed stages (1..3); [LOADING_STEPS]
 * is 0-based and the entry at that index names the work now underway.
 */
private fun stageIndex(step: Int): Int = step.coerceIn(0, LOADING_STEPS.lastIndex)

private val LOADING_STEPS = listOf(
    "Reading your pose...",
    "Looking for the sheet...",
    "Calculating height...",
)
