package com.measureme.app.capture

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.util.Log
import com.measureme.app.pipeline.CameraIntrinsics
import java.util.Locale

/**
 * Reads the back camera's factory calibration once per camera session.
 *
 * Camera2 exposes the pinhole intrinsics as
 * `LENS_INTRINSIC_CALIBRATION` = [fx, fy, cx, cy, skew] and the Brown–Conrady
 * distortion as `LENS_DISTORTION` = [k1, k2, p1, p2, k3]. Both are optional:
 * a device that does not publish them returns null and the pipeline keeps the
 * original bitmap instead of inventing a calibration.
 */
object CameraIntrinsicsReader {

    private const val TAG = "CameraIntrinsics"

    /** The back camera, or the first camera when no back camera is listed. */
    fun read(context: Context): CameraIntrinsics? = try {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
        if (manager == null) {
            null
        } else {
            val ids = manager.cameraIdList
            val backId = ids.firstOrNull { id ->
                manager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.LENS_FACING) == CameraMetadata.LENS_FACING_BACK
            }
            val id = backId ?: ids.firstOrNull()
            if (id == null) {
                null
            } else {
                from(manager.getCameraCharacteristics(id))
            }
        }
    } catch (t: Throwable) {
        Log.w(TAG, "Camera characteristics unavailable; skipping undistortion", t)
        null
    }

    /** Pure mapping from Camera2 metadata to the pipeline's calibration. */
    fun from(characteristics: CameraCharacteristics): CameraIntrinsics? {
        val calibration = characteristics
            .get(CameraCharacteristics.LENS_INTRINSIC_CALIBRATION)
            ?: return null
        if (calibration.size < 4) return null
        if (calibration.take(4).any { !it.isFinite() }) return null

        val activeArray = characteristics
            .get(CameraCharacteristics.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE)
            ?: characteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
            ?: return null
        val width = activeArray.width()
        val height = activeArray.height()
        if (width <= 0 || height <= 0) return null

        // Calibration is in active-array coordinates; the array origin is
        // normally (0, 0) but older devices may crop it.
        val fx = calibration[0].toDouble()
        val fy = calibration[1].toDouble()
        val cx = calibration[2].toDouble() - activeArray.left
        val cy = calibration[3].toDouble() - activeArray.top
        if (fx <= 1.0 || fy <= 1.0) return null
        if (cx <= 0.0 || cy <= 0.0 || cx > width || cy > height) return null

        val distortion = characteristics.get(CameraCharacteristics.LENS_DISTORTION)
            ?.takeIf { it.size >= 5 }
            ?: FloatArray(5)
        if (distortion.take(5).any { !it.isFinite() }) return null

        val intrinsics = CameraIntrinsics(
            fx = fx,
            fy = fy,
            cx = cx,
            cy = cy,
            skew = calibration.getOrElse(4) { 0f }.toDouble(),
            k1 = distortion[0].toDouble(),
            k2 = distortion[1].toDouble(),
            p1 = distortion[2].toDouble(),
            p2 = distortion[3].toDouble(),
            k3 = distortion[4].toDouble(),
            referenceWidth = width,
            referenceHeight = height,
        )
        Log.i(
            TAG,
            String.format(
                Locale.US,
                "calibration %dx%d fx=%.1f fy=%.1f cx=%.1f cy=%.1f distortion=%b",
                width, height, fx, fy, cx, cy, intrinsics.hasDistortion,
            ),
        )
        return intrinsics
    }
}
