package com.measureme.app.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Build
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.core.Preview as CameraPreviewUseCase
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.ViewPort
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.doOnLayout
import com.google.common.util.concurrent.ListenableFuture
import com.measureme.app.capture.CameraIntrinsicsReader
import com.measureme.app.capture.PreviewRefAnalyzer
import com.measureme.app.capture.RefState
import com.measureme.app.detect.LiveFramingAnalyzer
import com.measureme.app.pipeline.AppConstants
import com.measureme.app.pipeline.CameraIntrinsics
import com.measureme.app.pipeline.FramingGuide
import com.measureme.app.pipeline.FramingState
import com.measureme.app.pipeline.PaperQuality
import com.measureme.app.ui.components.MmIconButton
import com.measureme.app.ui.components.MmShutterButton
import com.measureme.app.ui.icons.MmIcons
import com.measureme.app.ui.theme.MeasureMeTheme
import com.measureme.app.ui.theme.Mm
import com.measureme.app.ui.theme.MmType
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max
import kotlin.math.roundToInt

private const val TAG = "CameraScreen"

/** Analyse one frame in [LIVE_ANALYSIS_STRIDE]; the rest are shown live only. */
private const val LIVE_ANALYSIS_STRIDE = 6

/** Long edge of the frame handed to pose + sheet detection. */
private const val LIVE_ANALYSIS_DIM = 640

/**
 * The camera: a full-bleed CameraX preview with a floating paper card at the
 * bottom. The preview carries no drawn overlays and no inset padding; the
 * controls know about the safe drawing area, and the card floats off every
 * edge with its own margin.
 *
 * Preview and capture are bound as one [UseCaseGroup] with the preview's
 * [ViewPort], so the still and the viewfinder share one field of view.
 */
@Composable
fun CameraScreen(
    /** Fired once the camera is bound: the caller loads the pose model here. */
    onCameraReady: () -> Unit,
    /** The shutter went down; the burst opens with this camera's intrinsics. */
    onBurstStart: (CameraIntrinsics?) -> Unit,
    /** One frame, handed over the instant it lands so its analysis can start. */
    onBurstFrame: (ImageProxy) -> Unit,
    /** No more frames: whatever was captured is solved as a burst. */
    onBurstEnd: () -> Unit,
    onPhotoPicked: (android.net.Uri) -> Unit,
) {
    val context = LocalContext.current
    // Factory calibration is read once per camera session. A device that
    // does not publish it returns null and the pipeline skips undistortion.
    val intrinsics = remember(context) { CameraIntrinsicsReader.read(context) }
    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri -> uri?.let(onPhotoPicked) }
    // ---- camera permission ------------------------------------------------
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> hasCameraPermission = granted }
    LaunchedEffect(Unit) {
        if (!hasCameraPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    // ---- CameraX wiring ----------------------------------------------------
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember(context) {
        PreviewView(context).apply {
            // TextureView renders correctly inside Compose and under overlays;
            // SurfaceView can appear black when it sits under the app window.
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var cameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var capturing by remember { mutableStateOf(false) }
    // The bind effect must not restart when the callback's identity changes on
    // a recomposition, so read the current lambda at call time.
    val onReady = rememberUpdatedState(onCameraReady)

    // ---- live framing + paper gate -----------------------------------------
    // One analysis stream feeds both overlays, so a frame is decoded once and
    // the brackets and the paper verdict share geometry. State is written only
    // on a transition, which keeps recomposition off the camera's frame path.
    var refState by remember { mutableStateOf<RefState>(RefState.Searching) }
    var framingState by remember { mutableStateOf(FramingState.TOO_FAR) }
    // The floating paper card covers the lower part of the feed; the bracket
    // zone is kept above it so all four corners stay visible.
    var cardHeightPx by remember { mutableStateOf(0f) }
    val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val framingAnalyzer = remember(context) { LiveFramingAnalyzer(context) }
    val refAnalyzer = remember {
        PreviewRefAnalyzer { state -> mainExecutor.execute { refState = state } }
    }

    LaunchedEffect(hasCameraPermission, previewView, lifecycleOwner) {
        if (!hasCameraPermission) {
            cameraProvider?.unbindAll()
            imageCapture = null
            return@LaunchedEffect
        }
        try {
            val provider = ProcessCameraProvider.getInstance(context).awaitFuture(context)
            cameraProvider = provider

            val preview = CameraPreviewUseCase.Builder().build().apply {
                setSurfaceProvider(previewView.surfaceProvider)
            }
            val capture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .build()

            // Live analysis frames: decoded once, then fanned out to the
            // framing rule and the sheet gate on the analysis thread.
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
            var analysedFrames = 0
            analysis.setAnalyzer(analysisExecutor) { proxy ->
                try {
                    if (analysedFrames++ % LIVE_ANALYSIS_STRIDE == 0) {
                        val frame = proxy.uprightBitmap()
                        if (frame != null) {
                            val scaled = frame.downscaled(LIVE_ANALYSIS_DIM)
                            try {
                                val framing = framingAnalyzer.analyze(scaled)
                                refAnalyzer.onFrame(scaled, scaled.width, scaled.height, 0)
                                mainExecutor.execute {
                                    if (framing != framingState) framingState = framing
                                }
                            } finally {
                                if (scaled !== frame) scaled.recycle()
                                frame.recycle()
                            }
                        }
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "Live analysis frame failed", t)
                } finally {
                    proxy.close()
                }
            }

            // One field of view for preview and still. Wait for the PreviewView
            // to be laid out so viewPort is non-null; if it is still null, bind
            // without an explicit viewport rather than failing the camera.
            val viewPort = previewView.awaitViewPort()
            val groupBuilder = UseCaseGroup.Builder()
                .addUseCase(preview)
                .addUseCase(capture)
                .addUseCase(analysis)
            if (viewPort != null) groupBuilder.setViewPort(viewPort)

            provider.unbindAll()
            provider.bindToLifecycle(
                lifecycleOwner,
                CameraSelector.DEFAULT_BACK_CAMERA,
                groupBuilder.build(),
            )
            imageCapture = capture
            cameraError = null
            capturing = false
            // The viewfinder is live: load the pose model now, while the user
            // is still framing, rather than on the shutter tap.
            onReady.value()
        } catch (t: Throwable) {
            imageCapture = null
            cameraError = "Camera unavailable. Try again."
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            cameraProvider?.unbindAll()
            // Close the pose model ON the analysis thread, after any frame
            // already in flight: MediaPipe must not be closed mid-detect.
            analysisExecutor.execute { framingAnalyzer.close() }
            analysisExecutor.shutdown()
        }
    }

    // ---- dark preview, light card: opposite icon appearances ---------------
    val view = LocalView.current
    val activity = context as? Activity
    DisposableEffect(activity, view) {
        val window = activity?.window
        if (window == null) {
            onDispose { }
        } else {
            val controller = WindowCompat.getInsetsController(window, view)
            val previousStatus = controller.isAppearanceLightStatusBars
            val previousNavigation = controller.isAppearanceLightNavigationBars
            val previousContrast =
                if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced else null
            // Some 3-button bars are opaque and ignore a transparent window
            // colour, so tint the bar to the sheet fill. The card floats above
            // that strip, and the dark icons stay legible.
            @Suppress("DEPRECATION")
            val previousNavigationColor = window.navigationBarColor
            controller.isAppearanceLightStatusBars = false
            controller.isAppearanceLightNavigationBars = true
            if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
            @Suppress("DEPRECATION")
            window.navigationBarColor = Mm.Sheet.toArgb()
            onDispose {
                controller.isAppearanceLightStatusBars = previousStatus
                controller.isAppearanceLightNavigationBars = previousNavigation
                if (Build.VERSION.SDK_INT >= 29 && previousContrast != null) {
                    window.isNavigationBarContrastEnforced = previousContrast
                }
                @Suppress("DEPRECATION")
                window.navigationBarColor = previousNavigationColor
            }
        }
    }

    val shutter: () -> Unit = {
        val capture = imageCapture
        if (capture != null && !capturing) {
            capturing = true
            // Pipelined burst: each frame leaves for the ViewModel the moment
            // it is exposed, so frame 1 is already being decoded and measured
            // while frame 2 is still being captured. The ViewModel owns every
            // proxy from here on and closes it after decoding.
            onBurstStart(intrinsics)
            var capturedFrames = 0

            fun captureNext() {
                capture.takePicture(
                    ContextCompat.getMainExecutor(context),
                    object : ImageCapture.OnImageCapturedCallback() {
                        override fun onCaptureSuccess(image: ImageProxy) {
                            if (image.width <= 0 || image.height <= 0) {
                                runCatching { image.close() }
                                capturing = false
                                onBurstEnd()
                                cameraError = "That frame came back empty. Try again."
                                return
                            }
                            onBurstFrame(image)
                            capturedFrames++
                            if (capturedFrames >= AppConstants.BURST_SIZE) {
                                capturing = false
                                onBurstEnd()
                            } else {
                                captureNext()
                            }
                        }

                        override fun onError(exception: ImageCaptureException) {
                            Log.w(TAG, "Burst frame ${capturedFrames + 1} failed", exception)
                            capturing = false
                            // Whatever already landed still measures: end the
                            // stream so the burst is not left hanging.
                            onBurstEnd()
                            cameraError = "The shot failed. Try again, or pick a photo."
                        }
                    },
                )
            }
            captureNext()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        CameraPreview(previewView = previewView, modifier = Modifier.fillMaxSize())

        // Brackets + hint sit above the feed and below the notice, so the
        // guidance stays visible while permission/error copy remains readable.
        FramingOverlay(
            state = framingState,
            bottomInsetPx = cardHeightPx,
            modifier = Modifier.fillMaxSize(),
        )

        CameraNotice(
            hasCameraPermission = hasCameraPermission,
            cameraError = cameraError,
            onAllowCamera = { permissionLauncher.launch(Manifest.permission.CAMERA) },
            modifier = Modifier.align(Alignment.Center),
        )

        ReferenceCard(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .onSizeChanged { cardHeightPx = it.height.toFloat() },
            onGallery = {
                photoPicker.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                )
            },
            // Rule: the shutter unlocks only when the body fills the framing
            // window AND the sheet passed the Good/Soft paper check.
            shutterEnabled = imageCapture != null &&
                hasCameraPermission &&
                !capturing &&
                framingState == FramingState.GOOD &&
                refState is RefState.Locked &&
                (refState as? RefState.Locked)?.paperQuality != PaperQuality.HARD,
            onShutter = shutter,
        )
    }
}

/**
 * All camera UI that floats above the preview: the permission / error notice.
 * Extracted so it can be previewed without CameraX.
 */
@Composable
private fun CameraNotice(
    hasCameraPermission: Boolean,
    cameraError: String?,
    onAllowCamera: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (cameraError == null && hasCameraPermission) return
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 96.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            cameraError ?: "Camera is off. Turn it on, or pick a photo instead.",
            style = MmType.body.copy(color = Mm.Surface),
            textAlign = TextAlign.Center,
        )
        if (!hasCameraPermission) {
            Spacer(Modifier.height(12.dp))
            TextButton(onClick = onAllowCamera) {
                Text("Allow camera", style = MmType.button.copy(color = Mm.Accent))
            }
        }
    }
}

/** Full-bleed preview. No padding, no insets; guidance is a sibling layer. */
@Composable
private fun CameraPreview(previewView: PreviewView, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { previewView },
        modifier = modifier,
    )
}

/**
 * The live framing layer: four corner brackets around the 55–85 % zone and
 * the one instruction that fits the current state. Drawn in Compose, so the
 * overlay adds no dependency and no bitmap of its own.
 */
@Composable
private fun FramingOverlay(
    state: FramingState,
    bottomInsetPx: Float = 0f,
    modifier: Modifier = Modifier,
) {
    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) {
            // Compose within the part of the feed the card does not cover; on
            // very short screens keep at least a third of the height usable.
            val availableHeight = (size.height - bottomInsetPx)
                .coerceAtLeast(size.height * 0.35f)
            val zoneWidth = size.width * 0.72f
            val zoneHeight = availableHeight * 0.74f
            val left = (size.width - zoneWidth) / 2f
            val top = (availableHeight - zoneHeight) / 2f
            val right = left + zoneWidth
            val bottom = top + zoneHeight
            val arm = 30.dp.toPx()
            val stroke = 3.dp.toPx()
            val colour = Color.White.copy(alpha = 0.82f)

            fun corner(x: Float, y: Float, hx: Float, vy: Float) {
                drawLine(colour, Offset(x, y), Offset(x + hx, y), stroke, StrokeCap.Round)
                drawLine(colour, Offset(x, y), Offset(x, y + vy), stroke, StrokeCap.Round)
            }
            corner(left, top, arm, arm)
            corner(right, top, -arm, arm)
            corner(left, bottom, arm, -arm)
            corner(right, bottom, -arm, -arm)
        }

        // A standard Material 3 Surface that wraps its own width and height:
        // no hardcoded size, so the instruction can never clip. The wrapper
        // uses systemBarsPadding so the pill sits below the status bar.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding(),
        ) {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 14.dp)
                    .wrapContentWidth(),
                shape = RoundedCornerShape(percent = 50),
                color = Color.Black.copy(alpha = 0.62f),
                contentColor = Color.White,
                tonalElevation = 0.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(6.dp)
                            .clip(RoundedCornerShape(percent = 50))
                            .background(if (state == FramingState.GOOD) Mm.Success else Mm.Warning),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = state.hint,
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                        maxLines = 2,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// ReferenceCard, the floating paper card
// ---------------------------------------------------------------------------

/** The three reference objects the auto-classifier understands. */
private val ReferenceBadges: List<Pair<String, ImageVector>> = listOf(
    "A4 sheet" to MmIcons.Page,
    "Notebook" to MmIcons.Notebook,
    "Wallet" to MmIcons.Wallet,
)

/**
 * A floating paper card: the three reference icons, the single instruction,
 * then gallery + shutter. The card owns the bottom inset and keeps a 12 dp
 * margin, so it never touches the screen edge.
 */
@Composable
private fun ReferenceCard(
    onGallery: () -> Unit,
    shutterEnabled: Boolean,
    onShutter: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(28.dp)
    Column(
        modifier
            .fillMaxWidth()
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(
                    WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal,
                ),
            )
            .padding(12.dp) // floats off the edges
            .shadow(
                24.dp,
                shape,
                clip = false,
                ambientColor = Color.Black.copy(alpha = 0.25f),
                spotColor = Color.Black.copy(alpha = 0.35f),
            )
            .clip(shape)
            .background(Mm.Surface.copy(alpha = 0.94f))
            .border(1.dp, Mm.Line, shape)
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Static reference row: the classifier chooses the object from the
        // captured photo, so these are illustrations, not controls.
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterHorizontally),
        ) {
            ReferenceBadges.forEach { (label, icon) ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Mm.Paper)
                            .border(1.dp, Mm.Line, RoundedCornerShape(16.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = Mm.Ink,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = label,
                        style = MmType.rangeCaption.copy(color = Mm.Ink2),
                    )
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        Text(
            text = "Hold an A4 sheet, wallet, or notebook flat against your chest and fill the frame",
            style = MmType.body.copy(color = Mm.Ink),
            textAlign = TextAlign.Center,
        )

        Spacer(Modifier.height(20.dp))

        // Gallery + shutter. The two weight(1f) boxes keep the shutter
        // optically centred: the gallery control sits at the leading edge,
        // and the mirror side balances it.
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                MmIconButton(
                    icon = MmIcons.ImagePlus,
                    contentDescription = "Upload image",
                    onClick = onGallery,
                    size = 48.dp,
                )
            }
            MmShutterButton(enabled = shutterEnabled, onClick = onShutter)
            Box(Modifier.weight(1f))
        }
    }
}

/** ListenableFuture → coroutine, without adding guava-coroutines to the deps. */
private suspend fun <T> ListenableFuture<T>.awaitFuture(context: Context): T =
    suspendCancellableCoroutine { cont ->
        addListener(
            {
                try {
                    cont.resume(get())
                } catch (e: ExecutionException) {
                    cont.resumeWithException(e.cause ?: e)
                } catch (t: Throwable) {
                    cont.resumeWithException(t)
                }
            },
            ContextCompat.getMainExecutor(context),
        )
    }

/** Wait one layout pass for the PreviewView, then read its viewport. */
private suspend fun PreviewView.awaitViewPort(): ViewPort? =
    suspendCancellableCoroutine { cont ->
        doOnLayout {
            if (cont.isActive) cont.resume(viewPort)
        }
    }

/**
 * RGBA_8888 analysis frame → upright bitmap. Rows carry a padded stride, so
 * the padded bitmap is copied whole and then cropped to the real width; the
 * CameraX rotation hint turns it upright so the head→feet fraction is measured
 * on the same vertical axis the user sees.
 */
private fun ImageProxy.uprightBitmap(): Bitmap? {
    val plane = planes.firstOrNull() ?: return null
    val pixelStride = plane.pixelStride
    val rowStride = plane.rowStride
    if (pixelStride <= 0 || rowStride <= 0 || width <= 0 || height <= 0) return null

    val rowPadding = rowStride - pixelStride * width
    val paddedWidth = width + rowPadding / pixelStride
    val raw = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888)
    plane.buffer.rewind()
    raw.copyPixelsFromBuffer(plane.buffer)

    val cropped = if (paddedWidth == width) {
        raw
    } else {
        Bitmap.createBitmap(raw, 0, 0, width, height).also { raw.recycle() }
    }

    val rotation = imageInfo.rotationDegrees
    if (rotation == 0) return cropped
    val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
    val upright = Bitmap.createBitmap(cropped, 0, 0, cropped.width, cropped.height, matrix, true)
    if (upright !== cropped) cropped.recycle()
    return upright
}

/** Downscale to a long edge of [maxDim]; returns the input when it is smaller. */
private fun Bitmap.downscaled(maxDim: Int): Bitmap {
    val longEdge = max(width, height)
    if (longEdge <= maxDim) return this
    val scale = maxDim.toFloat() / longEdge
    return Bitmap.createScaledBitmap(
        this,
        (width * scale).roundToInt().coerceAtLeast(1),
        (height * scale).roundToInt().coerceAtLeast(1),
        true,
    )
}

@Preview(showSystemUi = true, name = "Camera card", widthDp = 390, heightDp = 844)
@Composable
private fun CameraCardPreview() {
    MeasureMeTheme {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF1C1C1E)),
        ) {
            ReferenceCard(
                onGallery = {},
                shutterEnabled = true,
                onShutter = {},
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}
