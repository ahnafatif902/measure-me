package com.measureme.app.pipeline

/**
 * Why a photo could not be measured. Each entry names the one thing the user
 * can change: the sheet, the framing, or the light. No internal jargon escapes
 * here, and nothing points at a code path.
 */
enum class WallReject(val userMessage: String, val headline: String? = null) {
    NO_SHEET(
        "We lost the paper. Hold the sheet flat against your chest so we can " +
            "see all four corners.",
        headline = "Couldn't see the sheet.",
    ),
    NOT_A4(
        "That doesn't look like A4. Hold the sheet flat against your chest and " +
            "take another.",
    ),
    CORNERS_UNREADABLE(
        "The sheet's edges are hard to read. Hold the phone level and point it " +
            "straight at the paper.",
    ),
    INCONSISTENT_PLANES(
        "The paper and your body aren't at the same distance. Press the sheet " +
            "flat against your chest and try again.",
    ),

    /** Paper check: the sheet's aspect ratio is outside the measurable band. */
    PAPER_CURLED(
        "The paper is curling, so the number wouldn't be honest. Press it flat " +
            "and take another.",
        headline = "The paper is curling.",
    ),

    /**
     * The sheet was usable but the pose model could not anchor a metric crown
     * to heel span. Since v4.1 the pose model is the measurement, so this is a
     * refusal rather than a reason to fall back on the sheet ratio.
     */
    NO_POSE_SCALE(
        "We can't see all of you. Step back until your head and both feet are " +
            "in frame, then try again.",
    ),
}

/**
 * Typed failures, so the UI can show a specific recovery tip instead of a crash
 * dialog. The detection and capture layers throw these and the ViewModel turns
 * them into screens. A failure never quietly becomes a number.
 */
sealed class MeasureMeException(message: String) : Exception(message) {

    /** The sheet gate rejected the photo. [rejection] carries the exact copy. */
    class WallCheckRejected(val rejection: WallReject) :
        MeasureMeException(rejection.userMessage)

    /** The detector itself could not run, usually a model or memory failure. */
    class DetectorUnavailable(cause: Throwable?) :
        MeasureMeException("The on-device model could not run: ${cause?.message ?: "unknown"}")

    /** The photo could not be decoded or read. */
    class ImageUnreadable(cause: Throwable?) :
        MeasureMeException("The image file is corrupted or unreadable: ${cause?.message ?: "unknown"}")
}
