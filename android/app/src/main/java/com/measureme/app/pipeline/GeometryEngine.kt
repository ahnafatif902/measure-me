package com.measureme.app.pipeline

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import java.util.Locale

/**
 * Combines the metric pose estimate with a detected reference object's
 * pose-relative size. The object class is inferred from its estimated physical
 * short-edge width, then its standard width calibrates the pixel ratio.
 * Missing or unusable reference geometry retains the explicit 3D pose-only
 * fallback and its wider uncertainty margin.
 *
 * Phase 5: the pixel-ratio height is multiplied by a physics-based z-depth
 * parallax factor computed from MediaPipe's metric world landmarks ,
 * [DepthFactor.measure], so the model is no longer fitted to specific
 * bodies. When the Z data is unusable, the static 1.15 fallback applies.
 */
class GeometryEngine {

    /** Human-readable trace from the most recent solve. */
    var diagnostics: String = ""
        private set

    /**
     * Phase 2: the confidence-weighted blend of the A4 reference estimate and
     * the MediaPipe 3D pose estimate. Calibration margins are injected from
     * [WallCalibration] so the study still owns every number.
     */
    private val fusionEngine = StatisticalFusionEngine(
        conflictMarginCm = WallCalibration.current.fusionMarginWideCm,
        agreementBandCm = WallCalibration.current.fusionAgreementBandCm,
        tightMarginCm = WallCalibration.current.fusionMarginTightCm,
        moderateMarginCm = WallCalibration.current.fusionMarginModerateCm,
        a4OnlyMarginCm = WallCalibration.current.hybridMarginCm,
        poseOnlyMarginCm = WallCalibration.current.poseOnlyMarginCm,
    )

    data class Result(
        val heightCm: Double,
        val rawPoseHeightCm: Double,
        val referenceHeightCm: Double,
        val estimatedReferenceWidthCm: Double?,
        val autoClassifiedObject: String,
        /** Physical width used by the final reference ratio, or 0 for pose-only. */
        val finalWidthUsedCm: Double,
        val referenceObject: ReferenceObject?,
        val classificationMarginCm: Int,
        val errorMarginCm: Int,

        val formulaText: String,
        val personPx: Double,
        val sheetWidthPx: Double,
        val agreementWarning: Boolean,
        /** True when the two estimators differ by more than 10 cm. */
        val outlierConflict: Boolean = false,
        val fallbackUsed: Boolean = false,
        val armExtended: Boolean = false,
        /** Paper-curl tier measured from the detected sheet's aspect ratio. */
        val paperQuality: PaperQuality = PaperQuality.GOOD,
        val warning: String? = null,
    ) {
        /** Compatibility name retained for existing study exports and tests. */
        val a4HeightCm: Double get() = referenceHeightCm
    }

    /**
     * @param personPx Euclidean crown-to-feet span in the analyzed image.
     * @param sheetWidthPx detected reference short edge in pixels, or null on miss.
     * @param worldHeightM MediaPipe's metric crown-to-heel estimate.
     * @param userScaleFactor user-specific multiplier, or 1.0 when unset.
     */
    fun solve(
        personPx: Double,
        sheetWidthPx: Double?,
        qualityScore: Int,
        worldHeightM: Double?,
        proportionHeightCm: Double? = null,
        pitchAngleDeg: Double = 0.0,
        yawAngleDeg: Double = 0.0,
        /**
         * Physics parallax multiplier from the world landmarks' Z depths
         * (see [DepthFactor.measure]), already clamped to [DepthFactor.MIN]
         * ..[DepthFactor.MAX]. Null means the caller had no usable Z data
         * and the static [DepthFactor.FALLBACK] applies.
         */
        depthFactor: Double? = null,
        userScaleFactor: Double = 1.0,
        armExtended: Boolean = false,
        referenceWidthCm: Double = ReferenceObject.A4_SHEET.defaultWidthCm,
        referenceName: String = ReferenceObject.A4_SHEET.logName,
        autoDetectReference: Boolean = false,
        paperQuality: PaperQuality = PaperQuality.GOOD,
    ): Result {
        // A hard fail never reaches the math: the 21 cm ruler is meaningless
        // on a sheet curled this much, so the user gets the retake copy.
        if (paperQuality.blocksMeasurement) {
            throw MeasureMeException.WallCheckRejected(WallReject.PAPER_CURLED)
        }
        if (!autoDetectReference) {
            return solveLegacy(
                personPx = personPx,
                sheetWidthPx = sheetWidthPx,
                qualityScore = qualityScore,
                worldHeightM = worldHeightM,
                depthFactor = depthFactor,
                userScaleFactor = userScaleFactor,
                armExtended = armExtended,
                referenceWidthCm = referenceWidthCm,
                referenceName = referenceName,
                paperQuality = paperQuality,
            )
        }
        diagnostics = ""
        val calibration = WallCalibration.current
        // Phase 5: a Z value the caller computed is coerced into the same
        // physical window as the internally computed one, so a stray max can
        // never scale the reference beyond the clamp.
        val appliedDepthFactor = depthFactor
            ?.takeIf { it.isFinite() && it > 0.0 }
            ?.coerceIn(DepthFactor.MIN, DepthFactor.MAX)
            ?: DepthFactor.FALLBACK

        if (!personPx.isFinite() || personPx <= 1.0) {
            trace("rejected: unreadable pixel anchor person=$personPx")
            throw MeasureMeException.WallCheckRejected(WallReject.CORNERS_UNREADABLE)
        }
        val metricPoseHeightCm = worldHeightM
            ?.takeIf { it.isFinite() && it in MIN_WORLD_HEIGHT_M..MAX_WORLD_HEIGHT_M }
            ?.times(100.0)
            ?.takeIf { it in calibration.plausibleHeightMinCm..calibration.plausibleHeightMaxCm }
        val proportionPoseHeightCm = proportionHeightCm
            ?.takeIf { it.isFinite() && it in calibration.plausibleHeightMinCm..calibration.plausibleHeightMaxCm }
        val rawPoseHeightCm = metricPoseHeightCm ?: proportionPoseHeightCm
            ?: throw MeasureMeException.WallCheckRejected(WallReject.NO_POSE_SCALE)

        val correctedPersonPx = PerspectiveCorrection.correctPersonPx(
            personPx = personPx,
            pitchAngleDeg = pitchAngleDeg,
            yawAngleDeg = yawAngleDeg,
        )
        // Reference classification is anchored to the 3D metric height. If
        // that estimate is invalid, skip directly to the 2D fallback rather
        // than letting a rough head-proportion estimate masquerade as a
        // calibrated reference measurement.
        val classification = if (metricPoseHeightCm != null &&
            sheetWidthPx != null && sheetWidthPx.isFinite() && sheetWidthPx > 1.0
        ) {
            ReferenceObjectClassifier.classify(
                poseHeightCm = rawPoseHeightCm,
                personHeightPx = correctedPersonPx,
                objectWidthPx = sheetWidthPx,
            )
        } else {
            null
        }
        val hasReference = classification != null
        val classifiedWidthCm = classification?.reference?.defaultWidthCm
        // Phase 5 physics-based z-depth correction: the sheet's plane sits
        // z_chest from the camera, the feet's plane z_feet, so the pixel
        // ratio between the 21 cm sheet and the crown→feet span must be
        // scaled by z_feet / z_chest to read the body's true size (see
        // [DepthFactor.measure]). No body-shape fit remains.
        val referenceHeightCm = if (classification?.matchedStandard == true && classifiedWidthCm != null) {
            classifiedWidthCm * personPx / sheetWidthPx!! *
                appliedDepthFactor
        } else {
            0.0
        }
        // A nearest-standard label is not enough to trust the reference scale:
        // off-standard or ambiguous widths can shift the height badly (as on
        // the validation photos). Keep the label for diagnostics, but measure
        // with 3D pose unless the physical width matches a standard tolerance.
        val referenceUsable = classification?.matchedStandard == true &&
            referenceHeightCm.isFinite() &&
            referenceHeightCm in calibration.plausibleHeightMinCm..calibration.plausibleHeightMaxCm
        val fallbackUsed = !referenceUsable
        val safeReferenceHeightCm = if (fallbackUsed) 0.0 else referenceHeightCm

        val factor = if (userScaleFactor.isFinite() && userScaleFactor > 0.0) {
            userScaleFactor
        } else {
            trace("calibration: invalid factor $userScaleFactor, using 1.0")
            1.0
        }
        val usingTwoDimensionalFallback = metricPoseHeightCm == null
        // ---- Phase 2: probabilistic fusion ---------------------------------
        // Both estimators present → confidence-weighted mean (70/30). A gap
        // above 10 cm flags an OutlierConflict and falls back to the A4
        // estimate (the higher historical weight) with a ±15 cm margin.
        val fusion = fusionEngine.fuse(
            a4Cm = safeReferenceHeightCm,
            poseCm = rawPoseHeightCm,
            a4Usable = !fallbackUsed,
        )
        val heightCm = fusion.heightCm * factor
        val additionalMargin = classification?.additionalMarginCm ?: 0
        val finalReference = classification
            ?.takeIf { it.matchedStandard && !fallbackUsed }
            ?.reference
        val finalReferenceWidthCm = classifiedWidthCm?.takeIf { !fallbackUsed && classification?.matchedStandard == true }
        var margin = if (!fallbackUsed) {
            // Phase 2: the displayed margin is the estimator-agreement band.
            fusion.marginCm + additionalMargin
        } else if (usingTwoDimensionalFallback) {
            calibration.proportionOnlyMarginCm + additionalMargin
        } else {
            calibration.poseOnlyMarginCm + additionalMargin
        }
        val warningParts = buildList {
            if (fusion.outlierConflict) add(StatisticalFusionEngine.OUTLIER_CONFLICT_WARNING)
            paperQuality.warning?.let { add(it) }
            if (abs(pitchAngleDeg) > 15.0) add("Hold phone level for accuracy.")
            if (fallbackUsed && usingTwoDimensionalFallback) {
                add("Using 2D proportions only (7.5-head estimate); this is a rough estimate with a very wide margin.")
            } else if (fallbackUsed && classification?.autoClassifiedObject == "Ambiguous") {
                add("Ambiguous reference object. Estimated using 3D Pose.")
            } else if (fallbackUsed && hasReference) {
                add("Using 3D Pose only because the detected width did not match a usable standard.")
            } else if (fallbackUsed) {
                add("Using 3D Pose only because the reference could not be measured; wider margin applies.")
            } else if ((classification?.additionalMarginCm ?: 0) > 0) {
                add("Reference size is uncertain; the margin is wider.")
            }
        }
        val warning = warningParts.takeIf { it.isNotEmpty() }?.joinToString(" ")
        if (armExtended) {
            margin = max(margin, calibration.armParallaxMarginCm)
        }
        // A slightly bent sheet buys a 1.5× wider claim, never a different
        // height: the math still runs.
        margin = PaperCheck.widenedMargin(margin, paperQuality)

        val relativeGap = if (!fallbackUsed && rawPoseHeightCm > 0.0) {
            abs(safeReferenceHeightCm - rawPoseHeightCm) / rawPoseHeightCm
        } else {
            0.0
        }
        val disagreement = !fallbackUsed &&
            (fusion.disagreement || relativeGap > calibration.agreementMaxRelative)
        val quality = qualityScore.coerceIn(0, calibration.qualityCeiling)
        val referenceLabel = finalReference?.label ?: "Unknown reference"
        val formulaText = if (fallbackUsed) {
            if (usingTwoDimensionalFallback) {
                "2D 7.5-head estimate: ${heightCm.roundToInt()} cm, very wide margin"
            } else if (hasReference) {
                "3D pose only: ${heightCm.roundToInt()} cm, reference size uncertain"
            } else {
                "3D pose only: ${heightCm.roundToInt()} cm, reference not detected"
            }
        } else if (fusion.outlierConflict) {
            "A4+3D fusion (estimator conflict; A4 used): ${heightCm.roundToInt()} cm"
        } else if (fusion.disagreement) {
            "A4+3D fusion (estimator disagreement): ${heightCm.roundToInt()} cm"
        } else {
            "A4+3D fusion: ${"%.1f".format(Locale.US, safeReferenceHeightCm)} cm × " +
                "${"%.2f".format(Locale.US, StatisticalFusionEngine.WEIGHT_A4.toDouble())} + " +
                "3D pose ${"%.1f".format(Locale.US, rawPoseHeightCm)} cm × " +
                "${"%.2f".format(Locale.US, StatisticalFusionEngine.WEIGHT_3D_POSE.toDouble())} = " +
                "${heightCm.roundToInt()} cm"
        }

        trace("pose height (raw): $rawPoseHeightCm cm")
        trace("perspective: pitch=${"%.1f".format(Locale.US, pitchAngleDeg)}°, yaw=${"%.1f".format(Locale.US, yawAngleDeg)}°, correctedPersonPx=${"%.1f".format(Locale.US, correctedPersonPx)}")
        if (fallbackUsed) {
            trace(if (usingTwoDimensionalFallback) {
                "3D pose unavailable → 2D 7.5-head proportion fallback"
            } else {
                "reference unavailable or implausible → 3D pose fallback"
            })
        } else {
            trace(
                "auto-detected: $referenceLabel estimated=${"%.2f".format(Locale.US, classification!!.estimatedWidthCm)}cm " +
                    "standard=${"%.1f".format(Locale.US, finalReferenceWidthCm)}cm " +
                    "matched=${classification.matchedStandard}",
            )
            trace("reference height (depth factor ×%s): %s cm".format(
                Locale.US,
                "%.3f".format(Locale.US, appliedDepthFactor),
                safeReferenceHeightCm,
            ))
            trace(
                "fusion: A4 %.1f ×%.2f + 3D %.1f ×%.2f → %.1f cm (gap %.1f, margin ±%d, %s)".format(
                    Locale.US,
                    safeReferenceHeightCm,
                    StatisticalFusionEngine.WEIGHT_A4.toDouble(),
                    rawPoseHeightCm,
                    StatisticalFusionEngine.WEIGHT_3D_POSE.toDouble(),
                    fusion.heightCm,
                    abs(safeReferenceHeightCm - rawPoseHeightCm),
                    fusion.marginCm,
                    when {
                        fusion.outlierConflict -> "OUTLIER_CONFLICT"
                        fusion.disagreement -> "DISAGREEMENT"
                        else -> "agree"
                    },
                ),
            )
            trace("agreement: gap=${(relativeGap * 100).roundToInt()}% " +
                if (disagreement) "→ warn" else "→ ok")
        }
        trace("pose height (calibrated): $heightCm cm (factor ${"%.4f".format(Locale.US, factor)})")
        trace(
            "Reference: ${finalReference?.logName ?: "Unknown"}, " +
                "Width: ${"%.1f".format(Locale.US, finalReferenceWidthCm ?: 0.0)}cm, " +
                "personPx: ${personPx.roundToInt()}, " +
                "sheetPx: ${sheetWidthPx?.takeIf { it.isFinite() }?.roundToInt() ?: -1}, " +
                "finalHeight: ${"%.2f".format(Locale.US, heightCm)}cm",
        )
        trace("accepted: H=$heightCm cm, margin=±$margin cm, quality=$quality, paper=$paperQuality")

        return Result(
            heightCm = heightCm,
            rawPoseHeightCm = rawPoseHeightCm,
            referenceHeightCm = safeReferenceHeightCm,
            estimatedReferenceWidthCm = classification?.estimatedWidthCm,
            autoClassifiedObject = classification?.autoClassifiedObject ?: "Ambiguous",
            finalWidthUsedCm = finalReferenceWidthCm ?: 0.0,
            referenceObject = finalReference,
            classificationMarginCm = additionalMargin,
            errorMarginCm = margin,
            formulaText = formulaText,
            personPx = correctedPersonPx,
            sheetWidthPx = sheetWidthPx?.takeIf { it.isFinite() && it > 1.0 } ?: 0.0,
            agreementWarning = disagreement,
            outlierConflict = fusion.outlierConflict,
            fallbackUsed = fallbackUsed,
            armExtended = armExtended,
            paperQuality = paperQuality,
            warning = warning,
        )
    }

    private fun solveLegacy(
        personPx: Double,
        sheetWidthPx: Double?,
        qualityScore: Int,
        worldHeightM: Double?,
        depthFactor: Double? = null,
        userScaleFactor: Double,
        armExtended: Boolean,
        referenceWidthCm: Double,
        referenceName: String,
        paperQuality: PaperQuality,
    ): Result {
        diagnostics = ""
        val calibration = WallCalibration.current
        if (!personPx.isFinite() || personPx <= 1.0) {
            throw MeasureMeException.WallCheckRejected(WallReject.CORNERS_UNREADABLE)
        }
        val sheetUsable = sheetWidthPx != null && sheetWidthPx.isFinite() && sheetWidthPx > 1.0 &&
            referenceWidthCm.isFinite() && referenceWidthCm > 0.0
        var fallbackUsed = !sheetUsable
        var referenceHeightCm = 0.0
        var agreementWarning = false
        val legacyDepthFactor = depthFactor
            ?.takeIf { it.isFinite() && it > 0.0 }
            ?.coerceIn(DepthFactor.MIN, DepthFactor.MAX)
            ?: PARALLAX_CORRECTION_FACTOR
        if (sheetUsable) {
            // Phase 5: the explicit reference path applies the same z-depth
            // factor; static 1.15 when the caller had no usable Z data.
            referenceHeightCm = referenceWidthCm * personPx / sheetWidthPx!! *
                legacyDepthFactor
            if (!referenceHeightCm.isFinite() ||
                referenceHeightCm < calibration.plausibleHeightMinCm ||
                referenceHeightCm > calibration.plausibleHeightMaxCm
            ) {
                fallbackUsed = true
                referenceHeightCm = 0.0
            }
        }
        if (worldHeightM == null || !worldHeightM.isFinite() || worldHeightM <= 0.0) {
            throw MeasureMeException.WallCheckRejected(WallReject.NO_POSE_SCALE)
        }
        val rawPoseHeightCm = worldHeightM * 100.0
        if (rawPoseHeightCm < calibration.plausibleHeightMinCm ||
            rawPoseHeightCm > calibration.plausibleHeightMaxCm
        ) {
            throw MeasureMeException.WallCheckRejected(WallReject.NO_POSE_SCALE)
        }
        // Phase 2: the legacy path fuses the same way as the auto path.
        val fusion = fusionEngine.fuse(
            a4Cm = referenceHeightCm,
            poseCm = rawPoseHeightCm,
            a4Usable = !fallbackUsed,
        )
        var outlierConflict = false
        if (!fallbackUsed) {
            outlierConflict = fusion.outlierConflict
            agreementWarning = fusion.disagreement ||
                abs(referenceHeightCm - rawPoseHeightCm) / rawPoseHeightCm >
                calibration.agreementMaxRelative
        }
        val factor = if (userScaleFactor.isFinite() && userScaleFactor > 0.0) {
            userScaleFactor
        } else {
            trace("calibration: invalid factor $userScaleFactor, using 1.0")
            1.0
        }
        val heightCm = fusion.heightCm * factor
        var margin = if (fallbackUsed) calibration.poseOnlyMarginCm else fusion.marginCm
        if (armExtended) margin = max(margin, calibration.armParallaxMarginCm)
        margin = PaperCheck.widenedMargin(margin, paperQuality)
        val finalReference = if (fallbackUsed) null else ReferenceObject.A4_SHEET
        val finalReferenceWidth = if (fallbackUsed) 0.0 else referenceWidthCm
        val quality = qualityScore.coerceIn(0, calibration.qualityCeiling)
        trace("reference ratio: $referenceWidthCm · $personPx / ${sheetWidthPx ?: -1.0} × depth ${"%.3f".format(Locale.US, legacyDepthFactor)} = $referenceHeightCm cm (Reference: $referenceName)")
        trace("pose height (raw): $rawPoseHeightCm cm")
        trace("pose height (calibrated): $heightCm cm (factor ${"%.4f".format(Locale.US, factor)})")
        trace("agreement: ${if (agreementWarning) "warn" else "ok"}")
        if (fallbackUsed) {
            trace("reference unavailable or implausible → 3D pose fallback")
        }
        trace("Reference: ${finalReference?.logName ?: referenceName}, Width: ${"%.1f".format(Locale.US, finalReferenceWidth)}cm, personPx: ${personPx.roundToInt()}, sheetPx: ${if (fallbackUsed) -1 else sheetWidthPx!!.roundToInt()}, finalHeight: ${"%.2f".format(Locale.US, heightCm)}cm")
        trace("accepted: H=$heightCm cm, margin=±$margin cm, quality=$quality, paper=$paperQuality")
        return Result(
            heightCm = heightCm,
            rawPoseHeightCm = rawPoseHeightCm,
            referenceHeightCm = referenceHeightCm,
            estimatedReferenceWidthCm = null,
            autoClassifiedObject = if (fallbackUsed) "Ambiguous" else "A4",
            finalWidthUsedCm = finalReferenceWidth,
            referenceObject = finalReference,
            classificationMarginCm = 0,
            errorMarginCm = margin,
            formulaText = when {
                fallbackUsed -> "3D pose only"
                outlierConflict -> "A4+3D fusion (estimator conflict; A4 used)"
                else -> "A4+3D fusion estimate"
            },
            personPx = personPx,
            sheetWidthPx = if (fallbackUsed) 0.0 else sheetWidthPx!!,
            agreementWarning = agreementWarning,
            outlierConflict = outlierConflict,
            fallbackUsed = fallbackUsed,
            armExtended = armExtended,
            paperQuality = paperQuality,
            warning = when {
                outlierConflict -> StatisticalFusionEngine.OUTLIER_CONFLICT_WARNING
                else -> paperQuality.warning
            },
        )
    }

    private fun trace(line: String) {
        diagnostics += line + "\n"
    }

    companion object {
        const val MIN_WORLD_HEIGHT_M = 0.3
        const val MAX_WORLD_HEIGHT_M = 3.0

        /**
         * Static parallax fallback for when no reliable Z-depth data exists:
         * a sheet held flat against the body sits a little in front of it, so
         * the sheet projects larger and the ratio reads LOW, the field
         * photos' systemic 15–25 cm underestimation. ×1.15 restores the
         * reference-scale height in the absence of Z measurements:
         * A4_Height_cm = (21.0 · personPx / sheetPx) · 1.15.
         */
        const val PARALLAX_CORRECTION_FACTOR = 1.15
    }
}

/**
 * Phase 2 probabilistic fusion of the two independent height estimators.
 *
 * The A4 reference ratio and MediaPipe's metric 3D pose fail in different
 * ways: the sheet is precise when it is coplanar with the body and biased by
 * parallax when it is not; the pose model is stable but carries a
 * joint-compression bias on tall subjects. A fixed 70/30 confidence-weighted
 * mean keeps both signals instead of hard-switching between them.
 *
 * The provisional [WEIGHT_A4] / [WEIGHT_3D_POSE] pair is replaced by the
 * Stamford study's measured MAE values on Friday; every number that should
 * move lives here, not in the UI.
 *
 * Conflict policy: when the two estimates differ by more than
 * [CONFLICT_THRESHOLD_CM], the blend is no longer meaningful. The engine
 * flags an [Method.OUTLIER_CONFLICT], displays the A4 estimate (its higher
 * historical weight), widens the margin to [CONFLICT_MARGIN_CM] and returns
 * [OUTLIER_CONFLICT_WARNING] for the result screen.
 */
class StatisticalFusionEngine(
    private val weightA4: Double = WEIGHT_A4.toDouble(),
    private val weightPose: Double = WEIGHT_3D_POSE.toDouble(),
    private val conflictThresholdCm: Double = CONFLICT_THRESHOLD_CM,
    private val conflictMarginCm: Int = CONFLICT_MARGIN_CM,
    private val agreementBandCm: Double = 2.0,
    private val tightMarginCm: Int = MARGIN_TIGHT_CM,
    private val moderateMarginCm: Int = MARGIN_MODERATE_CM,
    private val a4OnlyMarginCm: Int = MARGIN_A4_ONLY_CM,
    private val poseOnlyMarginCm: Int = MARGIN_POSE_ONLY_CM,
) {

    /** Which rule produced the displayed estimate. */
    enum class Method {
        /** Both estimators agree within [CONFLICT_THRESHOLD_CM]. */
        WEIGHTED_MEAN,

        /** The estimators disagree by more than 10 cm; A4 wins. */
        OUTLIER_CONFLICT,

        /** Only the A4 reference survived its gate. */
        A4_ONLY,

        /** Only the 3D pose survived; the reference was unusable. */
        POSE_ONLY,

        /** Neither estimator produced a finite, positive height. */
        NONE,
    }

    data class Fusion(
        val heightCm: Double,
        val marginCm: Int,
        val method: Method,
        val gapCm: Double,
        /** The old boolean contract: true only on an outlier conflict. */
        val disagreement: Boolean,
        val outlierConflict: Boolean,
        val warning: String? = null,
    )

    /**
     * Blend the two estimates. [a4Cm] must be a real reference measurement;
     * passing [a4Usable] = false forces the pose-only path even when the
     * caller still has a diagnostic A4 number.
     */
    fun fuse(
        a4Cm: Double?,
        poseCm: Double?,
        a4Usable: Boolean = true,
    ): Fusion {
        val a4 = a4Cm?.takeIf { a4Usable && it.isFinite() && it > 0.0 }
        val pose = poseCm?.takeIf { it.isFinite() && it > 0.0 }

        if (a4 != null && pose != null) {
            val gap = abs(a4 - pose)
            if (gap > conflictThresholdCm) {
                return Fusion(
                    heightCm = a4,
                    marginCm = conflictMarginCm,
                    method = Method.OUTLIER_CONFLICT,
                    gapCm = gap,
                    disagreement = true,
                    outlierConflict = true,
                    warning = OUTLIER_CONFLICT_WARNING,
                )
            }
            val totalWeight = weightA4 + weightPose
            val blended = if (totalWeight.isFinite() && totalWeight > 0.0) {
                (a4 * weightA4 + pose * weightPose) / totalWeight
            } else {
                // A misconfigured weight pair must not erase both estimates.
                (a4 + pose) / 2.0
            }
            return Fusion(
                heightCm = blended,
                marginCm = if (gap <= agreementBandCm) tightMarginCm else moderateMarginCm,
                method = Method.WEIGHTED_MEAN,
                gapCm = gap,
                disagreement = false,
                outlierConflict = false,
            )
        }

        if (a4 != null) {
            return Fusion(
                heightCm = a4,
                marginCm = a4OnlyMarginCm,
                method = Method.A4_ONLY,
                gapCm = 0.0,
                disagreement = false,
                outlierConflict = false,
            )
        }
        if (pose != null) {
            return Fusion(
                heightCm = pose,
                marginCm = poseOnlyMarginCm,
                method = Method.POSE_ONLY,
                gapCm = 0.0,
                disagreement = false,
                outlierConflict = false,
            )
        }
        return Fusion(
            heightCm = Double.NaN,
            marginCm = poseOnlyMarginCm,
            method = Method.NONE,
            gapCm = 0.0,
            disagreement = false,
            outlierConflict = false,
        )
    }

    companion object {
        /**
         * Provisional confidence weights. The Stamford MAE study owns the
         * final values; these two constants are the only place to swap them.
         */
        const val WEIGHT_A4 = 0.70f
        const val WEIGHT_3D_POSE = 0.30f

        /** Above this |A4 − 3D pose| gap the blend is abandoned. */
        const val CONFLICT_THRESHOLD_CM = 10.0

        /** Displayed margin when the estimators conflict. */
        const val CONFLICT_MARGIN_CM = 15

        /** Margin when both estimators agree within [CONFLICT_THRESHOLD_CM]. */
        const val MARGIN_TIGHT_CM = 3
        const val MARGIN_MODERATE_CM = 8

        /** Margins when only one estimator survives its gate. */
        const val MARGIN_A4_ONLY_CM = 6
        const val MARGIN_POSE_ONLY_CM = 12

        /** Exact copy the result screen shows on an estimator conflict. */
        const val OUTLIER_CONFLICT_WARNING =
            "The paper check and the pose check disagree. Hold the paper flat and " +
                "take another photo."
    }
}

/**
 * Phase 5 physics-based z-depth parallax factor, measured from MediaPipe's
 * metric world landmarks instead of fitted on example bodies.
 *
 * The A4 sheet is held against the chest; the chest plane sits z_chest from
 * the camera while the feet's plane sits the (larger) z_feet, so a pixel
 * ratio anchored on the sheet reads the body LOW by z_feet / z_chest:
 *
 *     A4_Height_cm = (21.0 · personPx / sheetPx) · (z_feet / z_chest)
 *
 * MediaPipe's world landmarks are HIP-CENTRED, so their z values are the
 * person's internal depth offsets, not distances to the camera. The chest
 * and feet planes are therefore reconstructed in ABSOLUTE camera-axis
 * metres before the ratio is taken:
 *
 *     z_plane = d + z_landmark   (d = distance from camera to hip plane)
 *
 * d is itself derived physically, not assumed: the pixels-per-metre of two
 * body segments at different axis depths (e.g. the torso vs the shank) is
 * proportional to 1/(d + z_mid), so their ratio R solves d = (z2 − R·z1) /
 * (R − 1). Every input is a measurement; no body-shape fit remains.
 *
 * The factor is clamped to [MIN]..[MAX] to bound extreme poses, and the
 * static [FALLBACK] applies whenever the Z data is missing, zeroed, flat,
 * or yields no stable camera distance (see [MIN_SEPARATION_M]).
 */
object DepthFactor {
    /** Lower physical clamp: the sheet plane can only be at/beyond the feet. */
    const val MIN = 1.0

    /** Upper physical clamp against extreme poses. */
    const val MAX = 1.4

    /** Static multiplier when the Z data is unusable. */
    const val FALLBACK = 1.15

    /**
     * A chest→feet axis-depth separation below this (metres) means a level
     * camera (or noise): both body planes coincide and no parallax can be
     * measured; the static fallback applies instead.
     */
    const val MIN_SEPARATION_M = 0.05

    /** Sanity window for the reconstructed camera distance, metres. */
    const val MIN_CAMERA_DISTANCE_M = 0.4
    const val MAX_CAMERA_DISTANCE_M = 30.0

    /**
     * A segment pair whose mid-point axis depths are closer than this share
     * a plane too precisely for their px-per-metre ratio to locate the
     * camera; such pairs are skipped instead of amplifying noise.
     */
    const val MIN_SEGMENT_PAIR_SEPARATION_M = 0.10

    /**
     * The px-per-metre ratio R must differ from 1 by at least this for the
     * d = (z2 − R·z1)/(R − 1) solve to have a stable denominator.
     */
    const val MIN_RATIO_EXCESS = 0.02

    private val SHOULDERS = listOf(LandmarkName.LEFT_SHOULDER, LandmarkName.RIGHT_SHOULDER)
    private val HEELS = listOf(LandmarkName.LEFT_HEEL, LandmarkName.RIGHT_HEEL)
    private val HIPS = listOf(LandmarkName.LEFT_HIP, LandmarkName.RIGHT_HIP)
    private val KNEES = listOf(LandmarkName.LEFT_KNEE, LandmarkName.RIGHT_KNEE)

    /** z_chest, z_feet, the reconstructed camera distance and the factor. */
    data class Measurement(
        val zChestM: Double,
        val zFeetM: Double,
        /** Reconstructed distance from the camera to the hip plane, metres. */
        val cameraDistanceM: Double?,
        val factor: Double,
    )

    /**
     * Median Z of both shoulders as z_chest, median Z of both heels as
     * z_feet; the camera distance is reconstructed from segment pairs, then
     * factor = factorFor(d + z_chest, d + z_feet), clamped. Requires both
     * landmarks of each pair at [AppConstants.VIS_MIN] with finite Z, a
     * chest→heel separation of at least [MIN_SEPARATION_M], and at least
     * one stable segment pair; otherwise null (callers fall back to
     * [FALLBACK]).
     */
    fun measure(worldLandmarks: List<WorldLandmark>, mappedLandmarks: List<MappedLandmark>): Measurement? {
        val byNameW = worldLandmarks.associateBy { it.name }
            .filterValues { it.likelihood >= AppConstants.VIS_MIN && it.z.isFinite() }
        val byNameP = mappedLandmarks.associateBy { it.name }
            .filterValues { it.likelihood >= AppConstants.VIS_MIN && it.z.isFinite() }
        if (byNameW.isEmpty() || byNameP.isEmpty()) return null

        val zChest = medianZ(byNameW, SHOULDERS) ?: return null
        val zFeet = medianZ(byNameW, HEELS) ?: return null
        if (abs(zFeet - zChest) < MIN_SEPARATION_M) return null

        val cameraDistance = estimateCameraDistanceM(byNameW, byNameP) ?: return null

        val zChestAbs = cameraDistance + zChest
        val zFeetAbs = cameraDistance + zFeet
        return Measurement(
            zChestM = zChest,
            zFeetM = zFeet,
            cameraDistanceM = cameraDistance,
            factor = factorFor(zChestAbs, zFeetAbs),
        )
    }

    /**
     * The user's plane formula on ABSOLUTE camera-axis depths (metres):
     * a chest exactly at z_chest_abs while the feet's plane is z_feet_abs
     * farther away makes the sheet-anchored ratio read the body LOW by the
     * ratio of the two plane distances. Clamped to [MIN]..[MAX].
     */
    internal fun factorFor(zChestAbsM: Double, zFeetAbsM: Double): Double {
        if (!zChestAbsM.isFinite() || !zFeetAbsM.isFinite() || abs(zChestAbsM) < 1e-6) {
            return FALLBACK
        }
        val factor = abs(zFeetAbsM) / abs(zChestAbsM)
        if (!factor.isFinite()) return FALLBACK
        return factor.coerceIn(MIN, MAX)
    }

    /**
     * Reconstructs the distance from the camera to the hip plane (metres)
     * from how the pixels-per-metre of body segments at different axis
     * depths compare. Each candidate pair solves the 1/z perspective ratio;
     * the median of the stable solves is returned, or null when no pair is
     * usable. Every input is a measurement, no scale fit anywhere. When
     * the knees are not tracked no second clean plane exists and null is
     * returned rather than a biased estimate.
     */
    private fun estimateCameraDistanceM(
        byNameW: Map<LandmarkName, WorldLandmark>,
        byNameP: Map<LandmarkName, MappedLandmark>,
    ): Double? {
        val hasKnees = KNEES.all { byNameW.containsKey(it) } &&
            KNEES.all { byNameP.containsKey(it) }
        val segments = ArrayList<Segment>()
        addSegment(segments, byNameW, byNameP, SHOULDERS, HIPS)
        if (hasKnees) {
            addSegment(segments, byNameW, byNameP, HIPS, KNEES)
            addSegment(segments, byNameW, byNameP, KNEES, HEELS)
        }
        // The whole hip→heel span is deliberately NOT used as a fallback
        // shank: its endpoints straddle two depth planes, so its world
        // length includes the Δz its pixel projection drops. That biased
        // the recovered distance by several percent, worse than taking
        // no estimate at all. Without knees no second clean plane exists
        // and the caller falls back instead.
        if (segments.size < 2) return null

        val distances = ArrayList<Double>()
        for (i in segments.indices) {
            for (j in segments.indices) {
                if (i == j) continue
                val a = segments[i]
                val b = segments[j]
                // The nearer plane has the SMALLER axis depth and its
                // px-per-metre must come out larger; a measured ratio that
                // contradicts the assignment is noise, so the pair is
                // skipped rather than force-signed.
                val near = if (a.zMidM <= b.zMidM) a else b
                val far = if (a.zMidM <= b.zMidM) b else a
                if (far.zMidM - near.zMidM < MIN_SEGMENT_PAIR_SEPARATION_M) continue
                val ratio = near.pxPerM / far.pxPerM
                if (!ratio.isFinite() || abs(ratio - 1.0) < MIN_RATIO_EXCESS) continue
                // pxm ∝ 1/(d + zMid) ⇒ ratio = (d + zFar) / (d + zNear)
                val d = (far.zMidM - ratio * near.zMidM) / (ratio - 1.0)
                if (d.isFinite() && d in MIN_CAMERA_DISTANCE_M..MAX_CAMERA_DISTANCE_M) {
                    distances += d
                }
            }
        }
        if (distances.isEmpty()) return null
        distances.sort()
        return distances[distances.size / 2]
    }

    /** Median of the pair's Z values (two values → their mean). */
    private fun medianZ(
        byName: Map<LandmarkName, WorldLandmark>,
        names: List<LandmarkName>,
    ): Double? {
        if (names.any { byName[it] == null }) return null
        return medianOf(names.mapNotNull { byName[it]!!.z })
    }

    private fun medianOf(values: List<Double>): Double {
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) {
            sorted[mid]
        } else {
            (sorted[mid - 1] + sorted[mid]) / 2.0
        }
    }

    /** One body segment: its axis-depth midpoint and pixels-per-metre. */
    private data class Segment(val zMidM: Double, val pxPerM: Double)

    /** Midpoint world point of a landmark pair (mean of members), metres. */
    private fun worldPointOf(
        byName: Map<LandmarkName, WorldLandmark>,
        names: List<LandmarkName>,
    ): W3? {
        val points = names.mapNotNull { byName[it] }.map { W3(it.x, it.y, it.z) }
        if (points.isEmpty()) return null
        return W3(
            xM = points.sumOf { it.xM } / points.size,
            yM = points.sumOf { it.yM } / points.size,
            zM = points.sumOf { it.zM } / points.size,
        )
    }

    /** Midpoint pixel point of a landmark pair (mean of members). */
    private fun pixelPointOf(
        byName: Map<LandmarkName, MappedLandmark>,
        names: List<LandmarkName>,
    ): P2? {
        val points = names.mapNotNull { byName[it] }.map { P2(it.x.toDouble(), it.y.toDouble()) }
        if (points.isEmpty()) return null
        return P2(
            x = points.sumOf { it.x } / points.size,
            y = points.sumOf { it.y } / points.size,
        )
    }

    private fun addSegment(
        into: MutableList<Segment>,
        byNameW: Map<LandmarkName, WorldLandmark>,
        byNameP: Map<LandmarkName, MappedLandmark>,
        topNames: List<LandmarkName>,
        bottomNames: List<LandmarkName>,
    ) {
        val topW = worldPointOf(byNameW, topNames) ?: return
        val bottomW = worldPointOf(byNameW, bottomNames) ?: return
        val topP = pixelPointOf(byNameP, topNames) ?: return
        val bottomP = pixelPointOf(byNameP, bottomNames) ?: return
        val worldLen = topW.distanceM(bottomW)
        if (worldLen < 0.05) return // degenerate segment: shares a joint
        val pxPerM = topP.distanceTo(bottomP) / worldLen
        if (!pxPerM.isFinite() || pxPerM <= 0.0 || pxPerM > 10000.0) return
        into += Segment(
            zMidM = (topW.zM + bottomW.zM) / 2.0,
            pxPerM = pxPerM,
        )
    }

    /** Metric world-space point (hip-centred), metres. */
    private data class W3(val xM: Double, val yM: Double, val zM: Double) {
        fun distanceM(other: W3): Double = sqrt(
            (xM - other.xM) * (xM - other.xM) +
                (yM - other.yM) * (yM - other.yM) +
                (zM - other.zM) * (zM - other.zM),
        )
    }

    /** Image point in pixels. */
    private data class P2(val x: Double, val y: Double) {
        fun distanceTo(other: P2): Double = hypot(x - other.x, y - other.y)
    }
}

/** Pure perspective math used by the still-photo solver and its JVM tests. */
object PerspectiveCorrection {

    /** Projects the pixel stature onto the corrected vertical axis. */
    fun correctPersonPx(personPx: Double, pitchAngleDeg: Double, yawAngleDeg: Double): Double {
        if (!personPx.isFinite() || personPx <= 0.0) return personPx
        val pitch = pitchAngleDeg.takeIf { it.isFinite() } ?: 0.0
        val yaw = yawAngleDeg.takeIf { it.isFinite() } ?: 0.0
        val scale = kotlin.math.cos(Math.toRadians(pitch)) * kotlin.math.cos(Math.toRadians(yaw))
        return personPx * scale.coerceIn(0.0, 1.0)
    }

    /**
     * Estimates torso yaw from left/right shoulder-to-hip projected lengths.
     * A balanced pair implies a frontal pose; differential foreshortening
     * gives an approximate cosine term rather than a calibrated camera pose.
     */
    fun estimateTorsoYawDeg(landmarks: List<MappedLandmark>): Double {
        val byName = landmarks.associateBy { it.name }
        val leftShoulder = byName[LandmarkName.LEFT_SHOULDER] ?: return 0.0
        val leftHip = byName[LandmarkName.LEFT_HIP] ?: return 0.0
        val rightShoulder = byName[LandmarkName.RIGHT_SHOULDER] ?: return 0.0
        val rightHip = byName[LandmarkName.RIGHT_HIP] ?: return 0.0
        if (listOf(leftShoulder, leftHip, rightShoulder, rightHip).any {
                it.likelihood < AppConstants.VIS_MIN
            }
        ) return 0.0

        fun length(a: MappedLandmark, b: MappedLandmark): Double = kotlin.math.hypot(
            (a.x - b.x).toDouble(), (a.y - b.y).toDouble(),
        )
        val left = length(leftShoulder, leftHip)
        val right = length(rightShoulder, rightHip)
        val longer = max(left, right)
        if (longer <= 1.0) return 0.0
        val ratio = (min(left, right) / longer).coerceIn(0.0, 1.0)
        return Math.toDegrees(kotlin.math.acos(ratio))
    }
}

/** 2D-only estimate using the 7.5-head proportion and a typical 23 cm head. */
object TwoDimensionalHeight {
    const val HEADS_PER_STATURE = 7.5
    const val ASSUMED_HEAD_HEIGHT_CM = 23.0

    fun estimateCm(personPx: Double, headPx: Double): Double? {
        if (!personPx.isFinite() || personPx <= 1.0 || !headPx.isFinite() || headPx <= 1.0) {
            return null
        }
        val headCount = personPx / headPx
        if (!headCount.isFinite() || headCount !in 4.0..12.0) return null
        return headCount * ASSUMED_HEAD_HEIGHT_CM
    }
}
