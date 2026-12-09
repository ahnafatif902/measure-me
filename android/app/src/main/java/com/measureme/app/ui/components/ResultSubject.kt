package com.measureme.app.ui.components

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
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

/**
 * Where the body sits inside the captured frame, as 0..1 fractions of the
 * photo: the body axis [x], the crown and the soles. The result screen draws
 * its bracket and tape from these; they never feed anything back into the
 * measurement, the CSV or the ViewModel.
 */
internal data class SubjectAnchors(
    val x: Float = 0.5f,
    val crownY: Float = 0.10f,
    val feetY: Float = 0.90f,
)

/**
 * [SubjectAnchors] for [photo]: one on-device pose pass on a background
 * thread. The 10 %–90 % placeholder is ready on the first frame, so the screen
 * never waits on the model and still renders if it fails.
 */
@Composable
internal fun rememberSubjectAnchors(photo: Bitmap?): SubjectAnchors {
    val context = LocalContext.current
    val inPreview = LocalInspectionMode.current
    var anchors by remember(photo) { mutableStateOf(SubjectAnchors()) }

    LaunchedEffect(photo, inPreview) {
        val source = photo ?: return@LaunchedEffect
        if (inPreview || source.isRecycled) return@LaunchedEffect
        val detected = withContext(Dispatchers.Default) {
            runCatching { detectAnchors(context, source) }.getOrNull()
        }
        if (detected != null && !source.isRecycled) anchors = detected
    }
    return anchors
}

/**
 * Run the bundled pose model once and turn the face, hip and foot landmarks
 * into the crown, soles and body axis. Returns null on any failure; the caller
 * keeps the placeholder.
 */
private fun detectAnchors(context: Context, bitmap: Bitmap): SubjectAnchors? {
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
        // then the canonical eye depth (0.47 of head height). Same anchor the
        // measurement uses; here it only positions the bracket.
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
        if (ground - crown < h * 0.25f) return null

        val hipX = (x(23) + x(24)) / 2f
        return SubjectAnchors(
            x = (hipX / w).coerceIn(0.15f, 0.85f),
            crownY = (crown / h).coerceIn(0f, 1f),
            feetY = (ground / h).coerceIn(0f, 1f),
        )
    } finally {
        landmarker.close()
    }
}
