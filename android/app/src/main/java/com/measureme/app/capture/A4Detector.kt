package com.measureme.app.capture

import android.graphics.Bitmap
import android.util.Log
import com.measureme.app.pipeline.Px
import com.measureme.app.pipeline.ReferenceObject
import com.measureme.app.pipeline.ReferenceObjectClassifier
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.MatOfInt
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Size
import org.opencv.core.TermCriteria
import org.opencv.imgproc.CLAHE
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min

/**
 * A4Detector, finds the four corners of a supported physical reference
 * (portrait or landscape). A4 remains the default for existing callers.
 *
 * Pipeline, in four named stages:
 *
 *  1. **Preprocess**, RGBA→grayscale, then CLAHE, then a 5×5 Gaussian blur.
 *     CLAHE is the part that makes cheap sensors usable: a white sheet on a
 *     pale wall in a dim room can sit inside a handful of grey levels, and
 *     local equalisation is what puts an edge back on it before the edge
 *     detectors look for one.
 *  2. **Threshold**, three independent masks of the same equalised image:
 *     Canny (crisp borders with a real gradient), `adaptiveThreshold`
 *     (soft, low-contrast or shadowed borders where the gradient never
 *     crosses Canny's hysteresis), and a Canny on the HSV **saturation
 *     channel** (white paper on a white wall, where the grey levels on both
 *     sides of the edge are identical but the colour still differs, a
 *     shadow under the edge, a colour cast in the wall). * 3. **Contour**, every contour in all three masks is shrink-wrapped with
 *     `convexHull` and then approximated to a convex quadrilateral; the one         * whose long/short ratio sits closest to the shared reference ratio wins, whichever mask it came

 *     from. Neither mask is authoritative, so a frame that Canny misses and
 *     the threshold finds is still a detection.
 *  4. **Refine**, `cornerSubPix` pulls each corner onto the true edge, which
 *     is what keeps the homography stable on blurry images.
 *
 * The REAL validation is not here: any rectangle-ish shape passes this stage,
 * and the document validation in
 * [com.measureme.app.pipeline.ReferenceGeometry] is what rejects wrong
 * sheets, so the filters here stay deliberately loose:
 *
 *  - area ≥ 0.4% of the image (a sheet at a normal distance is far bigger;
 *    this only removes noise)
 *  - rectangle aspect (short/long of the min-area rect) ≥ 0.15, perspective
 *    crushes the aspect ratio of a sheet seen from standing height, so a
 *    strict 1:√2 test would wrongly reject the very views we need
 *
 * Ranking between the survivors is [isBetterSheetCandidate]: closest to the A4
 * ratio first, area only to break a tie, whichever of the three masks found
 * it.
 *
 * Corner order: the four corners are returned sorted by atan2 around their
 * centroid in DESCENDING order (a deterministic corner loop). The document
 * validation re-sorts defensively, so any cyclic order works; this just makes
 * the detector's own output deterministic.
 *
 * If the OpenCV native code is unavailable the analyzer reports an honest,
 * typed failure. There is no fallback path in v4.
 */
class A4Detector {

    /** Native libs load once; every call is a no-op check afterwards. */
    private val openCvReady: Boolean by lazy {
        try {
            OpenCVLoader.initLocal()
        } catch (t: Throwable) {
            false
        }
    }

    /** False when the native sheet detector could not start on this device. */
    val available: Boolean get() = openCvReady

    /**
     * The CLAHE equaliser, built once and reused. It holds its own per-tile
     * lookup tables, so rebuilding it for every live analysis frame would be
     * pure overhead on the frames we can least afford to waste. One detector
     * instance is only ever driven from one thread at a time (the still pose
     * pass is serialised by its mutex, the live gate runs on the camera's
     * single analysis thread), so sharing it here is safe.
     */
    private val clahe: CLAHE? by lazy {
        if (!openCvReady) {
            null
        } else {
            try {
                Imgproc.createCLAHE(CLAHE_CLIP_LIMIT, Size(CLAHE_TILES, CLAHE_TILES))
            } catch (t: Throwable) {
                // Equalisation is an advantage, never a requirement: without
                // it the detector still runs on the raw grayscale.
                null
            }
        }
    }

    /**
     * @return the sheet's four corners in image pixels (detector order), or
     *   null when no plausible reference is in the photo.
     */
    fun detect(
        bitmap: Bitmap,
    ): List<Px>? {
        if (bitmap.width < 64 || bitmap.height < 64) return null
        if (!openCvReady) return null

        var rgba: Mat? = null
        var gray: Mat? = null
        var enhanced: Mat? = null
        var edges: Mat? = null
        var regions: Mat? = null
        var hue: Mat? = null
        var sat: Mat? = null
        var satEdges: Mat? = null
        var yuv: Mat? = null
        var yuvSource: Mat? = null
        var yLuma: Mat? = null
        var yEnhanced: Mat? = null
        var yEdges: Mat? = null
        var yHierarchy: Mat? = null
        var edgeHierarchy: Mat? = null
        var regionHierarchy: Mat? = null
        var kernel: Mat? = null
        try {
            // ---- 1. Preprocess -------------------------------------------
            rgba = Mat()
            Utils.bitmapToMat(bitmap, rgba)
            gray = Mat()
            Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
            enhanced = Mat()
            val equaliser = clahe
            if (equaliser != null) {
                equaliser.apply(gray, enhanced)
            } else {
                gray.copyTo(enhanced)
            }
            Imgproc.GaussianBlur(enhanced, enhanced, Size(5.0, 5.0), 0.0)

            val minArea = bitmap.width.toDouble() * bitmap.height.toDouble() * MIN_AREA_FRACTION
            val best = Candidate()

            // ---- 2a. Canny mask ------------------------------------------
            edges = Mat()
            Imgproc.Canny(enhanced, edges, CANNY_LOW, CANNY_HIGH)
            kernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(5.0, 5.0))
            Imgproc.dilate(edges, edges, kernel)
            edgeHierarchy = Mat()
            val edgeContours = ArrayList<MatOfPoint>()
            Imgproc.findContours(
                edges, edgeContours, edgeHierarchy,
                Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE,
            )
            search(edgeContours, enhanced, minArea, best)

            // ---- 2b. Adaptive-threshold mask -----------------------------
            // The paper is the bright region, so GAUSSIAN_C (better than
            // MEAN_C on paper/document edges) with a positive C marks every
            // pixel brighter than its own neighbourhood mean. RETR_EXTERNAL
            // because the filled paper blob's outer boundary is the sheet.
            regions = Mat()
            Imgproc.adaptiveThreshold(
                enhanced, regions, 255.0,
                Imgproc.ADAPTIVE_THRESH_GAUSSIAN_C, Imgproc.THRESH_BINARY,
                blockSize(bitmap), ADAPTIVE_C,
            )
            regionHierarchy = Mat()
            val regionContours = ArrayList<MatOfPoint>()
            Imgproc.findContours(
                regions, regionContours, regionHierarchy,
                Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE,
            )
            search(regionContours, enhanced, minArea, best)

            // ---- 2c. Saturation-channel mask -----------------------------
            // The stock studio images are white paper on a white background:
            // both sides of the sheet's border sit at the same grey level, so
            // the two luminance masks above see nothing and the sheet is
            // "lost". The colour still differs, the paper usually sits at a
            // measurably different saturation than the wall, and any shadow
            // under its edge does too. A Canny run on the saturation channel
            // alone recovers that outline even when the grey-level gradient
            // is zero. The sheet's interior has near-zero saturation, so RETR
            // EXTERNAL keeps the filled-out blob's border.
            sat = Mat()
            hue = Mat()
            try {
                Imgproc.cvtColor(rgba, hue, Imgproc.COLOR_RGBA2RGB)
                Imgproc.cvtColor(hue, hue, Imgproc.COLOR_RGB2HSV)
                Core.extractChannel(hue, sat, 1)
                satEdges = Mat()
                Imgproc.Canny(sat, satEdges, CANNY_SAT_LOW, CANNY_SAT_HIGH)
                kernel?.let { Imgproc.dilate(satEdges, satEdges, it) }
                edgeHierarchy = Mat()
                val satContours = ArrayList<MatOfPoint>()
                Imgproc.findContours(
                    satEdges, satContours, edgeHierarchy,
                    Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE,
                )
                search(satContours, enhanced, minArea, best)
            } catch (t: Throwable) {
                // The colour mask is a rescue path for white-on-white, not a
                // requirement: whatever went wrong (a device without HSV
                // support, an OOM) must not stop the luminance masks.
                Log.e(TAG, "Saturation mask failed: ${t.message}", t)
            }

            // A second luminance path handles very flat, near-white borders
            // that the standard grayscale CLAHE/Canny thresholds miss. The
            // bitmap is converted to YUV locally (no camera YUV buffer is
            // available here); only Y is equalised and searched at low edges.
            if (best.quad == null) {
                try {
                    yuv = Mat()
                    // I420 requires even source dimensions. Replicate the
                    // final row/column only when needed; keep the original
                    // bitmap bounds for contours and the Y-plane crop.
                    val yuvInput = if (rgba.rows() % 2 != 0 || rgba.cols() % 2 != 0) {
                        yuvSource = Mat()
                        Core.copyMakeBorder(
                            rgba,
                            yuvSource,
                            0,
                            rgba.rows() % 2,
                            0,
                            rgba.cols() % 2,
                            Core.BORDER_REPLICATE,
                        )
                        yuvSource!!
                    } else {
                        rgba
                    }
                    // OpenCV exposes YUV420 as I420/YV12 rather than a packed
                    // four-channel conversion. The leading H rows are the Y
                    // plane; the remaining chroma rows are intentionally ignored.
                    Imgproc.cvtColor(yuvInput, yuv, Imgproc.COLOR_RGBA2YUV_I420)
                    yLuma = Mat()
                    val yPlane = yuv.rowRange(0, bitmap.height)
                    try {
                        yPlane.copyTo(yLuma)
                    } finally {
                        yPlane.release()
                    }
                    yEnhanced = Mat()
                    if (equaliser != null) equaliser.apply(yLuma, yEnhanced)
                    else yLuma.copyTo(yEnhanced)
                    yEdges = Mat()
                    Imgproc.Canny(yEnhanced, yEdges, CANNY_YUV_LOW, CANNY_YUV_HIGH)
                    kernel?.let { Imgproc.dilate(yEdges, yEdges, it) }
                    yHierarchy = Mat()
                    val yContours = ArrayList<MatOfPoint>()
                    Imgproc.findContours(
                        yEdges, yContours, yHierarchy,
                        Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE,
                    )
                    search(yContours, yEnhanced, minArea, best)
                } catch (t: Throwable) {
                    Log.e(TAG, "YUV luminance fallback failed: ${t.message}", t)
                }
            }

            return best.quad
        } catch (t: Throwable) {
            // Silence here was indistinguishable from "no sheet in frame":
            // both surfaced as WallReject.NO_SHEET. Log it so a detector crash
            // is visible in the field instead of looking like a bad photo.
            Log.e(TAG, "Detection crashed: ${t.message}", t)
            return null
        } finally {
            // Native memory does not wait for the GC, release promptly.
            listOf(
                rgba, gray, enhanced, edges, regions, hue, sat, satEdges,
                yuv, yuvSource, yLuma, yEnhanced, yEdges, yHierarchy,
                edgeHierarchy, regionHierarchy, kernel,
            ).forEach { it?.release() }
        }
    }

    /**
     * The most selected-reference-like quadrilateral across the masks.
     * [ratioError] is `|long/short − expectedRatio|`: smaller wins.
     */
    private class Candidate {
        var quad: List<Px>? = null
        var area: Double = 0.0
        var ratioError: Double = Double.MAX_VALUE
    }

    /**
     * Consider one mask's contours and keep the best sheet of the two masks,
     * so a frame only Canny sees and a frame only the threshold sees both
     * end up as detections.
     */
    private fun search(
        contours: List<MatOfPoint>,
        gray: Mat,
        minArea: Double,
        best: Candidate,
    ) {
        for (contour in contours) {
            val area = abs(Imgproc.contourArea(contour))
            if (area < minArea) continue

            // adaptiveThreshold turns a featureless all-white frame into one
            // foreground region; without this guard its outer image rectangle
            // can masquerade as an A4 quad. A candidate touching the image
            // border is not a fully visible sheet, so leave it to the pose-only
            // fallback instead of accepting a frame-sized false positive.
            val bounds = Imgproc.boundingRect(contour)
            if (bounds.x <= 0 || bounds.y <= 0 ||
                bounds.x + bounds.width >= gray.cols() ||
                bounds.y + bounds.height >= gray.rows()
            ) {
                continue
            }

            val pts = quadFrom(contour, gray) ?: continue
            val rect = Imgproc.minAreaRect(MatOfPoint2f(*pts))
            val shortSide = min(rect.size.width, rect.size.height)
            val longSide = max(rect.size.width, rect.size.height)
            if (longSide < 1e-3 || shortSide / longSide < MIN_ASPECT) continue

            val ratio = longSide / shortSide
            if (ratio < ReferenceObjectClassifier.MIN_LONG_SHORT_RATIO ||
                ratio > ReferenceObjectClassifier.MAX_LONG_SHORT_RATIO
            ) {
                continue
            }

            // Rank toward the shared paper ratio while still admitting wallets.
            val ratioError = sheetRatioError(
                ratio,
                ReferenceObjectClassifier.EXPECTED_LONG_SHORT_RATIO,
            )
            if (!isBetterSheetCandidate(ratioError, area, best.ratioError, best.area)) {
                continue
            }

            best.quad = orderCorners(pts)
            best.area = area
            best.ratioError = ratioError
        }
    }

    /**
     * Adaptive-threshold neighbourhood: a fraction of the short edge, forced
     * odd (OpenCV requires an odd blockSize) and clamped. Too small and the
     * sheet's own interior turns into edges; too large and it degenerates
     * into a global threshold that uneven lighting breaks.
     */
    private fun blockSize(bitmap: Bitmap): Int {
        val raw = min(bitmap.width, bitmap.height) / BLOCK_DIVISOR
        val odd = if (raw % 2 == 0) raw + 1 else raw
        return odd.coerceIn(MIN_BLOCK_SIZE, MAX_BLOCK_SIZE)
    }

    /**
     * Approximate one contour to 4 convex corners (pointing into the page
     * that produced it) → pixel corners with sub-pixel refinement.
     */
    private fun quadFrom(contour: MatOfPoint, gray: Mat): Array<org.opencv.core.Point>? {
        val c2f = MatOfPoint2f(*contour.toArray())
        val source = MatOfPoint(*contour.toArray())
        val hullIdx = MatOfInt()
        val approx = MatOfPoint2f()
        var hull: MatOfPoint2f? = null
        try {
            // ---- shrink-wrap the outline before simplifying it ------------
            // A sheet gripped by both hands has fingers crossing its left and
            // right edges. That leaves the enclosing contour non-convex with
            // extra vertices, so approxPolyDP returns six points and the
            // convexity test below throws the sheet away. Measured on the two
            // field photos: the sheet's own contour was found at the right
            // place and rejected for exactly this reason. The hull removes the
            // fingers' concavities so a clean quad falls out. On an unoccluded
            // sheet it changes nothing: a convex quad is its own hull.
            Imgproc.convexHull(source, hullIdx)
            val indices = hullIdx.toArray()
            if (indices.size < 3) return null
            // The Java binding returns INDICES into the input points, so the
            // hull is rebuilt from the float contour, sub-pixel positions
            // survive into cornerSubPix below.
            val floatPts = c2f.toArray()
            if (indices.any { it < 0 || it >= floatPts.size }) return null
            val hullMat = MatOfPoint2f(
                *Array(indices.size) { i ->
                    org.opencv.core.Point(floatPts[indices[i]].x, floatPts[indices[i]].y)
                },
            )
            hull = hullMat

            val perimeter = Imgproc.arcLength(hullMat, true)
            if (perimeter < 40.0) return null
            // A generous tolerance on purpose: blurry, low-contrast corners
            // wander, and a 5-vertex polygon rounds down to 4 rather than
            // being thrown away.
            Imgproc.approxPolyDP(hullMat, approx, POLY_EPSILON * perimeter, true)
            val pts = approx.toArray()
            if (pts.size != 4) return null
            if (!Imgproc.isContourConvex(MatOfPoint(*pts))) return null

            // Sub-pixel refinement sharpens the corners the homography will
            // hang off, worth it, and cheap (a handful of pixels each). Runs
            // on the equalised image, where a dim edge has a gradient to
            // follow at all.
            try {
                val refined = MatOfPoint2f(*pts)
                Imgproc.cornerSubPix(
                    gray, refined, Size(5.0, 5.0), Size(-1.0, -1.0),
                    TermCriteria(TermCriteria.EPS + TermCriteria.MAX_ITER, 30, 0.1),
                )
                return refined.toArray()
            } catch (t: Throwable) {
                return pts
            }
        } finally {
            c2f.release()
            source.release()
            hullIdx.release()
            hull?.release()
            approx.release()
        }
    }

    /**
     * Contract with ReferenceGeometry: sort by atan2 around the centroid in
     * DESCENDING order, the A4's CCW corner loop as seen from the camera.
     */
    private fun orderCorners(pts: Array<org.opencv.core.Point>): List<Px> {
        val cx = pts.map { it.x }.sum() / pts.size
        val cy = pts.map { it.y }.sum() / pts.size
        return pts.sortedByDescending { atan2(it.y - cy, it.x - cx) }
            .map { Px(it.x.toFloat(), it.y.toFloat()) }
    }

    private companion object {
        /** Logcat tag for detector failures (`adb logcat -s A4Detector`). */
        const val TAG = "A4Detector"

        /** CLAHE clip limit: 2.5 is the safe middle of the 2.0–3.0 band. */
        const val CLAHE_CLIP_LIMIT = 2.5

        /** 8×8 tiles: local enough for a shadow across half a frame. */
        const val CLAHE_TILES = 8.0

        /** Canny hysteresis, now applied to the equalised image. */
        const val CANNY_LOW = 60.0
        const val CANNY_HIGH = 180.0

        /** Canny hysteresis for the saturation-channel mask: the colour
         *  differences the white-on-white rescue path lives on are small, so
         *  the hysteresis opens far below the luminance thresholds above. */
        const val CANNY_SAT_LOW = 20.0
        const val CANNY_SAT_HIGH = 60.0
        const val CANNY_YUV_LOW = 20.0
        const val CANNY_YUV_HIGH = 60.0

        /** Subtracted from the local mean: the paper is the bright region. */
        const val ADAPTIVE_C = 5.0

        /** blockSize ≈ short edge / 16, forced odd and clamped to this band. */
        const val BLOCK_DIVISOR = 16
        const val MIN_BLOCK_SIZE = 15
        const val MAX_BLOCK_SIZE = 61

        /** approxPolyDP tolerance as a fraction of the contour perimeter. */
        const val POLY_EPSILON = 0.04

        /** Ignore blobs smaller than 0.4% of the image. */
        const val MIN_AREA_FRACTION = 0.004

        /** Loose aspect sanity; the wall-plane gate does the real vetting. */
        const val MIN_ASPECT = 0.15
    }
}
