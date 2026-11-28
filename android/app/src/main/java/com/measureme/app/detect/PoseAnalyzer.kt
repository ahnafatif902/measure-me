package com.measureme.app.detect

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.components.containers.Landmark
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import com.measureme.app.BuildConfig
import com.measureme.app.UserCalibration
import com.measureme.app.capture.A4Detector
import com.measureme.app.capture.ImageCaptureModule
import com.measureme.app.pipeline.AppConstants
import com.measureme.app.pipeline.DepthFactor
import com.measureme.app.pipeline.GeometryEngine
import com.measureme.app.pipeline.LandmarkName
import com.measureme.app.pipeline.MappedLandmark
import com.measureme.app.pipeline.MeasureMeException
import com.measureme.app.pipeline.MedianFilter
import com.measureme.app.pipeline.PaperCheck
import com.measureme.app.pipeline.PaperQuality
import com.measureme.app.pipeline.ReferenceGeometry
import com.measureme.app.pipeline.ReferenceObject
import com.measureme.app.pipeline.WallPose
import com.measureme.app.pipeline.WallQuality
import com.measureme.app.pipeline.WallReject
import com.measureme.app.pipeline.WorldHeight
import com.measureme.app.pipeline.WorldHeightEstimate
import com.measureme.app.pipeline.WorldLandmark
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * PoseAnalyzer, the one measurement path in v4.
 *
 * 1. MediaPipe Pose Landmarker finds the person (IMAGE mode, bundled model,
 *    fully on-device).
 * 2. OpenCV finds the portrait A4 sheet on the wall and the strict gate either
 *    accepts it or returns a typed, friendly rejection.
 * 3. [WallPose] anchors the crown and the lowest ground-contact point in
 *    pixels, and [GeometryEngine] solves the A4 ratio
 *    H = 21 · personPx / sheetWidthPx as the COPLANARITY CHECK.
 * 4. MediaPipe's metric world landmarks are measured crown → heel in 3D.
 *    That metric 3D height is the DISPLAYED measurement (v4.1), scaled by
 *    the user's personal calibration factor (UserProfile 1.0 raw); the A4
 *    ratio is demoted to a coplanarity check, because a sheet held against
 *    the chest sits nearer the camera than the body's axis and the ratio then
 *    reads low (see [GeometryEngine]). Debug builds log a human-readable line
 *    plus a machine-readable study CSV line, both under the "HeightCalc" tag.
 *
 * v4.4 fallback policy: a failed A4 gate no longer rejects the photo. If the
 * sheet is not detected (watermark crossing it, white-on-white, bad light) or
 * its validation fails, the analyzer still measures from the pose world
 * landmarks, requests the wider pose-only margin, and sets the fallback flag
 * the result screen turns into the "Sheet not detected, 3D pose only"
 * warning. Only a missing or non-human pose height still refuses.
 */
class PoseAnalyzer(private val context: Context) {

    sealed interface Outcome {

        data class Success(
            /** Unrounded wall-check height in cm. */
            val estimatedHeightCm: Double,
            /** The raw pose span, before the user's calibration factor. */
            val rawPoseHeightCm: Double,
            /** The factor applied to [rawPoseHeightCm] (user calibration; 1.0 raw). */
            val userScaleFactor: Float,
            /** Crown → feet pixel length. */
            val personPx: Int,
            /** Detected reference short edge in pixels. */
            val sheetWidthPx: Int,
            /** The automatically classified reference, or null on pose-only fallback. */
            val referenceObject: ReferenceObject?,
            /** Estimated physical reference short-edge width in centimetres. */
            val estimatedReferenceWidthCm: Double?,
            /** Named standard band, or Ambiguous when no band was matched. */
            val autoClassifiedObject: String,
            /** Reference width actually used by the ratio, zero for pose-only. */
            val finalWidthUsedCm: Double,

            /** Fitted crown → chin length, diagnostics only. */
            val headPx: Int,
            /** 20..92 photo-quality score; widens the interval only. */
            val qualityScore: Int,
            val qualityLabel: String,
            val errorMarginCm: Int,
            /** True when the A4 check disagreed with the pose model. */
            val agreementWarning: Boolean,
            /** True when A4 and 3D pose differ by more than 10 cm. */
            val outlierConflict: Boolean = false,
            /** True when the reference gate failed and pose measured alone. */
            val fallbackUsed: Boolean,
            /** True when the sheet was held out on extended arms. */
            val armExtended: Boolean,
            val formulaText: String,
            /** Set when classification fell outside all standard tolerance bands. */
            val classificationMarginCm: Int,
            /** Paper-curl tier measured from the reference's aspect ratio. */
            val paperQuality: PaperQuality = PaperQuality.GOOD,
            /** Method/pose warning shown on the result card. */
            val warning: String? = null,
            /** Shutter-time device pitch, carried into the study CSV. */
            val pitchAngleDeg: Double = 0.0,
        ) : Outcome

        sealed interface Failure : Outcome {
            /** No person in the frame at all. */
            data object NoPerson : Failure

            /** A person, but not enough of one to measure. */
            data class Unmeasurable(val message: String) : Failure

            /** The wall gate rejected the photo; copy is final. */
            data class Rejected(val rejection: WallReject) : Failure
        }
    }

    private var landmarker: PoseLandmarker? = null
    private val lock = Mutex()
    private val engine = GeometryEngine()
    private val imageStats = ImageCaptureModule(context)
    private val a4 = A4Detector()

    /** One frame's anchors, before the burst is median-filtered and solved. */
    data class FrameSample(
        val personPx: Double,
        val headPx: Double,
        val sheetWidthPx: Double?,
        /** Per-frame paper tier, so a curled frame cannot out-vote flat ones. */
        val paperQuality: PaperQuality,
        val qualityScore: Int,
        val worldHeightM: Double?,
        val depthFactor: Double?,
        val worldContact: String?,
        val armExtended: Boolean,
        val yawAngleDeg: Double,
    )

    /** A single frame either contributes anchors or explains why it cannot. */
    sealed interface FrameOutcome {
        data class Success(val sample: FrameSample) : FrameOutcome
        data class Failed(val failure: Outcome.Failure) : FrameOutcome
    }

    /**
     * Analyse one photo end-to-end. Kept for gallery import and retries; the
     * camera burst path calls [analyzeFrame] per frame and [solveFrames] once.
     * [onStage] receives 1..3 as the real pipeline advances.
     */
    suspend fun analyze(
        bitmap: Bitmap,
        pitchAngleDeg: Double = 0.0,
        onStage: (Int) -> Unit = {},
    ): Outcome = when (
        val frame = analyzeFrame(bitmap, onPoseDone = { onStage(1) })
    ) {
        is FrameOutcome.Failed -> frame.failure
        is FrameOutcome.Success -> solveFrames(listOf(frame.sample), pitchAngleDeg, onStage)
    }

    /**
     * Measure one burst frame: pose, reference corners, anchors, quality and
     * depth. No engine solve happens here, so the five frames can be processed
     * sequentially and their anchors median-filtered before one final solve.
     */
    suspend fun analyzeFrame(
        bitmap: Bitmap,
        onPoseDone: () -> Unit = {},
    ): FrameOutcome = lock.withLock {
        withContext(Dispatchers.Default) {
            try {
                analyzeFrameLocked(bitmap, onPoseDone)
            } catch (c: CancellationException) {
                throw c
            } catch (e: MeasureMeException.WallCheckRejected) {
                FrameOutcome.Failed(Outcome.Failure.Rejected(e.rejection))
            } catch (t: Throwable) {
                Log.e(TAG, "Frame analysis failed", t)
                FrameOutcome.Failed(
                    Outcome.Failure.Unmeasurable(
                        "That photo didn't work. Try another one.",
                    ),
                )
            }
        }
    }

    private fun analyzeFrameLocked(
        bitmap: Bitmap,
        onPoseDone: () -> Unit,
    ): FrameOutcome {
            // ---- 1. Pose -----------------------------------------------------
            val detection = try {
                val mpImage = BitmapImageBuilder(bitmap).build()
                landmarker().detect(mpImage)
            } catch (t: Throwable) {
                Log.e("PipelineError", "Pose model failed to run on the decoded bitmap", t)
                return FrameOutcome.Failed(
                    Outcome.Failure.Unmeasurable(
                        "We couldn't read the pose in that photo. Try another one.",
                    ),
                )
            }

            // Biggest pose wins (a photo may contain several people). Keep
            // the normalized and world lists on the same pose index so the
            // two views of the person cannot drift apart.
            val poses = detection.landmarks()
            val worldPoses = detection.worldLandmarks()
            val bestPose = poses.indices.maxByOrNull { poses[it].size }
            if (bestPose == null || poses[bestPose].isEmpty()) {
                return FrameOutcome.Failed(Outcome.Failure.NoPerson)
            }
            val landmarks = poses[bestPose]
            val worldLandmarks = worldPoses.getOrNull(bestPose).orEmpty()

            val width = bitmap.width.toFloat()
            val height = bitmap.height.toFloat()
            val mapped = ArrayList<MappedLandmark>(landmarks.size)
            for (index in landmarks.indices) {
                val name = MP_TO_LANDMARK[index] ?: continue
                val landmark = landmarks[index]
                mapped += MappedLandmark(
                    name = name,
                    x = landmark.x() * width,
                    y = landmark.y() * height,
                    z = landmark.z(),
                    likelihood = likelihoodOf(landmark),
                )
            }

            val mappedWorld = ArrayList<WorldLandmark>(worldLandmarks.size)
            for (index in worldLandmarks.indices) {
                val name = MP_TO_LANDMARK[index] ?: continue
                val landmark = worldLandmarks[index]
                if (!landmark.x().isFinite() ||
                    !landmark.y().isFinite() ||
                    !landmark.z().isFinite()
                ) {
                    continue
                }
                mappedWorld += WorldLandmark(
                    name = name,
                    x = landmark.x().toDouble(),
                    y = landmark.y().toDouble(),
                    z = landmark.z().toDouble(),
                    likelihood = likelihoodOf(landmark),
                )
            }
            onPoseDone()

            // ---- Arm extension check ----------------------------------------
            // Holding the sheet away from the torso (extended arms) means the
            // sheet is not flat against the body. We no longer reject those
            // shots: the pose model measures them fine, but the coplanarity
            // check is meaningless, so the engine widens the margin for the
            // parallax (±15 cm) and the result screen warns the user.
            val armExtended = checkArmExtension(mapped) == false

            // ---- 2. The detected reference, for relative-size classification ----
            // Since the pose world landmarks ARE the measurement, an unusable
            // check degrades instead of rejecting: no detection at all (pure
            // white-on-white, a watermark across the sheet, bad light) and any
            // validated-shape failure both fall through to the 3D fallback and
            // never kill the measurement.
            if (!a4.available) {
                Log.e(
                    "PipelineError",
                    "Sheet detector unavailable, degrading to the 3D fallback",
                )
            }
            val sheet: com.measureme.app.pipeline.WallCheck.Ok? = try {
                a4.detect(bitmap)?.let { ReferenceGeometry.solveAutoReference(it) }
            } catch (e: MeasureMeException.WallCheckRejected) {
                Log.e(
                    "PipelineError",
                    "Reference gate failed (${e.rejection}), degrading to the 3D fallback",
                    e,
                )
                null
            }

            // ---- 2b. Soft/Hard paper check ---------------------------------
            // A slightly bent sheet still measures, under a 1.5× margin; a
            // curl outside 1.35–1.43 is refused here, before the solve, so
            // the result never reads a meaningless ratio as a height.
            val paperQuality = sheet?.let {
                PaperCheck.forDetectedSheet(it.longEdgePx / it.shortEdgePx)
            } ?: PaperQuality.GOOD
            if (paperQuality.blocksMeasurement) {
                return FrameOutcome.Failed(
                    Outcome.Failure.Rejected(WallReject.PAPER_CURLED),
                )
            }
            // The burst reports its stage once every frame has been solved.

            // ---- 3. Person anchors ------------------------------------------
            val byName = mapped.associateBy { it.name }
            val hasFace = byName[LandmarkName.NOSE] != null ||
                (byName[LandmarkName.LEFT_EYE] != null && byName[LandmarkName.RIGHT_EYE] != null)
            if (!hasFace) {
                return FrameOutcome.Failed(
                    Outcome.Failure.Unmeasurable(
                        "We can't see your face. Turn toward the camera and take another.",
                    ),
                )
            }
            val hasFeet = FOOT_NAMES.any { byName[it] != null }
            if (!hasFeet) {
                return FrameOutcome.Failed(
                    Outcome.Failure.Unmeasurable(
                        "Your feet are cut off. Step back until your whole body fits.",
                    ),
                )
            }

            val span = WallPose.measure(mapped, bitmap.width, bitmap.height)
                ?: return FrameOutcome.Failed(
                    Outcome.Failure.Unmeasurable(
                        "We can't see your whole body. Step back and try again.",
                    ),
                )

            // ---- 4. Scale and interval --------------------------------------
            val stats = imageStats.stats(bitmap)
            val quality = WallQuality.score(stats, span.personPx, span.visibility)
            // The pose model's metric 3D height is the measurement now, so it is
            // computed on every run, not only under developer tools.
            val world = WorldHeight.measure(mappedWorld)
            // Phase 5: the physics z-depth parallax factor, measured from
            // the world landmarks' Z (pure domain math, see DepthFactor).
            // Null falls back to the engine's static 1.15 multiplier.
            val depthMeasurement = DepthFactor.measure(mappedWorld, mapped)
            return FrameOutcome.Success(
                FrameSample(
                    personPx = span.personPx,
                    headPx = span.headPx.toDouble(),
                    sheetWidthPx = sheet?.shortEdgePx,
                    paperQuality = paperQuality,
                    qualityScore = quality,
                    worldHeightM = world?.heightM,
                    depthFactor = depthMeasurement?.factor,
                    worldContact = world?.contactName?.name,
                    armExtended = armExtended,
                    yawAngleDeg = com.measureme.app.pipeline.PerspectiveCorrection
                        .estimateTorsoYawDeg(mapped),
                ),
            )
    }

    /**
     * Median-filter the burst's anchors, then solve once.
     *
     * The median is the point of the five-frame burst: a single bad frame (a
     * blink, a shadow, one false sheet corner) cannot move the middle value,
     * while averaging would let it pull the answer. [personPx] and
     * [FrameSample.sheetWidthPx] are filtered independently, so a frame that
     * found the person but missed the paper still contributes its pose span.
     */
    fun solveFrames(
        samples: List<FrameSample>,
        pitchAngleDeg: Double = 0.0,
        onStage: (Int) -> Unit = {},
    ): Outcome {
        if (samples.isEmpty()) return Outcome.Failure.NoPerson
        onStage(2)

        val personPx = MedianFilter.of(samples.map { it.personPx })
            ?: return Outcome.Failure.Unmeasurable(
                "We can't see your whole body. Step back and try again.",
            )
        val headPx = MedianFilter.of(samples.map { it.headPx }) ?: (personPx / 7.5)
        val sheetPx = MedianFilter.of(samples.mapNotNull { it.sheetWidthPx })
        val quality = MedianFilter.ofInt(samples.map { it.qualityScore }) ?: 0
        // The burst's paper tier is the tier most frames agreed on.
        val paperQuality = samples
            .groupingBy { it.paperQuality }
            .eachCount()
            .maxByOrNull { it.value }
            ?.key
            ?: PaperQuality.GOOD
        val worldHeightM = MedianFilter.of(samples.mapNotNull { it.worldHeightM })
        val depthFactor = MedianFilter.of(samples.mapNotNull { it.depthFactor })
        val yawAngleDeg = MedianFilter.of(samples.map { it.yawAngleDeg }) ?: 0.0
        val armExtended = samples.count { it.armExtended } * 2 > samples.size
        val contactName = samples.firstNotNullOfOrNull { it.worldContact }
        val scaleFactor = UserCalibration.scaleFactor(context)

        val solution = try {
            engine.solve(
                personPx = personPx,
                sheetWidthPx = sheetPx,
                qualityScore = quality,
                worldHeightM = worldHeightM,
                proportionHeightCm = com.measureme.app.pipeline.TwoDimensionalHeight.estimateCm(
                    personPx = personPx,
                    headPx = headPx,
                ),
                pitchAngleDeg = pitchAngleDeg,
                yawAngleDeg = yawAngleDeg,
                depthFactor = depthFactor,
                userScaleFactor = scaleFactor.toDouble(),
                armExtended = armExtended,
                autoDetectReference = true,
                paperQuality = paperQuality,
            )
        } catch (e: MeasureMeException.WallCheckRejected) {
            return Outcome.Failure.Rejected(e.rejection)
        }
        onStage(3)

        // Developer tools + the Friday collection: the raw anchors the
        // validation study needs, every value from one run, in one place.
        if (BuildConfig.DEBUG) {
            val studySubjectId = UserCalibration.subjectId(context)
            // Fixed study CSV order, one line per measurement:
            // Subject_ID, Raw_PoseHeight_cm, Calibrated_PoseHeight_cm,
            // ReferenceRatioHeight_cm, App_Estimated_Height_cm, Margin_cm,
            // Agreement_Warning, FallbackUsed, Auto_Classified_Object,
            // Estimated_Object_Width_cm, Reference_Width_Used_cm, PitchAngle
            Log.d(
                TAG,
                "studycsv,%s,%.4f,%.4f,%.4f,%d,%d,%b,%b,%s,%.4f,%.1f,%.2f".format(
                    Locale.US,
                    studySubjectId,
                    solution.rawPoseHeightCm,
                    solution.heightCm,
                    // -1.0 marks a photo measured on the 3D fallback, where
                    // the reference ratio was not used for the result.
                    if (solution.fallbackUsed) -1.0 else solution.a4HeightCm,
                    solution.heightCm.roundToInt(),
                    solution.errorMarginCm,
                    solution.agreementWarning,
                    solution.fallbackUsed,
                    solution.autoClassifiedObject,
                    solution.estimatedReferenceWidthCm ?: -1.0,
                    solution.finalWidthUsedCm,
                    pitchAngleDeg,
                ),
            )
            val depthText = depthFactor?.let {
                "%.3f (median of %d frames)".format(Locale.US, it, samples.size)
            } ?: "fallback 1.150"
            Log.d(
                TAG,
                "frames: ${samples.size}, " +
                    "PersonPx: ${solution.personPx.roundToInt()}, " +
                    "ObjectPx: ${solution.sheetWidthPx.roundToInt()}, " +
                    "Auto_Classified_Object: ${solution.autoClassifiedObject}, " +
                    "Estimated_Object_Width_cm: ${solution.estimatedReferenceWidthCm ?: -1.0}, " +
                    "Final_Width_Used_cm: ${solution.finalWidthUsedCm}, " +
                    "PoseHeight: ${solution.rawPoseHeightCm}, " +
                    "RawA4: ${"%.2f".format(Locale.US, if (solution.sheetWidthPx > 1.0) solution.finalWidthUsedCm * solution.personPx / solution.sheetWidthPx else -1.0)}cm, " +
                    "DepthFactor: $depthText, " +
                    "FinalHeight: ${"%.2f".format(Locale.US, solution.heightCm)}cm, " +
                    "Margin: ${solution.errorMarginCm}, " +
                    "FallbackUsed: ${solution.fallbackUsed}, " +
                    "OutlierConflict: ${solution.outlierConflict}, " +
                    "PitchAngle: ${"%.1f".format(Locale.US, pitchAngleDeg)}°, " +
                    "YawAngle: ${"%.1f".format(Locale.US, yawAngleDeg)}°, " +
                    "contact: $contactName, " +
                    "warning: ${solution.warning ?: "none"}",
            )
        }

        return Outcome.Success(
            estimatedHeightCm = solution.heightCm,
            rawPoseHeightCm = solution.rawPoseHeightCm,
            userScaleFactor = scaleFactor,
            personPx = solution.personPx.roundToInt(),
            sheetWidthPx = solution.sheetWidthPx.roundToInt(),
            referenceObject = solution.referenceObject,
            estimatedReferenceWidthCm = solution.estimatedReferenceWidthCm,
            autoClassifiedObject = solution.autoClassifiedObject,
            finalWidthUsedCm = solution.finalWidthUsedCm,
            headPx = headPx.roundToInt(),
            qualityScore = quality,
            qualityLabel = qualityLabel(quality),
            errorMarginCm = solution.errorMarginCm,
            agreementWarning = solution.agreementWarning,
            outlierConflict = solution.outlierConflict,
            fallbackUsed = solution.fallbackUsed,
            armExtended = solution.armExtended,
            paperQuality = solution.paperQuality,
            formulaText = solution.formulaText,
            classificationMarginCm = solution.classificationMarginCm,
            warning = solution.warning,
            pitchAngleDeg = pitchAngleDeg,
        )
    }

    /**
     * Create the pose model ahead of the shutter tap. The camera calls this as
     * soon as the viewfinder binds, so the first burst frame does not pay the
     * model-load cold start. Idempotent: later calls reuse the instance.
     */
    suspend fun warmUp(): Unit = withContext(Dispatchers.Default) {
        try {
            landmarker()
        } catch (t: Throwable) {
            // A warm-up failure is not fatal: the real analysis retries the
            // lazy creation and reports the error through its own path.
            Log.e("PipelineError", "Pose model warm-up failed", t)
        }
    }

    /** Lazily create the landmarker so app start-up stays instant. */
    private fun landmarker(): PoseLandmarker = landmarker ?: synchronized(this) {
        landmarker ?: PoseLandmarker.createFromOptions(
            context,
            PoseLandmarker.PoseLandmarkerOptions.builder()
                .setBaseOptions(
                    BaseOptions.builder()
                        .setModelAssetPath(MODEL_ASSET)
                        .build(),
                )
                .setRunningMode(RunningMode.IMAGE)
                .setNumPoses(1)
                .build(),
        ).also { landmarker = it }
    }

    fun close() {
        landmarker?.close()
        landmarker = null
    }

    /**
     * Reject when either arm is extended away from the torso, the sheet is
     * being held out in front of the body instead of flat against it.
     *
     * An arm counts as extended when the shoulder→wrist distance is more than
     * [ARM_EXTENSION_RATIO] × the shoulder→elbow distance, meaning the forearm
     * is stretched out rather than bent at the elbow against the body.
     * Returns null (no rejection) when either arm's landmarks are missing or
     * not visible enough to judge.
     */
    private fun checkArmExtension(mapped: List<MappedLandmark>): Boolean? {
        val byName = mapped.associateBy { it.name }
        val armTriples = listOf(
            Triple(
                LandmarkName.LEFT_SHOULDER,
                LandmarkName.LEFT_ELBOW,
                LandmarkName.LEFT_WRIST,
            ),
            Triple(
                LandmarkName.RIGHT_SHOULDER,
                LandmarkName.RIGHT_ELBOW,
                LandmarkName.RIGHT_WRIST,
            ),
        )
        for ((shoulder, elbow, wrist) in armTriples) {
            val s = byName[shoulder] ?: return null
            val e = byName[elbow] ?: return null
            val w = byName[wrist] ?: return null
            if (s.likelihood < AppConstants.VIS_MIN ||
                e.likelihood < AppConstants.VIS_MIN ||
                w.likelihood < AppConstants.VIS_MIN
            ) {
                return null
            }
            val shoulderToElbow = hypot(
                (e.x - s.x).toDouble(), (e.y - s.y).toDouble(),
            )
            val shoulderToWrist = hypot(
                (w.x - s.x).toDouble(), (w.y - s.y).toDouble(),
            )
            if (shoulderToElbow > 1.0 &&
                shoulderToWrist / shoulderToElbow > ARM_EXTENSION_RATIO
            ) {
                return false // arm extended → reject
            }
        }
        return true // no extended arms detected → accept
    }

    private fun qualityLabel(score: Int): String = when {
        score >= 80 -> "Clean shot"
        score >= 60 -> "Usable shot"
        score >= 40 -> "Rough shot"
        else -> "Low quality"
    }

    /**
     * MediaPipe does not always populate visibility in IMAGE mode; fall back
     * to presence, and to full confidence when neither is reported.
     */
    private fun likelihoodOf(lm: NormalizedLandmark): Float =
        likelihoodOf(lm.visibility().orElse(0f), lm.presence().orElse(0f))

    private fun likelihoodOf(lm: Landmark): Float =
        likelihoodOf(lm.visibility().orElse(0f), lm.presence().orElse(0f))

    private fun likelihoodOf(visibility: Float, presence: Float): Float {
        if (visibility > 0f) return visibility
        if (presence > 0f) return presence
        return 1f
    }

    /**
     * The MVP calibration probe. One line, exactly the fields needed to see
     * whether MediaPipe's built-in metric scale agrees with the A4 ruler.
     */
    private fun logHeightCalibration(world: WorldHeightEstimate?, a4HeightCm: Double) {
        if (!BuildConfig.DEBUG) return

        val calibration = world?.let { WorldHeight.calibrate(it.heightM, a4HeightCm) }
        if (calibration == null) {
            Log.d(
                TAG,
                (
                    "WorldLandmark Height: unavailable, A4 Ratio Height: " +
                        "%.3f m, Correction Factor: n/a"
                    ).format(
                    Locale.US,
                    a4HeightCm / 100.0,
                ),
            )
            return
        }

        Log.d(
            TAG,
            (
                "WorldLandmark Height: %.3f m, A4 Ratio Height: %.3f m, " +
                    "Correction Factor: %.3f"
                ).format(
                Locale.US,
                calibration.worldHeightM,
                calibration.a4HeightM,
                calibration.correctionFactor,
            ),
        )
    }

    internal companion object {
        const val MODEL_ASSET = "pose_landmarker_full.task"

        /** Logcat filter for the world-landmark calibration probe. */
        const val TAG = "HeightCalc"

        val FOOT_NAMES = listOf(
            LandmarkName.LEFT_ANKLE, LandmarkName.RIGHT_ANKLE,
            LandmarkName.LEFT_HEEL, LandmarkName.RIGHT_HEEL,
            LandmarkName.LEFT_FOOT_INDEX, LandmarkName.RIGHT_FOOT_INDEX,
            // The knee is the last honest ground landmark when the shoes are
            // cropped out of frame: WorldHeight measures from it with an
            // anatomical sole offset, so a missing foot must not fail the run.
            LandmarkName.LEFT_KNEE, LandmarkName.RIGHT_KNEE,
        )

        /** Above this shoulder→wrist / shoulder→elbow ratio, the arm is extended. */
        private const val ARM_EXTENSION_RATIO = 1.45

        /** MediaPipe index → the repo's landmark name (same topology). */
        val MP_TO_LANDMARK: Map<Int, LandmarkName> = mapOf(
            0 to LandmarkName.NOSE,
            2 to LandmarkName.LEFT_EYE,
            5 to LandmarkName.RIGHT_EYE,
            7 to LandmarkName.LEFT_EAR,
            8 to LandmarkName.RIGHT_EAR,
            9 to LandmarkName.LEFT_MOUTH,
            10 to LandmarkName.RIGHT_MOUTH,
            11 to LandmarkName.LEFT_SHOULDER,
            12 to LandmarkName.RIGHT_SHOULDER,
            13 to LandmarkName.LEFT_ELBOW,
            14 to LandmarkName.RIGHT_ELBOW,
            15 to LandmarkName.LEFT_WRIST,
            16 to LandmarkName.RIGHT_WRIST,
            23 to LandmarkName.LEFT_HIP,
            24 to LandmarkName.RIGHT_HIP,
            25 to LandmarkName.LEFT_KNEE,
            26 to LandmarkName.RIGHT_KNEE,
            27 to LandmarkName.LEFT_ANKLE,
            28 to LandmarkName.RIGHT_ANKLE,
            29 to LandmarkName.LEFT_HEEL,
            30 to LandmarkName.RIGHT_HEEL,
            31 to LandmarkName.LEFT_FOOT_INDEX,
            32 to LandmarkName.RIGHT_FOOT_INDEX,
        )
    }
}
