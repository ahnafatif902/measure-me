package com.measureme.app.capture

import android.graphics.Bitmap
import android.util.Log
import com.measureme.app.pipeline.CameraIntrinsics
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.calib3d.Calib3d
import org.opencv.core.CvType
import org.opencv.core.Mat

/**
 * Phase 2 lens-warp correction.
 *
 * Wide-angle phone lenses stretch straight lines near the frame edge; a person
 * standing there gains a few percent of apparent height. Camera2 publishes the
 * factory Brown–Conrady coefficients, so the bitmap is pushed through OpenCV's
 * `undistort()` with the same K/D the sensor was calibrated with before
 * MediaPipe or the A4 detector ever sees it.
 *
 * Everything is best-effort: a device without calibration, a failed native
 * load, or an OpenCV exception returns null and the caller keeps the original
 * bitmap. A measurement is never blocked by the correction.
 */
class UndistortProcessor {

    private val openCvReady: Boolean by lazy {
        try {
            OpenCVLoader.initLocal()
        } catch (t: Throwable) {
            Log.e(TAG, "OpenCV unavailable; undistortion disabled", t)
            false
        }
    }

    /**
     * @return the corrected bitmap, or null when the caller should keep
     *   [bitmap] (no calibration, no distortion, native failure).
     */
    fun undistort(
        bitmap: Bitmap,
        intrinsics: CameraIntrinsics?,
        rotationDegrees: Int,
    ): Bitmap? {
        if (intrinsics == null || !intrinsics.hasDistortion || !openCvReady) return null
        val frame = intrinsics.forFrame(bitmap.width, bitmap.height, rotationDegrees) ?: return null

        var source: Mat? = null
        var corrected: Mat? = null
        var cameraMatrix: Mat? = null
        var distortion: Mat? = null
        var output: Bitmap? = null
        try {
            source = Mat()
            Utils.bitmapToMat(bitmap, source)

            cameraMatrix = Mat(3, 3, CvType.CV_64F).apply {
                put(
                    0, 0,
                    frame.fx, 0.0, frame.cx,
                    0.0, frame.fy, frame.cy,
                    0.0, 0.0, 1.0,
                )
            }
            distortion = Mat(1, 5, CvType.CV_64F).apply {
                put(0, 0, frame.k1, frame.k2, frame.p1, frame.p2, frame.k3)
            }
            corrected = Mat()
            Calib3d.undistort(source, corrected, cameraMatrix, distortion)
            output = Bitmap.createBitmap(corrected.cols(), corrected.rows(), Bitmap.Config.ARGB_8888)
            Utils.matToBitmap(corrected, output)
            Log.d(
                TAG,
                "undistorted ${bitmap.width}x${bitmap.height} rotation=$rotationDegrees " +
                    "fx=${frame.fx} fy=${frame.fy} cx=${frame.cx} cy=${frame.cy}",
            )
            return output
        } catch (t: Throwable) {
            Log.e(TAG, "undistort failed; keeping the original frame", t)
            output?.recycle()
            return null
        } finally {
            // Native memory is not managed by the Java GC.
            source?.release()
            corrected?.release()
            cameraMatrix?.release()
            distortion?.release()
        }
    }

    private companion object {
        const val TAG = "Undistort"
    }
}
