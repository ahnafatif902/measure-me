package com.measureme.app.capture

import android.graphics.Bitmap
import com.measureme.app.pipeline.PaperCheck
import com.measureme.app.pipeline.PaperQuality
import com.measureme.app.pipeline.Px
import com.measureme.app.pipeline.ReferenceGeometry
import com.measureme.app.pipeline.WallCalibration
import com.measureme.app.pipeline.WallCheck
import kotlin.math.abs

/**
 * Live detection state for the document check, rendered by the camera
 * overlay and used to gate the shutter. States are emitted only on
 * TRANSITIONS, so an observer can key haptics and overlays on the value itself.
 */
sealed interface RefState {

    /** Nothing plausibly sheet-like is in the frame: ghost outlines, shutter off. */
    data object Searching : RefState

    /** Why a visible quad is not the sheet yet. This is the instruction line. */
    enum class WeakReason { TOO_SMALL, TOO_LARGE, TILTED, NOT_A4, CURLED }
    data class Weak(val reason: WeakReason) : RefState

    /**
     * An A4 has held up for enough consecutive frames: brackets replace the
     * ghosts and the shutter arms. The quad is frozen at the lock frame ,
     * thumbnails of noise do not re-paint it. [rotationDeg] is the analyzed
     * frame's `ImageProxy.imageInfo.rotationDegrees`, needed to map the quad
     * onto the viewfinder.
     */
    data class Locked(
        val quadPx: List<Px>,
        val analysisWidth: Int,
        val analysisHeight: Int,
        val rotationDeg: Int,
        /** Soft/Hard paper tier at the lock frame; HARD never locks. */
        val paperQuality: PaperQuality = PaperQuality.GOOD,
    ) : RefState
}

/**
 * One analyzed frame's verdict, with no Android or detector types in the way,
 * so the whole gate and lock machine is JVM-testable.
 */
internal sealed interface RefVerdict {
    data object Miss : RefVerdict
    data class Weak(val reason: RefState.WeakReason) : RefVerdict
    data class Hit(
        val quad: List<Px>,
        val analysisWidth: Int,
        val analysisHeight: Int,
        val rotationDeg: Int,
        val paperQuality: PaperQuality,
    ) : RefVerdict
}

/**
 * The live gate, in one pure function: a detected quad plus its frame
 * dimensions in, a shutter verdict out.
 *
 * The selected reference may be held in ANY orientation ,
 * [ReferenceGeometry.validateAutoReference] accepts the shape range shared by
 * A4, A5 and wallets; size classification waits for the pose estimate.
 *
 * Co-planarity is checked scale-free: the yaw/pitch estimated from opposite
 * edge foreshortening must stay inside
 * [WallCalibration.coplanarityMaxTiltDeg]. The old "expected area" check
 * compared the projected area with `((short + long) / 2)² × √2`, which
 * assumes an undistorted fronto-parallel square-on view; a perfect A4's
 * projected area is only ~71 % of that, so it rejected every good frame and
 * made locking impossible.
 */
internal fun classifyRefQuad(
    quad: List<Px>?,
    frameWidth: Int,
    frameHeight: Int,
    rotationDeg: Int,
): RefVerdict {
    if (quad == null || frameWidth <= 0 || frameHeight <= 0) return RefVerdict.Miss
    val calibration = WallCalibration.current

    return when (val wall = ReferenceGeometry.validateAutoReference(quad)) {
        is WallCheck.Ok -> {
            // The 21 cm edge must be large enough to divide by honestly;
            // a sheet too far away multiplies a few px of noise into a
            // couple of centimetres of height. The floor itself lives in
            // [WallCalibration.minSheetWidthFraction], it was loosened for
            // low/mid-tier sensors, so this gate now locks from further back.
            if (wall.shortEdgePx < frameWidth * calibration.minSheetWidthFraction) {
                return RefVerdict.Weak(RefState.WeakReason.TOO_SMALL)
            }

            // Looming too large means the sheet is held out on extended arms
            // rather than flat against the torso.
            val sheetSizeFraction = quadAreaPx(quad) / (frameWidth.toDouble() * frameHeight)
            if (sheetSizeFraction > calibration.maxSheetSizeFraction) {
                return RefVerdict.Weak(RefState.WeakReason.TOO_LARGE)
            }

            // Scale-free co-planarity: opposite edges of a sheet parallel to
            // the sensor project equally; differential foreshortening means
            // the sheet is yawed or pitched away from the body plane.
            val tilt = ReferenceGeometry.measureTilt(quad)
                ?: return RefVerdict.Miss
            if (tilt.worstDeg > calibration.coplanarityMaxTiltDeg) {
                return RefVerdict.Weak(RefState.WeakReason.TILTED)
            }

            // Soft/Hard paper check: the projected long/short ratio is the curl
            // signal. Below SHEET_MIN_RATIO the shape is a wallet or A5, so it
            // keeps the width classifier instead of being called a curled A4.
            val paperQuality = PaperCheck.forDetectedSheet(wall.longEdgePx / wall.shortEdgePx)
            if (paperQuality.blocksMeasurement) {
                return RefVerdict.Weak(RefState.WeakReason.CURLED)
            }

            RefVerdict.Hit(
                quad = quad,
                analysisWidth = frameWidth,
                analysisHeight = frameHeight,
                rotationDeg = rotationDeg,
                paperQuality = paperQuality,
            )
        }
        WallCheck.Reject.NOT_A4 -> RefVerdict.Weak(RefState.WeakReason.NOT_A4)
        WallCheck.Reject.DEGENERATE -> RefVerdict.Miss
    }
}

/** Shoelace area of the corner loop (corner order is defensive). */
private fun quadAreaPx(quad: List<Px>): Double {
    val points = ReferenceGeometry.orderCorners(quad)
    if (points.size != 4) return 0.0
    var area = 0.0
    for (i in points.indices) {
        val j = (i + 1) % points.size
        area += points[i].x.toDouble() * points[j].y
        area -= points[j].x.toDouble() * points[i].y
    }
    return abs(area) / 2.0
}

/**
 * The sticky lock machine: 3 consecutive passing analysis frames lock
 * (at the every-3rd-frame stride that is ~9 preview frames ≈ 0.3 s; the
 * corners freeze at the lock frame), 2 consecutive failing frames unlock.
 * Pure Kotlin, so the "a perfect A4 locks" regression test runs on the JVM.
 */
internal class RefLockState(
    private val calibration: WallCalibration = WallCalibration.current,
) {

    private var passRun = 0
    private var failRun = 0
    private var isLocked = false

    var current: RefState = RefState.Searching
        private set

    fun onVerdict(verdict: RefVerdict): RefState {
        var next: RefState = current

        when (verdict) {
            is RefVerdict.Hit -> {
                // A good frame breaks any failing run, locked or not, so the
                // two-frame unlock really is two CONSECUTIVE misses.
                failRun = 0
                // passRun is deliberately NOT reset once locked, one noisy
                // frame under held breath must not un-arm the shutter.
                if (!isLocked) {
                    passRun += 1
                    if (passRun >= calibration.lockFrames) {
                        isLocked = true
                        next = RefState.Locked(
                            quadPx = verdict.quad,
                            analysisWidth = verdict.analysisWidth,
                            analysisHeight = verdict.analysisHeight,
                            rotationDeg = verdict.rotationDeg,
                            paperQuality = verdict.paperQuality,
                        )
                    }
                }
            }

            is RefVerdict.Weak -> {
                passRun = 0
                failRun += 1
                if (isLocked && failRun >= calibration.unlockFrames) {
                    isLocked = false
                }
                if (failRun >= calibration.unlockFrames) {
                    next = RefState.Weak(verdict.reason)
                }
            }

            RefVerdict.Miss -> {
                passRun = 0
                failRun += 1
                if (isLocked && failRun >= calibration.unlockFrames) {
                    isLocked = false
                }
                if (failRun >= calibration.unlockFrames) {
                    next = RefState.Searching
                }
            }
        }

        current = next
        return next
    }
}

/**
 * PreviewRefAnalyzer, the shutter gate for Document Check.
 *
 * Runs the still-path [A4Detector] on one already-decoded analysis frame, then
 * feeds the quad through the pure [classifyRefQuad] gate: A4 ratio (any
 * orientation), big enough to measure with, flat against the body plane.
 * [RefLockState] owns the sticky lock/unlock runs and is reset when the
 * selected reference changes, preventing a stale outline from surviving a
 * selector change.
 *
 * The frame is handed in rather than pulled off a CameraX use case: the camera
 * runs a single analysis stream whose decoded frame is fanned out to both this
 * gate and the live pose overlay (see `CameraScreen`), so the YUV → ARGB
 * conversion happens once per frame. That also keeps the two overlays on the
 * same frame geometry.
 *
 * This class does not own the bitmap and must not recycle it.
 */
class PreviewRefAnalyzer(
    private val onState: (RefState) -> Unit,
) {

    private val detector = A4Detector()
    private var lock = RefLockState()

    /**
     * Classify one decoded frame. [bitmap] is null when the frame could not be
     * decoded, which counts as a miss and lets the lock run fail out instead of
     * freezing on a stale quad.
     */
    fun onFrame(bitmap: Bitmap?, frameWidth: Int, frameHeight: Int, rotationDeg: Int) {
        val previous = lock.current
        val verdict = if (bitmap == null) {
            RefVerdict.Miss
        } else {
            classifyRefQuad(
                quad = detector.detect(bitmap),
                frameWidth = frameWidth,
                frameHeight = frameHeight,
                rotationDeg = rotationDeg,
            )
        }
        val next = lock.onVerdict(verdict)
        if (next != previous) onState(next)
    }
}
