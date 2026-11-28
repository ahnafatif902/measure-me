package com.measureme.app.pipeline

/**
 * The wall-check calibration surface.
 *
 * These numbers decide whether a photo is accepted and how wide the honest
 * interval is. They are deliberately NOT `const val`: the Kotlin compiler
 * inlines compile-time constants into every use site, which would leave the
 * tuned values scattered through the release bytecode. Keeping them as
 * instance fields gives R8 one holder to rename and obfuscate.
 *
 * The 30-person study owns these values (PRD v2 §11). Do not tune them in the
 * UI layer, and never log them in release builds.
 */
internal class WallCalibration private constructor() {

    // ---- Sheet acceptance -------------------------------------------------
    /** Long axis may lean this far from image-vertical before it is sideways. */
    @JvmField val portraitMaxTiltDeg: Double = 40.0

    /** The long edge pair must beat the short pair by at least this factor. */
    @JvmField val portraitLongMargin: Double = 1.05

    /** Portrait A4 long/short ratio window. Also acts as the pitch proxy. */
    @JvmField val portraitRatioMin: Double = 1.20
    @JvmField val portraitRatioMax: Double = 1.65

    /**
     * The 21 cm edge must fill at least this fraction of the frame width.
     * Relaxed 0.045 → 0.02 for low/mid-tier sensors: the gate now locks with
     * the sheet about half as wide in frame, so the user can stand further
     * back. The cost is real, the divisor is fewer pixels, so the honest
     * interval widens on those shots.
     */
    @JvmField val minSheetWidthFraction: Double = 0.02

    // ---- Live camera gate -------------------------------------------------
    /** |pitch| above this hard-blocks the shutter (degrees). */
    @JvmField val pitchBlockDeg: Double = 8.0

    /** Re-open only below this, so hand-wobble cannot flicker the shutter. */
    @JvmField val pitchExitDeg: Double = 7.0

    @JvmField val lockFrames: Int = 3
    @JvmField val unlockFrames: Int = 2

    // ---- Co-planarity rejection -------------------------------------------
    /**
     * Reject when the scale-free yaw/pitch estimate exceeds this (degrees).
     * The estimate comes from opposite-edge foreshortening, not from an area
     * model, so it does not punish a correctly framed sheet.
     */
    @JvmField val coplanarityMaxTiltDeg: Double = 15.0
    
    /** Reject if the sheet appears too large relative to the torso (fraction of frame). */
    @JvmField val maxSheetSizeFraction: Double = 0.25

    // ---- Phase 2 fusion (statistical two-estimator blend) -----------------

    /** Gap bands between the A4 reference height and the 3D pose height. */
    @JvmField val fusionAgreementBandCm: Double = 2.0
    @JvmField val fusionDisagreementBandCm: Double = 10.0

    /** Displayed margin per band: agree → ±3, near → ±8, disagree → ±15. */
    @JvmField val fusionMarginTightCm: Int = 3
    @JvmField val fusionMarginModerateCm: Int = 8
    @JvmField val fusionMarginWideCm: Int = 15

    // ---- Honest interval --------------------------------------------------
    // The A4 path's quality-widened 3.5 % margin (base fraction + cm floor) went
    // with the A4 path itself in v4.1: the displayed interval is now the fixed
    // [hybridMarginCm]. Photo quality is still scored and logged, but it no
    // longer moves the interval, only the pose model's accuracy claim does.

    /** Quality ceiling: the method never claims 98–100. */
    @JvmField val qualityCeiling: Int = 92

    // ---- Hybrid model (v4.1) ----------------------------------------------
    /**
     * The displayed interval for the pose-model height, in cm.
     *
     * PROVISIONAL, and, on the evidence, TOO TIGHT. The two field photos of
     * one 160.0 cm subject put the metric world landmarks 4.0 cm and 6.7 cm
     * below a tape measure. ±6 cm contains the first photo's error and does NOT
     * contain the second's, so it currently under-claims the uncertainty by
     * 0.7 cm. Left at the requested value pending the 30-person study (PRD
     * §11), which owns this number exactly as it owns the wall-gate values
     * above, and which should start from at least 7.
     */
    @JvmField val hybridMarginCm: Int = 6

    /**
     * The interval claimed when the A4 check could not run at all, the sheet
     * was not detected, its shape failed validation, or its ratio computed a
     * non-human height. The pose world landmark height stays the measurement;
     * only the honesty claim widens. Mirrors the paper-fallback policy
     * ("Estimated using 3D Pose only, wider margin"). Provisional, pending
     * the 30-person study (PRD §11), which owns this number.
     */
    @JvmField val poseOnlyMarginCm: Int = 12

    /** Wider interval when only a 2D head-proportion estimate remains. */
    @JvmField val proportionOnlyMarginCm: Int = 25

    /**
     * Parallax margin for the paper held out in front of the body on straight,
     * extended arms: the sheet projects larger than one flat against it, so
     * the coplanarity check is meaningless on those shots. Applied only when
     * the arm-extension detector flags the pose.
     */
    @JvmField val armParallaxMarginCm: Int = 15

    /**
     * Relative gap between the A4 ratio height and the pose-model height above
     * which the two are treated as disagreeing, i.e. the sheet is not in the
     * body's plane. Provisional too, and deliberately a WARNING rather than a
     * rejection: the pose model stays the measurement either way.
     *
     * On the two field photos the gaps were 16.4 % and 14.5 %, so the two
     * straddle this threshold. That is a reason to distrust the threshold, not
     * a reason to move it to fit them.
     */
    @JvmField val agreementMaxRelative: Double = 0.15

    // ---- Plausibility window ---------------------------------------------
    /**
     * A photo that computes outside this window is not usable. 100–250 cm is
     * the provisional band for today's device test; the 30-person study owns
     * the final numbers.
     */
    @JvmField val plausibleHeightMinCm: Double = 100.0
    @JvmField val plausibleHeightMaxCm: Double = 250.0

    // ---- Target policy ----------------------------------------------------
    @JvmField val targetMinCm: Int = 120
    @JvmField val targetMaxCm: Int = 235

    /** Default safety lead above a service cutoff, in cm. */
    @JvmField val defaultLeadCm: Double = 1.0

    companion object {
        /**
         * One instance, created at class load. Accessing a field through
         * [current] keeps the values out of inline sites while still letting
         * the JVM treat reads as cheap.
         */
        @JvmField
        val current = WallCalibration()
    }
}
