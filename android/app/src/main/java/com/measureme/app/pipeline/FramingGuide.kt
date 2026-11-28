package com.measureme.app.pipeline

/**
 * Where the person currently sits against the framing rule.
 *
 * The rule: the head-to-feet span must fill 55–85 % of the vertical frame.
 * Below that the pixel anchors are too small to divide by, above it the body
 * is cropped. Both ends get a specific instruction so the shutter never locks
 * without telling the user what to change.
 */
enum class FramingState(val hint: String) {
    /** Below 55 %: the person is too small in the frame. */
    TOO_FAR("A little closer. Fill the frame."),

    /** 55–85 %: the sweet spot. */
    GOOD("Good. Hold still."),

    /** Above 85 %, or the head/feet are cropped: the body no longer fits. */
    TOO_CLOSE("Step back until your head and feet fit."),
}

/** The framing rule as pure math, shared by the camera overlay and its tests. */
object FramingGuide {

    const val MIN_FILL_FRACTION = 0.55
    const val MAX_FILL_FRACTION = 0.85

    /**
     * @param fillFraction head-to-feet span divided by the frame height.
     *   Non-finite values read as "no person", which asks for a closer frame.
     */
    fun evaluate(fillFraction: Double): FramingState = when {
        !fillFraction.isFinite() || fillFraction < MIN_FILL_FRACTION -> FramingState.TOO_FAR
        fillFraction > MAX_FILL_FRACTION -> FramingState.TOO_CLOSE
        else -> FramingState.GOOD
    }

    /** Convenience for pixel anchors: the vertical span over the frame height. */
    fun fillFraction(crownY: Float, feetY: Float, frameHeight: Int): Double {
        if (frameHeight <= 0) return 0.0
        return (feetY - crownY).toDouble() / frameHeight
    }
}
