package com.measureme.app.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Shader
import android.graphics.Shader.TileMode
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.measureme.app.ui.components.PrivacyLine
import com.measureme.app.ui.components.rememberReducedMotion
import com.measureme.app.ui.theme.Mm
import com.measureme.app.ui.theme.MmMotion
import com.measureme.app.ui.theme.MmShapes
import com.measureme.app.ui.theme.MmType
import kotlin.random.Random

/**
 * StartScreen, the front door, layered like a paper collage: a static
 * [PaperScene] under a die-cut hero, the hero overlapping the headline, and
 * the primary action in a bottom bar that owns the bottom inset.
 */
@Composable
fun StartScreen(onStart: () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        // Drawn first, before any inset padding: the scene owns the full bleed.
        PaperScene()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
                    ),
                ),
        ) {
            Text(
                text = "MeasureMe",
                style = MmType.wordmark,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .wrapContentHeight(Alignment.CenterVertically),
            )

            // The hero overlaps the headline by a capped 16 dp at default font
            // scale, and not at all above fontScale 1.15.
            val fontScale = LocalDensity.current.fontScale
            val overlap = if (fontScale > 1.15f) 0.dp else 16.dp
            val heroH = (LocalConfiguration.current.screenHeightDp * 0.34f).dp
                .coerceIn(220.dp, 320.dp)

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // zIndex and no pointer handlers: taps fall through to what is
                // under the hero, and TalkBack skips straight to the headline.
                HeroCutout(
                    Modifier
                        .fillMaxWidth()
                        .height(heroH)
                        .zIndex(1f),
                )

                // pullUp slides the headline under the hero and reports the
                // reduced height, so the copy below continues to flow.
                Text(
                    text = "Measure yourself, honestly.",
                    style = MmType.headline,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.pullUp(overlap),
                )

                Spacer(Modifier.height(12.dp))

                // The supporting line tracks the phone width and the headline
                // above it, so it stays readable without crowding the hero on
                // narrow screens or looking undersized on large ones.
                val screenWidthDp = LocalConfiguration.current.screenWidthDp.toFloat()
                val subtitleSize = (
                    MmType.headline.fontSize.value *
                        (screenWidthDp / 393f) *
                        0.40f
                    ).coerceIn(14f, 17f).sp

                Text(
                    text = "Hold an A4 sheet, notebook, or wallet flat against your chest, stand tall, and we'll take it from there.",
                    style = MmType.subtitle.copy(
                        fontSize = subtitleSize,
                        lineHeight = subtitleSize * 1.45f,
                    ),
                    color = Mm.Ink2,
                    textAlign = TextAlign.Center,
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(
                            WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal,
                        ),
                    )
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MeasureButton(
                    label = "Measure now",
                    onClick = onStart,
                    modifier = Modifier.fillMaxWidth(),
                )
                PrivacyLine()
            }
        }
    }
}

/**
 * Slides content up by [by] and reports the reduced height to the parent, a
 * real layout change, not a negative margin or an offset hack, so content
 * after it keeps flowing correctly.
 */
private fun Modifier.pullUp(by: Dp): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val pull = by.roundToPx().coerceAtMost(placeable.height)
    layout(placeable.width, placeable.height - pull) {
        placeable.placeRelative(0, -pull)
    }
}

// ---------------------------------------------------------------------------
// PaperScene, the background as an active scene
// ---------------------------------------------------------------------------

/** The paper tooth: one fixed 128 px grain, ~5 % max alpha, tiled. */
private fun grainBitmap(size: Int = 128): Bitmap {
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val rnd = Random(7) // fixed seed: the same paper grain every session
    for (y in 0 until size) {
        for (x in 0 until size) {
            bmp.setPixel(x, y, android.graphics.Color.argb(rnd.nextInt(0, 14), 35, 31, 27))
        }
    }
    return bmp
}

/**
 * Static paper scene: warm paper fill, one accent light pool top-right, one
 * sand pool low-left, grain on top. No animation, no blur.
 */
@Composable
private fun PaperScene(modifier: Modifier = Modifier) {
    val grain = remember {
        ShaderBrush(BitmapShader(grainBitmap(), TileMode.REPEAT, TileMode.REPEAT))
    }
    Canvas(
        modifier = modifier
            .fillMaxSize()
            .clearAndSetSemantics {},
    ) {
        drawRect(Mm.Paper)

        val accentCentre = Offset(size.width * 0.95f, size.height * 0.18f)
        drawCircle(
            brush = Brush.radialGradient(
                listOf(Mm.Accent.copy(alpha = 0.14f), Color.Transparent),
                accentCentre,
                size.width * 0.75f,
            ),
            radius = size.width * 0.75f,
            center = accentCentre,
        )
        val sandCentre = Offset(size.width * 0.05f, size.height * 0.62f)
        drawCircle(
            brush = Brush.radialGradient(
                listOf(Mm.Sand.copy(alpha = 0.9f), Color.Transparent),
                sandCentre,
                size.width * 0.8f,
            ),
            radius = size.width * 0.8f,
            center = sandCentre,
        )

        drawRect(grain) // paper grain on top
    }
}

// ---------------------------------------------------------------------------
// HeroCutout, die-cut stickers, drawn in Compose only
// ---------------------------------------------------------------------------

/**
 * A die-cut sticker: a lighter surface rim (3 dp), then the fill, both
 * following [corner]. The shadow is painted by the graphics layer so the
 * cut-out reads as lifted off the page.
 */
@Composable
private fun Sticker(
    modifier: Modifier,
    corner: Dp,
    fill: Color,
    content: @Composable BoxScope.() -> Unit,
) {
    val shape = RoundedCornerShape(corner)
    Box(
        modifier
            .graphicsLayer {
                shadowElevation = 22.dp.toPx()
                this.shape = shape
                clip = false
                ambientShadowColor = Mm.Ink.copy(alpha = 0.28f)
                spotShadowColor = Mm.Ink.copy(alpha = 0.38f)
            }
            .background(Mm.Surface, shape)
            .padding(3.dp)
            .clip(shape)
            .background(fill),
        content = content,
    )
}

/**
 * The hero: an A4 sheet, a phone, and the measuring bar, the app's job
 * depicted as stickers. The A4 keeps its 1 : 1.414 aspect (140 × 198 dp).
 */
@Composable
private fun HeroCutout(modifier: Modifier = Modifier) {
    // clearAndSetSemantics: the collage is decoration; the headline and the
    // supporting copy carry the meaning for TalkBack.
    Box(
        modifier
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        // A4 sheet sticker, right side, tipped +7°.
        Sticker(
            Modifier
                .offset(x = 56.dp, y = 14.dp)
                .size(140.dp, 198.dp)
                .graphicsLayer { rotationZ = 7f },
            corner = 14.dp,
            fill = Mm.Surface,
        ) {
            // Three ink2 lines at 20 % alpha for "text".
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(0.62f)
                        .height(3.dp)
                        .background(Mm.Ink2.copy(alpha = 0.20f)),
                )
                Box(
                    Modifier
                        .fillMaxWidth(0.90f)
                        .height(3.dp)
                        .background(Mm.Ink2.copy(alpha = 0.20f)),
                )
                Box(
                    Modifier
                        .fillMaxWidth(0.62f)
                        .height(3.dp)
                        .background(Mm.Ink2.copy(alpha = 0.20f)),
                )
            }
        }

        // Phone sticker, left side, tipped -8°.
        Sticker(
            Modifier
                .offset(x = -64.dp)
                .size(124.dp, 252.dp)
                .graphicsLayer { rotationZ = -8f },
            corner = 26.dp,
            fill = Mm.Paper,
        ) {
            // Screen: speaker pill + home bar, ink2 at 30 % alpha.
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Box(
                    Modifier
                        .size(width = 18.dp, height = 3.dp)
                        .background(Mm.Ink2.copy(alpha = 0.30f)),
                )
                Box(
                    Modifier
                        .size(width = 18.dp, height = 3.dp)
                        .background(Mm.Ink2.copy(alpha = 0.30f)),
                )
            }
        }

        // Terracotta measuring bar with 14 dp end caps.
        Column(
            Modifier
                .offset(x = 138.dp)
                .height(220.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(width = 14.dp, height = 2.dp).background(Mm.Accent))
            Box(Modifier.width(2.dp).weight(1f).background(Mm.Accent))
            Box(Modifier.size(width = 14.dp, height = 2.dp).background(Mm.Accent))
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
