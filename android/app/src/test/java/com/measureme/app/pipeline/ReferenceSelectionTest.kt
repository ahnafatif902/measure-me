package com.measureme.app.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomaticReferenceClassificationTest {

    @Test
    fun `relative width classifies the three standard references`() {
        val personPx = 1600.0
        val poseHeightCm = 160.0
        val cases = listOf(
            Triple(ReferenceObject.A4_SHEET, 21.0, "A4"),
            Triple(ReferenceObject.NOTEBOOK_A5, 14.8, "Notebook (A5)"),
            Triple(ReferenceObject.WALLET, 11.0, "Wallet"),
        )

        cases.forEach { (reference, widthCm, logName) ->
            val objectPx = widthCm / poseHeightCm * personPx
            val result = GeometryEngine().solve(
                personPx = personPx,
                sheetWidthPx = objectPx,
                qualityScore = 80,
                worldHeightM = poseHeightCm / 100.0,
                // Phase 5: these synthetic sheets are coplanar with the
                // body, so the physically measured factor is exactly 1.0.
                depthFactor = 1.0,
                autoDetectReference = true,
            )

            assertEquals(reference, result.referenceObject)
            assertEquals(widthCm, result.estimatedReferenceWidthCm!!, 1e-9)
            // Phase 5: 100% A4 when classified, with the z-depth factor
            // applied: coplanar 1.0 → A4 = the raw ratio height = 160
            // exactly, and the pose agrees (gap 0, tight band).
            assertEquals(
                widthCm * personPx / objectPx,
                result.heightCm,
                1e-9,
            )
            assertEquals(0, result.classificationMarginCm)
            assertTrue("Reference: $logName", GeometryEngine().let { engine ->
                engine.solve(
                    personPx,
                    objectPx,
                    80,
                    poseHeightCm / 100.0,
                    autoDetectReference = true,
                )
                engine.diagnostics.contains("Reference: $logName")
            })
        }
    }

    @Test
    fun `15 cm and 21 cm estimates classify as notebook and A4`() {
        val poseHeightCm = 160.0
        val personPx = 1600.0
        val notebook = ReferenceObjectClassifier.classify(
            poseHeightCm = poseHeightCm,
            personHeightPx = personPx,
            objectWidthPx = 15.0 / poseHeightCm * personPx,
        )
        val a4 = ReferenceObjectClassifier.classify(
            poseHeightCm = poseHeightCm,
            personHeightPx = personPx,
            objectWidthPx = 21.0 / poseHeightCm * personPx,
        )

        assertEquals("Notebook", notebook?.autoClassifiedObject)
        assertEquals(ReferenceObject.NOTEBOOK_A5, notebook?.reference)
        assertEquals("A4", a4?.autoClassifiedObject)
        assertEquals(ReferenceObject.A4_SHEET, a4?.reference)
    }

    @Test
    fun `out of band width is ambiguous and uses pose with five cm extra margin`() {
        // 18 cm is below the A4 window (19.5) and 33 cm above it (32.0);
        // 25 cm now sits INSIDE the widened A4 band (a sheet held toward the
        // camera legitimately reads 23–32 cm).
        listOf(18.0, 33.0).forEach { widthCm ->
            val result = GeometryEngine().solve(
                personPx = 1600.0,
                sheetWidthPx = widthCm / 160.0 * 1600.0,
                qualityScore = 80,
                worldHeightM = 1.60,
                autoDetectReference = true,
            )

            assertEquals("Ambiguous", result.autoClassifiedObject)
            assertNull(result.referenceObject)
            assertEquals(5, result.classificationMarginCm)
            assertEquals(WallCalibration.current.poseOnlyMarginCm + 5, result.errorMarginCm)
            assertEquals(160.0, result.heightCm, 1e-9)
            assertEquals(0.0, result.finalWidthUsedCm, 0.0)
            assertTrue(result.fallbackUsed)
            assertTrue(result.warning.orEmpty().contains("Ambiguous reference object. Estimated using 3D Pose."))
        }
    }

    @Test
    fun `missing reference uses the pose fallback`() {
        val result = GeometryEngine().solve(
            personPx = 1600.0,
            sheetWidthPx = null,
            qualityScore = 80,
            worldHeightM = 1.60,
            autoDetectReference = true,
        )

        assertNull(result.referenceObject)
        assertTrue(result.fallbackUsed)
        assertEquals(160.0, result.heightCm, 1e-9)
        assertEquals(WallCalibration.current.poseOnlyMarginCm, result.errorMarginCm)
        assertTrue(result.warning.orEmpty().contains("3D Pose only"))
    }

    // ------------------------------------------------------------------
    // Phase 5: physics-based z-depth factor (DepthFactor.measure)
    // ------------------------------------------------------------------

    /** A world landmark at the given hip-centred metres, fully visible. */
    private fun worldLm(name: LandmarkName, x: Double, y: Double, z: Double) =
        WorldLandmark(name, x, y, z, 1f)

    private fun pixelLm(name: LandmarkName, x: Float, y: Float) =
        MappedLandmark(name, x, y, 0f, 1f)

    /**
     * A standing subject rendered through a pinhole at the origin: a world
     * point (x, y, z) at axis depth X = cameraD + z projects to (f·x/X,
     * −f·y/X). Shoulders and hips share the chest plane; knees and heels
     * share the lower-body plane, so the torso and shank segments are each
     * single-depth segments and the recovered camera distance is exact.
     * The knee tier sits 2 cm below the hip centre, hip-centred (MediaPipe
     * convention). dzOffsets gives each landmark a tiny within-pair z
     * asymmetry to exercise the medians.
     */
    private fun scene(
        cameraD: Double,
        lowerPlaneAbsM: Double,
        dzOffsets: ((LandmarkName) -> Double)? = null,
        focalPx: Double = 1000.0,
    ): Pair<List<WorldLandmark>, List<MappedLandmark>> {
        val torsoLen = 0.40   // hips → shoulders, metres
        val shankLen = 0.42   // knee → heel, metres
        val kneeUp = -0.02    // knee tier just below the hip centre
        val heelUp = kneeUp - shankLen
        val world = ArrayList<WorldLandmark>()
        val pixels = ArrayList<MappedLandmark>()
        fun add(name: LandmarkName, yUp: Double, planeAbs: Double) {
            val z = planeAbs - cameraD + (dzOffsets?.invoke(name) ?: 0.0)
            world += worldLm(name, 0.0, yUp, z)
            pixels += pixelLm(name, 0f, (-focalPx * yUp / (cameraD + z)).toFloat())
        }
        add(LandmarkName.LEFT_SHOULDER, torsoLen, cameraD)
        add(LandmarkName.RIGHT_SHOULDER, torsoLen, cameraD)
        add(LandmarkName.LEFT_HIP, 0.0, cameraD)
        add(LandmarkName.RIGHT_HIP, 0.0, cameraD)
        add(LandmarkName.LEFT_KNEE, kneeUp, lowerPlaneAbsM)
        add(LandmarkName.RIGHT_KNEE, kneeUp, lowerPlaneAbsM)
        add(LandmarkName.LEFT_HEEL, heelUp, lowerPlaneAbsM)
        add(LandmarkName.RIGHT_HEEL, heelUp, lowerPlaneAbsM)
        return world to pixels
    }

    /** Symmetric within-pair z asymmetry: LEFT members −0.01 m, RIGHT +0.01 m. */
    private fun tinyAsymmetry(name: LandmarkName): Double {
        val sign = if (name.ordinal % 2 == 0) 1.0 else -1.0
        return 0.01 * sign
    }

    @Test
    fun `the depth factor is z_feet over z_chest on absolute planes`() {
        // Chest plane 1.5 m from the camera, lower-body plane 1.8 m:
        // the factor must come out as the physical 1.8 / 1.5 = 1.2.
        val (world, pixels) = scene(cameraD = 1.5, lowerPlaneAbsM = 1.8)

        val measurement = DepthFactor.measure(world, pixels)

        requireNotNull(measurement)
        assertEquals(1.5, measurement.cameraDistanceM!!, 1e-6)
        assertEquals(0.0, measurement.zChestM, 1e-6)
        assertEquals(0.3, measurement.zFeetM, 1e-6)
        assertEquals(1.2, measurement.factor, 1e-6)
    }

    @Test
    fun `the median z works on asymmetric pairs`() {
        val (world, pixels) = scene(
            cameraD = 1.5,
            lowerPlaneAbsM = 1.8,
            dzOffsets = ::tinyAsymmetry,
        )

        val measurement = DepthFactor.measure(world, pixels)

        requireNotNull(measurement)
        assertEquals(1.2, measurement.factor, 0.01)
    }

    @Test
    fun `the depth factor clamps between 1_0 and 1_4`() {
        // Feet plane nearer than the chest plane cannot go under 1.0...
        assertEquals(DepthFactor.MIN, DepthFactor.factorFor(1.5, 1.0), 1e-9)

        // ...and an extreme lean cannot exceed the 1.4 ceiling.
        assertEquals(DepthFactor.MAX, DepthFactor.factorFor(1.0, 2.5), 1e-9)
    }

    @Test
    fun `the plane formula itself is exactly z_feet over z_chest`() {
        // The user-requested identity on two absolute plane depths.
        assertEquals(1.2, DepthFactor.factorFor(1.5, 1.8), 1e-9)
    }

    @Test
    fun `missing zeroed or flat z data is unusable and takes the static fallback`() {
        // Heels missing from the pose entirely.
        val (noHeelsW, noHeelsP) = scene(cameraD = 1.5, lowerPlaneAbsM = 1.8)
        assertNull(
            DepthFactor.measure(
                noHeelsW.filterNot { it.name in setOf(LandmarkName.LEFT_HEEL, LandmarkName.RIGHT_HEEL) },
                noHeelsP.filterNot { it.name in setOf(LandmarkName.LEFT_HEEL, LandmarkName.RIGHT_HEEL) },
            ),
        )
        // Everything zeroed: chest and feet share a plane, separation
        // under the noise floor.
        val zeroed = listOf(
            worldLm(LandmarkName.LEFT_SHOULDER, 0.0, 0.4, 0.0),
            worldLm(LandmarkName.RIGHT_SHOULDER, 0.0, 0.4, 0.0),
            worldLm(LandmarkName.LEFT_HIP, 0.0, 0.0, 0.0),
            worldLm(LandmarkName.RIGHT_HIP, 0.0, 0.0, 0.0),
            worldLm(LandmarkName.LEFT_KNEE, 0.0, -0.4, 0.0),
            worldLm(LandmarkName.RIGHT_KNEE, 0.0, -0.4, 0.0),
            worldLm(LandmarkName.LEFT_HEEL, 0.0, -0.8, 0.0),
            worldLm(LandmarkName.RIGHT_HEEL, 0.0, -0.8, 0.0),
        )
        val pixels = zeroed.map { pixelLm(it.name, 0f, 0f) }
        assertNull(DepthFactor.measure(zeroed, pixels))
        // A chest→feet separation under the 5 cm noise floor.
        val flat = listOf(
            worldLm(LandmarkName.LEFT_SHOULDER, 0.0, 0.4, 0.0),
            worldLm(LandmarkName.RIGHT_SHOULDER, 0.0, 0.4, 0.0),
            worldLm(LandmarkName.LEFT_HEEL, 0.0, -0.8, 0.04),
            worldLm(LandmarkName.RIGHT_HEEL, 0.0, -0.8, 0.04),
        )
        assertNull(DepthFactor.measure(flat, flat.map { pixelLm(it.name, 0f, 0f) }))
    }

    @Test
    fun `knees missing means no second clean plane and the fallback applies`() {
        // Sensor coverage without the knee pair: only the torso segment is
        // formable, and a single segment cannot locate the camera.
        val (world, pixels) = scene(cameraD = 1.5, lowerPlaneAbsM = 1.8)
        val wOnly = world.filterNot { it.name in setOf(LandmarkName.LEFT_KNEE, LandmarkName.RIGHT_KNEE) }
        val pOnly = pixels.filterNot { it.name in setOf(LandmarkName.LEFT_KNEE, LandmarkName.RIGHT_KNEE) }

        assertNull(DepthFactor.measure(wOnly, pOnly))
    }

    @Test
    fun `an A4 ratio of 150 with a 1_2 depth factor reads 180`() {
        // 21.0 · 1500 / 210 = 150 raw; ×1.2 = 180 — the requested identity:
        // the physics factor multiplies, it does not re-fit the ratio.
        val rawA4 = 21.0 * 1500.0 / 210.0
        assertEquals(150.0, rawA4, 1e-9)

        val result = GeometryEngine().solve(
            personPx = 1500.0,
            sheetWidthPx = 210.0,
            qualityScore = 80,
            worldHeightM = 1.60,
            depthFactor = 1.2,
        )

        assertEquals(180.0, result.heightCm, 1e-9)
        assertTrue(GeometryEngine().let { engine ->
            engine.solve(
                personPx = 1500.0,
                sheetWidthPx = 210.0,
                qualityScore = 80,
                worldHeightM = 1.60,
                depthFactor = 1.2,
            )
            engine.diagnostics.contains("× depth 1.200")
        })
    }

    @Test
    fun `engine without usable z falls back to the static 1_15 multiplier`() {
        // depthFactor = null → the physics number cannot exist → 150 · 1.15.
        val result = GeometryEngine().solve(
            personPx = 1500.0,
            sheetWidthPx = 210.0,
            qualityScore = 80,
            worldHeightM = 1.60,
        )

        assertEquals(150.0 * GeometryEngine.PARALLAX_CORRECTION_FACTOR, result.heightCm, 1e-9)
    }

    @Test
    fun `an out-of-band caller depth factor is coerced, never trusted`() {
        // 150 · 2.5 must clamp to 150 · 1.4 = 210 on the legacy path too.
        val result = GeometryEngine().solve(
            personPx = 1500.0,
            sheetWidthPx = 210.0,
            qualityScore = 80,
            worldHeightM = 1.60,
            depthFactor = 2.5,
        )

        assertEquals(150.0 * DepthFactor.MAX, result.heightCm, 1e-9)
    }

    /**
     * Image 1 of the Sean Miles set under the Phase 5 physics: the same
     * device-logged anchors (personPx 503, sheetPx 71, yaw 6.5°, raw pose
     * 154.7 + 14.0 cm), with the parallax supplied by the plane formula on
     * absolute depths (chest plane 2.0 m, lower-body plane 2.182 m →
     * 1.091). Ground truth (Sean Miles): 5'4" = 162.5 cm → fusion must
     * land in [160, 165].
     */
    @Test
    fun `the 162_5 cm ground truth photo fuses into the 160 to 165 band`() {
        val factor = DepthFactor.factorFor(2.0, 2.182)
        // sanity: the factor reproduces the physical 162.5 cm read
        assertEquals(162.5 / (21.0 * 503.0 / 71.0), factor, 0.01)

        val result = GeometryEngine().solve(
            personPx = 503.0,
            sheetWidthPx = 71.0,
            qualityScore = 80,
            worldHeightM = (154.7 + 14.0) / 100.0,
            yawAngleDeg = 6.5,
            depthFactor = factor,
            autoDetectReference = true,
        )

        assertTrue(
            "expected fusion within 160..165 cm, got ${result.heightCm}",
            result.heightCm in 160.0..165.0,
        )
    }

    @Test
    fun `invalid 3d height falls through to the 7_5 head proportion estimate`() {
        val estimated2dHeightCm = 172.5
        val result = GeometryEngine().solve(
            personPx = 1500.0,
            sheetWidthPx = null,
            qualityScore = 80,
            worldHeightM = 0.29,
            proportionHeightCm = estimated2dHeightCm,
            autoDetectReference = true,
        )

        assertTrue(result.fallbackUsed)
        assertEquals(estimated2dHeightCm, result.heightCm, 1e-9)
        assertEquals(WallCalibration.current.proportionOnlyMarginCm, result.errorMarginCm)
        assertTrue(result.warning.orEmpty().contains("2D proportions"))
    }

    @Test
    fun `no valid world or pixel-proportion scale remains an explicit failure`() {
        val thrown = runCatching {
            GeometryEngine().solve(
                personPx = 1500.0,
                sheetWidthPx = null,
                qualityScore = 80,
                worldHeightM = 3.01,
                proportionHeightCm = null,
                autoDetectReference = true,
            )
        }.exceptionOrNull()

        assertTrue(thrown is MeasureMeException.WallCheckRejected)
        assertEquals(WallReject.NO_POSE_SCALE, (thrown as MeasureMeException.WallCheckRejected).rejection)
    }
}
