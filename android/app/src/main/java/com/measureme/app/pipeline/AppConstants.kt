package com.measureme.app.pipeline

/**
 * Non-calibration constants: the physical anchors of the face model, the
 * landmark gates, and image-pipeline limits.
 *
 * Everything that decides whether a wall photo is accepted, or how wide the
 * result interval is, lives in [WallCalibration] instead so R8 has one
 * obfuscated holder for the tuning surface.
 */
object AppConstants {

    // ---- Canonical facial proportions (fraction of head height, crown=0) ---
    // Used only to locate the crown from eyes + nose + mouth. MediaPipe has
    // no crown landmark; this fit is the pixel anchor for person height.
    const val FACE_DEPTH_EYES = 0.47
    const val FACE_DEPTH_NOSE = 0.72
    const val FACE_DEPTH_MOUTH = 0.84
    const val EAR_WIDTH_TO_HEAD_HEIGHT = 0.64
    const val EYE_SPACING_TO_HEAD_HEIGHT = 0.28

    // ---- Landmark gates ----------------------------------------------------
    const val VIS_MIN = 0.35f   // required for face samples
    const val VIS_LOW = 0.25f   // looser bar for feet (often partly occluded)

    // ---- Image pipeline ----------------------------------------------------
    /** Five consecutive frames: enough for a median, cheap enough for low-end phones. */
    const val BURST_SIZE = 5
    const val MAX_ANALYSIS_DIM = 1440  // downscale long edge before detection
    const val MIN_IMAGE_DIM = 480      // smaller than this is unusable
    const val BRIGHTNESS_MIN = 40.0    // mean luminance window for "well lit"
    const val BRIGHTNESS_MAX = 235.0
}
