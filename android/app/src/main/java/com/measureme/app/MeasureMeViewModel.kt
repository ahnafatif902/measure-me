package com.measureme.app

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.camera.core.ImageProxy
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.measureme.app.capture.CameraIntrinsicsReader
import com.measureme.app.capture.ImageCaptureModule
import com.measureme.app.capture.UndistortProcessor
import com.measureme.app.pipeline.AppConstants
import com.measureme.app.pipeline.CameraIntrinsics
import com.measureme.app.data.ExportResult
import com.measureme.app.data.ImageSaveResult
import com.measureme.app.data.MeasurementHistory
import com.measureme.app.data.MeasurementRecord
import com.measureme.app.data.ValidationCsvExporter
import com.measureme.app.data.ValidationStorage
import com.measureme.app.data.validationTimestamp
import com.measureme.app.detect.PoseAnalyzer
import com.measureme.app.detect.SensorReader
import com.measureme.app.pipeline.MeasureMeException
import com.measureme.app.pipeline.PaperQuality
import com.measureme.app.pipeline.WallReject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.floor
import kotlin.math.round
import kotlin.math.roundToInt

/**
 * MeasureMeViewModel, the state machine behind Start → Camera → Result.
 *
 * The UI is a pure function of [UiState]; there is no navigation library, the
 * state is the navigation. The app opens on the start screen, the shutter
 * decodes and analyses in one pass, and the result screen can send the user
 * straight back to the camera.
 *
 * The measuring is real: [analyzePhoto] hands the photo to [PoseAnalyzer],
 * which runs MediaPipe's Pose Landmarker and the selected reference geometry.
 * There is no stub data anywhere in the app.
 */
class MeasureMeViewModel(app: Application) : AndroidViewModel(app) {

    enum class Screen { START, CAMERA, RESULT }

    /**
     * The measurement outcome. The Result screen renders exactly this:
     * Loading → the analyzing animation, Success → the number,
     * Error → the recovery screen.
     */
    sealed interface MeasureState {
        /** Nothing measured yet. */
        data object Idle : MeasureState

        /** The engine is running; [step] is 0..3 real pipeline stages done. */
        data class Loading(val step: Int = 0) : MeasureState

        /** A measurement, every field comes from the photo. */
        data class Success(val result: Result) : MeasureState

        /**
         * The photo could not be measured; [message] says why. [headline] is
         * set only when the cause maps to a specific title.
         */
        data class Error(val message: String, val headline: String? = null) : MeasureState
    }

    /** What the Result screen shows after a successful measurement. */
    data class Result(
        val heightCm: Int,
        /** The engine's own error margin, not a made-up range. */
        val marginCm: Int,
        /** The raw pose span, before the personal-calibration factor; cm. */
        val rawHeightCm: Double,
        /** The factor applied (actual ÷ raw); 1.0 when the user is not calibrated. */
        val scaleFactor: Float,
        /**
         * True when the A4 calibration check disagreed with the pose model by
         * more than [com.measureme.app.pipeline.WallCalibration.agreementMaxRelative]
         *, the signature of a sheet held off the body's plane. The height above
         * is unaffected; this only adds setup advice.
         */
        val agreementWarning: Boolean = false,

        /**
         * True when the A4 estimate and the 3D pose estimate differ by more
         * than 10 cm. The displayed height is then the A4 estimate under the
         * ±15 cm conflict margin, and the result screen shows the exact
         * "The paper check and the pose check disagree." warning.
         */
        val outlierConflict: Boolean = false,

        /**
         * True when the A4 gate could not run (no sheet detected / shape
         * rejected / corners unreadable) and the displayed height is the pose
         * model alone, under the wider pose-only margin. The result screen
         * shows the "Sheet not detected, 3D pose only" warning.
         */
        val fallbackUsed: Boolean = false,

        /**
         * True when the sheet was held out in front of the body on straight,
         * extended arms, the margin is widened for the parallax (±15 cm).
         */
        val armExtended: Boolean = false,
        val warning: String? = null,
        /** Human-readable classification from the detected reference, if present. */
        val detectedReferenceLabel: String? = null,
        val autoClassifiedObject: String = "Ambiguous",
        val estimatedReferenceWidthCm: Double? = null,
        val finalWidthUsedCm: Double = 0.0,
        val classificationMarginCm: Int = 0,
        /** Soft/Hard paper tier; SOFT widens the margin 1.5× and warns. */
        val paperQuality: PaperQuality = PaperQuality.GOOD,
        /** Shutter-time device pitch in degrees; logged in the study CSV. */
        val pitchAngleDeg: Double = 0.0,
    )

    /**
     * Study-row save/export feedback. [message] is shown verbatim in the
     * Study data dialog, so success and failure read the same way.
     */
    data class ValidationState(
        val saving: Boolean = false,
        val message: String? = null,
        val savedRows: Int = 0,
    )

    data class UiState(
        val screen: Screen = Screen.START,
        val photo: Bitmap? = null,
        /** The measurement outcome, drives the loading, result and error views. */
        val measure: MeasureState = MeasureState.Idle,
    )

    private val capture = ImageCaptureModule(app)
    private val analyzer = PoseAnalyzer(app)
    private val undistort = UndistortProcessor()
    private val sensorReader = SensorReader(app)
    private var analyzeJob: Job? = null
    /** Open burst stream; frames land here while the camera is still shooting. */
    private var burstFrames: Channel<ImageProxy>? = null

    private val history = MeasurementHistory(app)
    private val _validation = MutableStateFlow(ValidationState())
    val validation: StateFlow<ValidationState> = _validation
    // One photo, one row: saving the same result twice reuses its image and
    // must not write a duplicate CSV line.
    private var savedPhoto: Bitmap? = null
    private var savedImageName: String? = null
    private var savedRecordFor: Result? = null

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui

    private val isLoading: Boolean
        get() = _ui.value.measure is MeasureState.Loading

    // ------------------------------------------------------------------
    // Photo intake, decode, then measure, without an intermediate screen
    // ------------------------------------------------------------------

    fun onPhotoPicked(uri: Uri) {
        sensorReader.stop()
        analyzePhoto(decode = { capture.decodeUri(uri) })
    }

    fun onPhotoCaptured(proxy: ImageProxy) {
        val shutterPitchDeg = sensorReader.snapshot()?.pitchDeg ?: 0.0
        sensorReader.stop()
        analyzePhoto(
            decode = { capture.fromImageProxy(proxy) },
            closeAfterDecode = proxy::close,
            pitchAngleDeg = shutterPitchDeg,
        )
    }

    /**
     * Phase 2 multi-frame capture, pipelined. The shutter opens the stream and
     * then hands each frame over the moment it lands, so the decode →
     * undistort → measure of frame 1 runs while frame 2 is still being
     * captured. Frames are consumed one at a time, so only one full-size
     * bitmap is alive at a time; the first measured frame becomes the
     * displayed photo. [finishBurst] closes the stream, and the anchors of
     * every frame are median-filtered and solved once by
     * [PoseAnalyzer.solveFrames].
     */
    fun beginBurst(intrinsics: CameraIntrinsics?) {
        val shutterPitchDeg = sensorReader.snapshot()?.pitchDeg ?: 0.0
        sensorReader.stop()
        if (analyzeJob?.isActive == true) return
        val frames = Channel<ImageProxy>(Channel.UNLIMITED)
        burstFrames = frames
        // The screen stays on the viewfinder while the camera is still
        // exposing the burst: leaving now would unbind it mid-capture.
        analyzeJob = viewModelScope.launch {
            _ui.update { it.copy(measure = MeasureState.Loading(0)) }
            runBurst(frames, intrinsics, shutterPitchDeg)
        }
    }

    /** Queue one captured frame for the running burst; callable from the UI thread. */
    fun submitBurstFrame(proxy: ImageProxy) {
        val frames = burstFrames
        if (frames == null || frames.trySend(proxy).isFailure) {
            runCatching { proxy.close() }
        }
    }

    /** The burst is complete: close the stream so the solve can run. */
    fun finishBurst() {
        val frames = burstFrames ?: return
        burstFrames = null
        frames.close()
        // Success, failure or still running, the result surface is the only
        // way forward once the shutter burst is over.
        _ui.update { it.copy(screen = Screen.RESULT) }
    }

    /**
     * Create the pose model while the viewfinder is up. The camera calls this
     * the moment it binds, which keeps the model load off the shutter tap.
     */
    fun warmUpAnalyzer() {
        viewModelScope.launch { analyzer.warmUp() }
    }

    /**
     * Decode [decode] off the main thread and run the engine on the bitmap.
     * The loading screen appears before the decode starts, so the shutter feels
     * instant even when the JPEG is large.
     */
    private fun analyzePhoto(
        decode: () -> ImageCaptureModule.DecodedPhoto,
        closeAfterDecode: () -> Unit = {},
        pitchAngleDeg: Double = 0.0,
    ) {
        if (analyzeJob?.isActive == true) {
            closeAfterDecode()
            return
        }
        if (pitchAngleDeg == 0.0) sensorReader.stop()
        analyzeJob = viewModelScope.launch {
            _ui.update {
                it.copy(
                    screen = Screen.RESULT,
                    measure = MeasureState.Loading(0),
                )
            }

            val decoded = try {
                withContext(Dispatchers.IO) { decode() }
            } catch (c: CancellationException) {
                throw c
            } catch (e: MeasureMeException.ImageUnreadable) {
                Log.e("PipelineError", "Intake decode failed (unreadable image)", e)
                _ui.update { it.copy(measure = MeasureState.Error(IMAGE_CORRUPT_MESSAGE)) }
                return@launch
            } catch (t: Throwable) {
                Log.e("PipelineError", "Intake decode failed while reading the photo", t)
                _ui.update { it.copy(measure = MeasureState.Error(IMAGE_CORRUPT_MESSAGE)) }
                return@launch
            } finally {
                closeAfterDecode()
            }

            _ui.update { s ->
                // Rapid testing on mid-range phones: a fresh photo frees the
                // previous one immediately instead of waiting for GC.
                s.photo?.takeIf { it !== decoded.bitmap }?.recycle()
                s.copy(photo = decoded.bitmap)
            }
            runAnalysis(decoded.bitmap, pitchAngleDeg)
        }
    }

    /** Reopen the camera with a clean slate. */
    fun measureAgain() {
        if (isLoading) return
        analyzeJob?.cancel()
        resetValidation()
        dropPhoto()
        sensorReader.start()
        _ui.update { it.copy(screen = Screen.CAMERA, measure = MeasureState.Idle) }
    }

    /** "Measure Now" on the start screen → the camera. */
    fun beginMeasure() {
        if (isLoading) return
        analyzeJob?.cancel()
        resetValidation()
        sensorReader.start()
        _ui.update { it.copy(screen = Screen.CAMERA, measure = MeasureState.Idle) }
    }

    /** A new photo means a new row: clear the previous save message. */
    private fun resetValidation() {
        savedPhoto = null
        savedImageName = null
        savedRecordFor = null
        _validation.value = ValidationState(savedRows = _validation.value.savedRows)
    }

    /** Back from the camera → the start screen. The app only leaves from the
     * front door, so a stray back gesture on the viewfinder is recoverable.
     */
    fun backToStart() {
        if (isLoading) return
        analyzeJob?.cancel()
        sensorReader.stop()
        dropPhoto()
        _ui.update { it.copy(screen = Screen.START, measure = MeasureState.Idle) }
    }

    /** Measure an already-decoded bitmap (debug hooks and retries). */
    fun analyzeImage(bitmap: Bitmap, pitchAngleDeg: Double = 0.0) {
        if (analyzeJob?.isActive == true) return
        if (pitchAngleDeg == 0.0) sensorReader.stop()
        analyzeJob = viewModelScope.launch {
            _ui.update {
                it.copy(screen = Screen.RESULT, measure = MeasureState.Loading(0))
            }
            runAnalysis(bitmap, pitchAngleDeg)
        }
    }

    /** Leave the camera or result flow: drop the photo before it leaks. */
    private fun dropPhoto() {
        _ui.update { s ->
            s.photo?.recycle()
            s.copy(photo = null)
        }
    }

    private suspend fun runAnalysis(bitmap: Bitmap, pitchAngleDeg: Double = 0.0) {
        val outcome = try {
            analyzer.analyze(
                bitmap = bitmap,
                pitchAngleDeg = pitchAngleDeg,
                onStage = ::setLoadingStep,
            )
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Log.e("PipelineError", "Analysis failed while measuring the photo", t)
            _ui.update { it.copy(measure = MeasureState.Error(ANALYSIS_FAILED_MESSAGE)) }
            return
        }
        publishOutcome(outcome)
    }

    /**
     * Consume the burst as it arrives. Decode → undistort → measure runs once
     * per frame, in capture order, on the burst coroutine; the camera keeps
     * exposing the next frames meanwhile, that overlap is the pipelining.
     * A failed frame is non-fatal: four good frames still measure, and only a
     * completely unusable burst surfaces an error.
     */
    private suspend fun runBurst(
        frames: Channel<ImageProxy>,
        intrinsics: CameraIntrinsics?,
        pitchAngleDeg: Double,
    ) {
        try {
            runFrames(
                intrinsics = intrinsics,
                pitchAngleDeg = pitchAngleDeg,
                nextDecoded = { _ ->
                    val proxy = frames.receiveCatching().getOrNull()
                    if (proxy == null) {
                        // finishBurst closed the stream: the burst is complete.
                        FrameSource.End
                    } else {
                        try {
                            FrameSource.Decoded(capture.fromImageProxy(proxy))
                        } finally {
                            runCatching { proxy.close() }
                        }
                    }
                },
            )
        } finally {
            // Cancellation can leave frames queued and unread.
            while (true) {
                val leftover = frames.tryReceive().getOrNull() ?: break
                runCatching { leftover.close() }
            }
        }
    }

    /** One item of the burst stream: a decoded frame, or the end of the burst. */
    private sealed interface FrameSource {
        data class Decoded(val photo: ImageCaptureModule.DecodedPhoto) : FrameSource
        data object End : FrameSource
    }

    /**
     * The one burst loop, shared by the camera and the debug burst probe.
     * [nextDecoded] runs on [Dispatchers.IO] and suspends until the next frame
     * exists, so measuring frame N overlaps the capture of frame N+1; only one
     * full-size bitmap is alive at a time, and the per-frame anchors are
     * median-filtered by [PoseAnalyzer.solveFrames] after the stream ends.
     */
    private suspend fun runFrames(
        intrinsics: CameraIntrinsics?,
        pitchAngleDeg: Double,
        nextDecoded: suspend (Int) -> FrameSource,
    ) {
        val samples = ArrayList<PoseAnalyzer.FrameSample>(AppConstants.BURST_SIZE)
        var firstFailure: PoseAnalyzer.Outcome.Failure? = null
        var decodeFailed = false
        var display: Bitmap? = null
        var index = 0

        while (true) {
            val source = try {
                withContext(Dispatchers.IO) { nextDecoded(index) }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.e("PipelineError", "Burst frame decode failed", t)
                decodeFailed = true
                index++
                continue
            }
            val decoded = (source as? FrameSource.Decoded)?.photo ?: break
            index++

            // Undistort before either detector sees the pixels, so the
            // displayed photo and the measured geometry stay identical.
            val corrected = withContext(Dispatchers.Default) {
                undistort.undistort(decoded.bitmap, intrinsics, decoded.rotationDegrees)
            }
            val work = corrected ?: decoded.bitmap
            if (corrected != null && decoded.bitmap !== display) {
                decoded.bitmap.recycle()
            }
            if (display == null) {
                display = work
                _ui.update { s ->
                    s.photo?.takeIf { it !== work }?.recycle()
                    s.copy(photo = work)
                }
            }

            when (val frame = analyzer.analyzeFrame(work)) {
                is PoseAnalyzer.FrameOutcome.Success -> samples += frame.sample
                is PoseAnalyzer.FrameOutcome.Failed ->
                    if (firstFailure == null) firstFailure = frame.failure
            }
            if (work !== display) work.recycle()
        }

        if (samples.isEmpty()) {
            val failure = firstFailure
            val state = when {
                failure != null -> failureState(failure)
                decodeFailed -> MeasureState.Error(IMAGE_CORRUPT_MESSAGE)
                else -> MeasureState.Error(NO_PERSON_MESSAGE)
            }
            _ui.update { it.copy(measure = state) }
            return
        }

        val outcome = try {
            analyzer.solveFrames(samples, pitchAngleDeg, ::setLoadingStep)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Log.e("PipelineError", "Burst analysis failed while measuring the frames", t)
            _ui.update { it.copy(measure = MeasureState.Error(ANALYSIS_FAILED_MESSAGE)) }
            return
        }
        publishOutcome(outcome)
    }

    private fun setLoadingStep(step: Int) {
        _ui.update { s ->
            if (s.measure is MeasureState.Loading) {
                s.copy(measure = MeasureState.Loading(step))
            } else {
                s
            }
        }
    }

    private fun failureState(failure: PoseAnalyzer.Outcome.Failure): MeasureState = when (failure) {
        is PoseAnalyzer.Outcome.Failure.NoPerson ->
            MeasureState.Error(NO_PERSON_MESSAGE, NO_PERSON_HEADLINE)
        is PoseAnalyzer.Outcome.Failure.Unmeasurable -> MeasureState.Error(failure.message)
        is PoseAnalyzer.Outcome.Failure.Rejected ->
            MeasureState.Error(failure.rejection.userMessage, failure.rejection.headline)
    }

    private fun publishOutcome(outcome: PoseAnalyzer.Outcome) {
        _ui.update { s ->
            when (outcome) {
                is PoseAnalyzer.Outcome.Success -> {
                    // Keep the raw span for the Personal-calibration dialog:
                    // factor = actual height ÷ this number.
                    UserCalibration.recordMeasurement(
                        getApplication(),
                        outcome.rawPoseHeightCm.toFloat(),
                    )
                    s.copy(measure = MeasureState.Success(toResult(outcome)))
                }

                is PoseAnalyzer.Outcome.Failure.NoPerson ->
                    s.copy(measure = MeasureState.Error(NO_PERSON_MESSAGE, NO_PERSON_HEADLINE))

                is PoseAnalyzer.Outcome.Failure.Unmeasurable ->
                    s.copy(measure = MeasureState.Error(outcome.message))

                is PoseAnalyzer.Outcome.Failure.Rejected ->
                    s.copy(
                        measure = MeasureState.Error(
                            outcome.rejection.userMessage,
                            outcome.rejection.headline,
                        ),
                    )
            }
        }
    }

    /**
     * Build the display result from a real hybrid measurement. Every field is
     * derived from [PoseAnalyzer.Outcome.Success], nothing is a placeholder.
     */
    private fun toResult(o: PoseAnalyzer.Outcome.Success): Result = Result(
        heightCm = o.estimatedHeightCm.roundToInt(),
        marginCm = o.errorMarginCm,
        rawHeightCm = o.rawPoseHeightCm,
        scaleFactor = o.userScaleFactor,
        agreementWarning = o.agreementWarning,
        outlierConflict = o.outlierConflict,
        fallbackUsed = o.fallbackUsed,
        armExtended = o.armExtended,
        warning = o.warning,
        detectedReferenceLabel = o.referenceObject?.label,
        autoClassifiedObject = o.autoClassifiedObject,
        estimatedReferenceWidthCm = o.estimatedReferenceWidthCm,
        finalWidthUsedCm = o.finalWidthUsedCm,
        classificationMarginCm = o.classificationMarginCm,
        paperQuality = o.paperQuality,
        pitchAngleDeg = o.pitchAngleDeg,
    )

    // ------------------------------------------------------------------
    // Study validation, the Stamford CSV
    // ------------------------------------------------------------------

    /**
     * Save the photo plus one ground-truth row. The reference width is the
     * app's own auto-classified number: the operator types only the tape
     * height, never a reference size.
     */
    fun saveValidation(groundTruthText: String) {
        val state = _ui.value
        val result = (state.measure as? MeasureState.Success)?.result ?: return
        val photo = state.photo ?: return
        if (_validation.value.saving) return

        val groundTruth = groundTruthText.trim().replace(',', '.').toDoubleOrNull()
        if (groundTruth == null || groundTruth !in MIN_TRUTH_CM..MAX_TRUTH_CM) {
            _validation.value = _validation.value.copy(
                message = "Type the tape height in cm, like 171.5",
            )
            return
        }
        if (savedRecordFor == result) {
            _validation.value = _validation.value.copy(
                message = "That row is already saved. Take a new measurement to add another.",
            )
            return
        }

        _validation.value = _validation.value.copy(saving = true, message = null)
        viewModelScope.launch {
            val millis = System.currentTimeMillis()
            val fileName = if (savedPhoto === photo && savedImageName != null) {
                savedImageName!!
            } else {
                when (val saved = ValidationStorage.saveImage(
                    getApplication(),
                    photo,
                    millis,
                    MODE_LABEL,
                )) {
                    is ImageSaveResult.Success -> saved.fileName
                    is ImageSaveResult.Failure -> {
                        _validation.value = ValidationState(message = saved.message)
                        return@launch
                    }
                }
            }

            val record = MeasurementRecord(
                timestamp = validationTimestamp(millis),
                imageFileName = fileName,
                mode = MODE_LABEL,
                estimatedHeightCm = result.heightCm.toDouble(),
                rangeLowCm = (result.heightCm - result.marginCm).toDouble(),
                rangeHighCm = (result.heightCm + result.marginCm).toDouble(),
                groundTruthCm = groundTruth,
                autoClassifiedObject = result.autoClassifiedObject,
                estimatedObjectWidthCm = result.estimatedReferenceWidthCm,
                referenceWidthUsedCm = result.finalWidthUsedCm,
                fallbackUsed = result.fallbackUsed,
                pitchAngleDeg = result.pitchAngleDeg,
                referenceObjectDimensions = result.referenceObjectDimensions(),
            )

            val added = runCatching { history.add(record) }
            if (added.isFailure) {
                Log.e(TAG, "Could not write the validation row", added.exceptionOrNull())
                _validation.value = ValidationState(
                    message = "Saving the row failed. Export what's there and try again.",
                    savedRows = _validation.value.savedRows,
                )
                return@launch
            }
            savedPhoto = photo
            savedImageName = fileName
            savedRecordFor = result
            val rows = history.snapshot().size
            _validation.value = ValidationState(
                message = "Row $rows saved with photo $fileName",
                savedRows = rows,
            )
        }
    }

    /** Write every saved row to Downloads/MeasureMe_Data as one CSV. */
    fun exportValidationCsv() {
        if (_validation.value.saving) return
        _validation.value = _validation.value.copy(saving = true, message = null)
        viewModelScope.launch {
            val records = history.snapshot()
            when (val out = ValidationCsvExporter.export(getApplication(), records)) {
                is ExportResult.Success -> _validation.value = ValidationState(
                    message = "Exported ${records.size} rows to ${ValidationStorage.DISPLAY_FOLDER}/${out.fileName}",
                    savedRows = records.size,
                )
                is ExportResult.Failure -> _validation.value = ValidationState(
                    message = out.message,
                    savedRows = records.size,
                )
            }
        }
    }

    private fun Result.referenceObjectDimensions(): String? {
        val width = finalWidthUsedCm
        // Pose-only rows use no reference at all; say so rather than leaving
        // the evaluator a blank it has to guess at.
        if (width <= 0.0) return "Pose only (no reference used)"
        val standard = when (autoClassifiedObject) {
            "A4" -> "A4 21.0x29.7 cm"
            "Notebook" -> "A5 notebook 14.8x21.0 cm"
            "Wallet" -> "Wallet 11.0x8.5 cm"
            else -> null
        }
        return standard ?: String.format(java.util.Locale.US, "%.1f cm used", width)
    }

    // ------------------------------------------------------------------
    // Personal calibration, the user who knows their exact height gets a
    // personal scale factor (actual ÷ raw) applied to future measurements.
    // ------------------------------------------------------------------

    /**
     * Calibrate the app to the user's tape-measured height and re-measure the
     * current photo so the screen shows the calibrated number right away.
     * Returns the factor stored, or null when nothing could be calibrated.
     */
    fun applyPersonalCalibration(actualHeightCm: Float): Float? {
        if (isLoading) return null
        val factor = UserCalibration.calibrateTo(getApplication(), actualHeightCm)
        val photo = _ui.value.photo
        if (photo != null) {
            // The pipeline is deterministic, so re-running the same bitmap is
            // a cheap, honest refresh, and the factor is read from prefs at
            // analyze time, exactly where any future measurement reads it.
            analyzeImage(photo)
        }
        return factor
    }

    /** Revert to raw measurements (factor 1.0). */
    fun clearPersonalCalibration() {
        UserCalibration.clear(getApplication())
    }

    /** Set the study label stamped into the HeightCalc CSV line. */
    fun setStudySubjectId(id: String) {
        UserCalibration.setSubjectId(getApplication(), id)
    }

    // ------------------------------------------------------------------
    // DEBUG-ONLY entry points for automated on-device verification:
    //
    //   adb shell am start -n com.measureme.app/.MainActivity \
    //       --es debug_screen loading
    //   adb shell am start -n com.measureme.app/.MainActivity \
    //       --es debug_screen error
    //   adb shell am start -n com.measureme.app/.MainActivity \
    //       --es debug_photo /data/data/com.measureme.app/cache/photo1.jpg
    // ------------------------------------------------------------------

    fun debugJump(target: String) {
        when (target.lowercase()) {
            "camera" -> {
                analyzeJob?.cancel()
                _ui.update { it.copy(screen = Screen.CAMERA, measure = MeasureState.Idle) }
            }

            "loading" -> _ui.update {
                it.copy(screen = Screen.RESULT, measure = MeasureState.Loading(1))
            }

            "error" -> _ui.update {
                it.copy(
                    screen = Screen.RESULT,
                    measure = MeasureState.Error(WallReject.NO_SHEET.userMessage),
                )
            }

            "result" -> {
                val photo = _ui.value.photo
                if (photo != null) {
                    analyzeImage(photo)
                } else {
                    _ui.update {
                        it.copy(
                            screen = Screen.RESULT,
                            measure = MeasureState.Error(WallReject.NO_SHEET.userMessage),
                        )
                    }
                }
            }
        }
    }

    /**
     * DEBUG-ONLY: skip the engine and seed a fixed Success with the bundled
     * sample photo, so the result screen's count-up animation can be verified
     * on-device without a photo the sheet gate would reject.
     *
     *   adb shell am start -n com.measureme.app/.MainActivity \
     *       --es debug_result 1 [--ei debug_height 172] [--es debug_warning soft]
     */
    fun debugResult(heightCm: Int = DEBUG_HEIGHT_CM, softSheet: Boolean = false) {
        analyzeJob?.cancel()
        viewModelScope.launch {
            val photo = withContext(Dispatchers.IO) {
                runCatching { capture.decodeSample().bitmap }.getOrNull()
            }
            _ui.update { s ->
                if (photo != null && s.photo !== photo) s.photo?.recycle()
                s.copy(
                    screen = Screen.RESULT,
                    photo = photo ?: s.photo,
                    measure = MeasureState.Success(
                        Result(
                            heightCm = heightCm,
                            marginCm = if (softSheet) DEBUG_SOFT_MARGIN_CM else DEBUG_MARGIN_CM,
                            rawHeightCm = heightCm.toDouble(),
                            scaleFactor = 1f,
                            autoClassifiedObject = "A4",
                            finalWidthUsedCm = 21.0,
                            warning = if (softSheet) PaperQuality.SOFT.warning else null,
                        ),
                    ),
                )
            }
        }
    }

    fun debugPhoto(path: String) {
        Log.d(TAG, "debugPhoto: $path")
        analyzePhoto(
            decode = {
                if (path == "sample") {
                    capture.decodeSample()
                } else {
                    capture.decodeFile(java.io.File(path))
                }
            },
        )
    }

    /**
     * QA probe: run the real burst loop on a file decoded five times. Proves
     * decode → undistort → per-frame analysis → median → solve on-device
     * without needing a live camera subject.
     */
    fun debugBurst(path: String) {
        Log.d(TAG, "debugBurst: $path")
        if (analyzeJob?.isActive == true) return
        val intrinsics = CameraIntrinsicsReader.read(getApplication())
        analyzeJob = viewModelScope.launch {
            _ui.update {
                it.copy(screen = Screen.RESULT, measure = MeasureState.Loading(0))
            }
            val file = java.io.File(path)
            runFrames(
                intrinsics = intrinsics,
                pitchAngleDeg = 0.0,
                nextDecoded = { index ->
                    if (index >= AppConstants.BURST_SIZE) {
                        FrameSource.End
                    } else {
                        FrameSource.Decoded(capture.decodeFile(file))
                    }
                },
            )
        }
    }

    /**
     * QA probe: run the OpenCV sheet detector alone on an image file and log
     * the corners found under the "SheetProbe" tag, so white-on-white and
     * watermark cases can be proven on-device without running the whole
     * pipeline. DEBUG builds only; `adb logcat -s SheetProbe` to read it.
     */
    fun debugSheetProbe(path: String) {
        viewModelScope.launch {
            try {
                val decoded = withContext(Dispatchers.IO) {
                    capture.decodeFile(java.io.File(path))
                }
                val probeDetector = com.measureme.app.capture.A4Detector()
                val corners = probeDetector.detect(decoded.bitmap)
                decoded.bitmap.recycle()
                val found = corners != null
                Log.i(
                    "SheetProbe",
                    "${java.io.File(path).name}: detection=${if (found) "OK" else "NULL"} " +
                        "corners=${corners?.joinToString(", ") ?: "none"}",
                )
            } catch (t: Throwable) {
                Log.e("SheetProbe", "probe failed on $path", t)
            }
        }
    }

    override fun onCleared() {
        analyzer.close()
        super.onCleared()
    }

    companion object {
        private const val TAG = "MeasureMe"

        private const val NO_PERSON_MESSAGE =
            "We couldn't find you in that photo. Get your whole body in the frame and try again."

        private const val NO_PERSON_HEADLINE = "We couldn't find you."

        private const val IMAGE_CORRUPT_MESSAGE =
            "That image won't open. Try another one."

        private const val ANALYSIS_FAILED_MESSAGE =
            "The measurement didn't finish. Try another photo."

        /** Sanity band for a tape-measured adult height; rejects typos. */
        private const val MIN_TRUTH_CM = 50.0
        private const val MAX_TRUTH_CM = 250.0

        /** Mode label used in the CSV and the saved photo's file name. */
        private const val MODE_LABEL = "Auto"

        /** Fixed height and margin the debug_result intent seeds. */
        private const val DEBUG_HEIGHT_CM = 172
        private const val DEBUG_MARGIN_CM = 3
        private const val DEBUG_SOFT_MARGIN_CM = 5
    }
}

/**
 * Centimetres → feet and inches, rounded to the nearest whole inch
 * (159f → "5 ft 3 in"). Inches that round up to 12 carry into the next
 * foot (182.7f → "6 ft 0 in").
 */
fun cmToFtIn(cm: Float): String {
    val totalInches = cm / 2.54f
    var feet = floor(totalInches / 12).toInt()
    var inches = round(totalInches % 12).toInt()
    if (inches == 12) {
        feet += 1
        inches = 0
    }
    return "$feet ft $inches in"
}
