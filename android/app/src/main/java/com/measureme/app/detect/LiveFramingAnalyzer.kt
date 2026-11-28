package com.measureme.app.detect

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import com.measureme.app.pipeline.FramingGuide
import com.measureme.app.pipeline.FramingState
import com.measureme.app.pipeline.MappedLandmark
import com.measureme.app.pipeline.WallPose

/**
 * Live framing feedback for the camera overlay.
 *
 * Runs the same bundled MediaPipe pose model as the still path, in IMAGE mode
 * on a downscaled analysis frame, and reports how much of the frame's height
 * the crown→feet span occupies. The circle is closed with [WallPose]: the
 * crown comes from the same face fit the measurement uses, so the overlay is
 * guiding the user toward the anchors the solve will actually read.
 *
 * A missing model, a failed frame, or a body the pose cannot anchor is not an
 * error state for the UI: it degrades to [FramingState.TOO_FAR], which asks
 * the user to step closer and try again.
 */
class LiveFramingAnalyzer(context: Context) {

    private val landmarker: PoseLandmarker? = try {
        PoseLandmarker.createFromOptions(
            context,
            PoseLandmarker.PoseLandmarkerOptions.builder()
                .setBaseOptions(
                    BaseOptions.builder().setModelAssetPath(MODEL_ASSET).build(),
                )
                .setRunningMode(RunningMode.IMAGE)
                .setNumPoses(1)
                .build(),
        )
    } catch (t: Throwable) {
        Log.e(TAG, "Live pose model unavailable, framing guidance degraded", t)
        null
    }

    /** Classify one upright, downscaled analysis frame. */
    fun analyze(bitmap: Bitmap): FramingState {
        val model = landmarker ?: return FramingState.TOO_FAR
        val detection = try {
            model.detect(BitmapImageBuilder(bitmap).build())
        } catch (t: Throwable) {
            Log.w(TAG, "Live pose frame failed", t)
            return FramingState.TOO_FAR
        }

        val poses = detection.landmarks()
        val best = poses.indices.maxByOrNull { poses[it].size }
            ?: return FramingState.TOO_FAR
        val landmarks = poses[best]
        if (landmarks.isEmpty()) return FramingState.TOO_FAR

        val width = bitmap.width.toFloat()
        val height = bitmap.height.toFloat()
        val mapped = ArrayList<MappedLandmark>(landmarks.size)
        for (index in landmarks.indices) {
            val name = PoseAnalyzer.MP_TO_LANDMARK[index] ?: continue
            val landmark = landmarks[index]
            mapped += MappedLandmark(
                name = name,
                x = landmark.x() * width,
                y = landmark.y() * height,
                z = landmark.z(),
                likelihood = likelihoodOf(landmark),
            )
        }

        val span = WallPose.measure(mapped, bitmap.width, bitmap.height)
        if (span != null) {
            return FramingGuide.evaluate(
                FramingGuide.fillFraction(span.crown.y, span.feet.y, bitmap.height),
            )
        }

        // No honest crown→feet anchor. If any landmark touches a frame edge the
        // body is cropped, the "too close" case, otherwise the visible span
        // is the best available fill estimate.
        val ys = mapped.map { it.y }
        if (ys.isEmpty()) return FramingState.TOO_FAR
        val minY = ys.min()
        val maxY = ys.max()
        if (minY < CROP_EDGE_FRACTION * height || maxY > (1f - CROP_EDGE_FRACTION) * height) {
            return FramingState.TOO_CLOSE
        }
        return FramingGuide.evaluate(
            FramingGuide.fillFraction(minY, maxY, bitmap.height),
        )
    }

    fun close() {
        landmarker?.close()
    }

    /** Mirror of PoseAnalyzer's visibility fallback: presence, then full trust. */
    private fun likelihoodOf(lm: NormalizedLandmark): Float {
        val visibility = lm.visibility().orElse(0f)
        if (visibility > 0f) return visibility
        val presence = lm.presence().orElse(0f)
        return if (presence > 0f) presence else 1f
    }

    private companion object {
        const val TAG = "CameraScreen"
        const val MODEL_ASSET = "pose_landmarker_full.task"

        /** Landmarks this close to an edge count as cropped. */
        const val CROP_EDGE_FRACTION = 0.03f
    }
}
