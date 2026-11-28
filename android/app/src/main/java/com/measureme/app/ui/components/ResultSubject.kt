package com.measureme.app.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Presentation-only crop registration for the result portrait.
 *
 * The measurement pipeline owns the number; this helper only finds the head
 * and heel in the already-captured still so the photo can be cropped to the
 * body for the hero composition. It never feeds anything back into the
 * measurement, CSV or ViewModel.
 *
 * Tier 1 is a plain crop: [crownY] − 2.5 % to [heelY] + 2 % of the person's
 * pixel span, clipped by the card. If the on-device pose pass cannot produce
 * honest anchors, the fallback crop trims only the outer 3 % of the frame, so
 * the screen still renders instead of waiting or failing.
 *
 * Derived bitmaps are held only by this composition and recycled on exit.
 */
@Composable
internal fun rememberSubjectPhoto(photo: Bitmap?): Bitmap? {
    val context = LocalContext.current
    val inPreview = LocalInspectionMode.current

    // The fallback is ready on the first frame: the portrait never pops in
    // from an empty card while the pose pass is still running.
    val fallback = remember(photo) {
        photo?.let { source ->
            runCatching { crop(source, fallbackBounds(source)) }.getOrNull()
        }
    }
    val derived = remember(photo) { mutableSetOf<Bitmap>() }
    var subject by remember(photo) { mutableStateOf(fallback) }

    LaunchedEffect(photo, inPreview) {
        val source = photo ?: return@LaunchedEffect
        fallback?.let(derived::add)
        if (inPreview || source.isRecycled) return@LaunchedEffect

        val bounds = withContext(Dispatchers.Default) {
            runCatching { detectBodyBounds(context, source) }.getOrNull()
        } ?: return@LaunchedEffect
        if (source.isRecycled) return@LaunchedEffect

        val better = withContext(Dispatchers.Default) {
            runCatching { crop(source, bounds) }.getOrNull()
        } ?: return@LaunchedEffect
        derived += better
        subject = better
    }

    DisposableEffect(photo) {
        onDispose {
            derived.forEach { bitmap ->
                if (!bitmap.isRecycled) bitmap.recycle()
            }
            derived.clear()
        }
    }
    return subject
}

private fun fallbackBounds(bitmap: Bitmap): Rect {
    val top = (bitmap.height * 0.03f).roundToInt()
    val bottom = (bitmap.height * 0.985f).roundToInt()
    return Rect(0, top, bitmap.width, bottom.coerceIn(top + 1, bitmap.height))
}

private fun crop(source: Bitmap, bounds: Rect): Bitmap {
    val left = bounds.left.coerceIn(0, source.width - 1)
    val top = bounds.top.coerceIn(0, source.height - 1)
    val right = bounds.right.coerceIn(left + 1, source.width)
    val bottom = bounds.bottom.coerceIn(top + 1, source.height)
    return Bitmap.createBitmap(source, left, top, right - left, bottom - top)
}

/**
 * Run the bundled pose model once, on a background thread, and turn the face
 * and foot landmarks into a vertical crop. Returns null on any failure; the
 * caller keeps the fallback.
 */
private fun detectBodyBounds(context: Context, bitmap: Bitmap): Rect? {
    val options = PoseLandmarker.PoseLandmarkerOptions.builder()
        .setBaseOptions(
            BaseOptions.builder()
                .setModelAssetPath("pose_landmarker_full.task")
                .build(),
        )
        .setRunningMode(RunningMode.IMAGE)
        .setNumPoses(1)
        .build()

    val landmarker = PoseLandmarker.createFromOptions(context.applicationContext, options)
    try {
        val image = BitmapImageBuilder(bitmap).build()
        val pose = landmarker.detect(image).landmarks().firstOrNull() ?: return null
        if (pose.size < 33) return null

        val w = bitmap.width.toFloat()
        val h = bitmap.height.toFloat()

        fun x(index: Int) = pose[index].x() * w
        fun y(index: Int) = pose[index].y() * h

        val eyeL = 2
        val eyeR = 5
        val eyeY = (y(eyeL) + y(eyeR)) / 2f
        val eyeSpacing = hypot(x(eyeL) - x(eyeR), y(eyeL) - y(eyeR))
        if (eyeSpacing < 1f) return null

        // Head height from the interpupillary distance (0.28 of head height),
        // then the canonical eye depth (0.47 of head height). This is the same
        // anchor the measurement uses; here it is only a crop line.
        val headPx = (eyeSpacing / 0.28f).coerceIn(h * 0.06f, h * 0.24f)
        var crown = eyeY - 0.47f * headPx
        val faceTop = listOf(0, 2, 5, 7, 8, 9, 10)
            .map { y(it) }
            .minOrNull()
        if (faceTop != null) {
            crown = minOf(crown, faceTop - 0.10f * headPx)
        }

        val ground = listOf(27, 28, 29, 30, 31, 32)
            .mapNotNull { index ->
                y(index).takeIf { it in 0f..h * 1.02f }
            }
            .maxOrNull()
            ?: listOf(25, 26)
                .mapNotNull { index -> y(index).takeIf { it in 0f..h * 1.02f } }
                .maxOrNull()
            ?: return null

        if (ground <= crown) return null
        val span = ground - crown
        if (span < h * 0.25f) return null

        val top = (crown - span * 0.025f).coerceIn(0f, h - 2f)
        val bottom = (ground + span * 0.02f).coerceIn(top + 1f, h)
        return Rect(0, top.roundToInt(), bitmap.width, bottom.roundToInt())
    } finally {
        landmarker.close()
    }
}
