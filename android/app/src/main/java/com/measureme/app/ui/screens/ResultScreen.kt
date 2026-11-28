package com.measureme.app.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.measureme.app.MeasureMeViewModel
import com.measureme.app.R
import com.measureme.app.pipeline.PaperQuality
import com.measureme.app.UserCalibration
import com.measureme.app.ui.components.MmIconButton
import com.measureme.app.ui.components.PaperCard
import com.measureme.app.ui.components.PaperPillButton
import com.measureme.app.ui.components.ResultSceneBackground
import com.measureme.app.ui.components.rememberReducedMotion
import com.measureme.app.ui.icons.MmIcons
import com.measureme.app.ui.theme.Mm
import com.measureme.app.ui.theme.MmSpace
import com.measureme.app.ui.theme.MmType
import com.measureme.app.ui.theme.MeasureMeTheme
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The answer as a height portrait: one point estimate and a physical tape in
 * the top band, the captured person filling the page below, and the only
 * primary action ([PaperPillButton] "Measure again") at the bottom.
 *
 * The scene is painted once behind everything. The reading and tape share the
 * top band; the photo gets all the remaining height with [ContentScale.Fit],
 * so the head and feet stay inside the frame no matter the camera aspect.
 * Nothing in the photo is interactive.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResultScreen(
    result: MeasureMeViewModel.Result,
    photo: Bitmap?,
    onMeasureAgain: () -> Unit,
    onApplyCalibration: (Float) -> Float?,
    onClearCalibration: () -> Unit,
    onSaveSubjectId: (String) -> Unit,
    validationMessage: String? = null,
    savedRows: Int = 0,
    onSaveValidation: (String) -> Unit = {},
    onExportCsv: () -> Unit = {},
) {
    var unit by rememberSaveable { mutableStateOf(HeightUnit.Cm) }
    var showDetails by rememberSaveable { mutableStateOf(false) }
    var showCalibration by rememberSaveable { mutableStateOf(false) }
    var showStudyData by rememberSaveable { mutableStateOf(false) }

    val context = LocalContext.current
    val ui = ResultUiState(
        estCm = result.heightCm,
        marginCm = result.marginCm,
        unit = unit,
    )
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()

    fun openFromSheet(action: () -> Unit) {
        scope.launch {
            runCatching { sheetState.hide() }
            showDetails = false
            action()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Mm.Paper),
    ) {
        ResultSceneBackground()

        val hasWarning =
            result.fallbackUsed ||
                result.outlierConflict ||
                result.agreementWarning ||
                result.armExtended ||
                result.paperQuality == PaperQuality.SOFT ||
                !result.warning.isNullOrBlank()

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            // The reading and tape stay a fixed, generous band at the top; the
            // photo takes every dp that is left. The band follows the screen
            // height so short phones do not lose their photo area.
            val topHeight = (maxHeight * 0.25f).coerceIn(190.dp, 220.dp)

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .systemBarsPadding()
                    .padding(horizontal = MmSpace.Screen)
                    .padding(top = MmSpace.Gap, bottom = MmSpace.Gap),
            ) {
                // ---- unit + details --------------------------------------
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "MeasureMe",
                        style = MmType.wordmark,
                        maxLines = 1,
                    )
                    Spacer(Modifier.weight(1f))
                    MmIconButton(
                        icon = MmIcons.Info,
                        contentDescription = "Details",
                        onClick = { showDetails = true },
                    )
                    Spacer(Modifier.width(MmSpace.XS))
                    UnitToggle(
                        selected = unit,
                        onSelect = { unit = it },
                    )
                }

                Spacer(Modifier.height(MmSpace.XS))

                // ---- point estimate + tape --------------------------------
                ReadingHeader(
                    ui = ui,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(topHeight),
                )

                Spacer(Modifier.height(MmSpace.SM))

                // ---- the photo, fitted, never cropped ---------------------
                PhotoStage(
                    photo = photo,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                )

                Spacer(Modifier.height(MmSpace.Gap))

                // The soft paper tier is a yellow warning, not a quiet note:
                // the reading is valid, it just claims a wider range. A real
                // Material 3 card that wraps its own height, with no maxLines,
                // so the sentence can never clip.
                if (result.paperQuality == PaperQuality.SOFT) {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .wrapContentHeight(),
                        colors = CardDefaults.cardColors(
                            containerColor = Mm.WarningContainer,
                            contentColor = Mm.WarningInk,
                        ),
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        Text(
                            text = explanationFor(result),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                            color = Mm.WarningInk,
                        )
                    }
                } else {
                    Text(
                        text = explanationFor(result),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (hasWarning) Mm.WarningInk else Mm.Ink2,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Spacer(Modifier.height(MmSpace.Gap))

                PaperPillButton(
                    label = "Measure again",
                    onClick = onMeasureAgain,
                    modifier = Modifier.fillMaxWidth(),
                    filled = true,
                    textStyle = MmType.button.copy(fontSize = 17.sp, lineHeight = 22.sp),
                    minHeight = 56.dp,
                )
            }
        }
    }

    if (showDetails) {
        ModalBottomSheet(
            onDismissRequest = { showDetails = false },
            sheetState = sheetState,
            containerColor = Mm.Surface,
            contentColor = Mm.Ink,
            scrimColor = Mm.Ink.copy(alpha = 0.32f),
            tonalElevation = 0.dp,
            shape = RoundedCornerShape(
                topStart = 28.dp,
                topEnd = 28.dp,
                bottomStart = 0.dp,
                bottomEnd = 0.dp,
            ),
            dragHandle = {
                Box(
                    Modifier
                        .padding(top = 10.dp, bottom = 6.dp)
                        .width(40.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(Mm.Ink.copy(alpha = 0.18f)),
                )
            },
        ) {
            DetailsSheet(
                result = result,
                savedRows = savedRows,
                onClose = {
                    scope.launch {
                        runCatching { sheetState.hide() }
                        showDetails = false
                    }
                },
                onCalibrate = { openFromSheet { showCalibration = true } },
                onStudy = { openFromSheet { showStudyData = true } },
            )
        }
    }

    if (showCalibration) {
        CalibrationDialog(
            currentHeightCm = UserCalibration.personalHeightCm(context),
            lastRawHeightCm = UserCalibration.lastRawHeightCm(context),
            currentSubjectId = UserCalibration.subjectId(context),
            onApply = onApplyCalibration,
            onClear = onClearCalibration,
            onSaveSubjectId = onSaveSubjectId,
            onDismiss = { showCalibration = false },
        )
    }

    if (showStudyData) {
        StudyDataDialog(
            message = validationMessage,
            savedRows = savedRows,
            onSave = onSaveValidation,
            onExport = onExportCsv,
            onDismiss = { showStudyData = false },
        )
    }
}

// ---------------------------------------------------------------------------
// State
// ---------------------------------------------------------------------------

/** The display unit behind the pill toggle. The ruler itself stays metric. */
private enum class HeightUnit(val label: String) {
    Cm("cm"),
    Ft("ft"),
}

/**
 * The exact numbers the screen composes from. The measurement model supplies
 * the point estimate and its symmetric margin; the screen never shows a range.
 */
private data class ResultUiState(
    val estCm: Int,
    val marginCm: Int,
    val unit: HeightUnit,
)

// ---------------------------------------------------------------------------
// Reading band: point estimate on the left, physical tape on the right
// ---------------------------------------------------------------------------

@Composable
private fun ReadingHeader(
    ui: ResultUiState,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val inspection = LocalInspectionMode.current
    val reduced = rememberReducedMotion()
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }

    val visible = inspection || entered
    val marker by animateFloatAsState(
        targetValue = if (visible) ui.estCm.toFloat() else 0f,
        animationSpec = if (reduced || inspection) {
            snap()
        } else {
            tween(durationMillis = 700, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f))
        },
        label = "rulerMarker",
    )
    val heroAlphaRaw by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = if (reduced || inspection) snap() else tween(350),
        label = "heroText",
    )
    val heroAlpha = if (inspection) 1f else heroAlphaRaw

    // The digits and the needle share one curve and one duration, so the
    // number counts up and the marker rises into place on the same frame.
    val revealRaw by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = if (reduced || inspection) {
            snap()
        } else {
            tween(durationMillis = 700, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f))
        },
        label = "heroReveal",
    )
    val reveal = if (inspection || reduced) 1f else revealRaw
    // contentDescription below keeps the final value, so TalkBack announces
    // the measurement once instead of every intermediate centimetre.
    val shownCm = countUpCm(ui.estCm, reveal)

    BoxWithConstraints(
        modifier = modifier.clearAndSetSemantics {
            contentDescription = readingContentDescription(ui)
        },
    ) {
        val bandHeight = maxHeight
        val rulerMax = rulerMaxCm(ui.estCm)
        val dpPerCm = bandHeight / rulerMax.toFloat()
        val heroSize = heroFontSize(
            isFt = ui.unit == HeightUnit.Ft,
            compact = bandHeight < 205.dp,
            fontScale = density.fontScale,
        )

        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = MmSpace.Gap)
                    .graphicsLayer { alpha = heroAlpha },
            ) {
                Text(
                    text = "Estimated height \u00B7 ${ui.unit.label}",
                    style = MmType.label.copy(
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        letterSpacing = 0.08.em,
                        color = Mm.Ink2,
                    ),
                    maxLines = 1,
                )

                Spacer(Modifier.height(2.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = readingText(ui, shownCm),
                        style = MmType.resultNumberPrecision.copy(
                            fontSize = heroSize,
                            lineHeight = heroSize,
                            color = Mm.Ink,
                            fontFeatureSettings = "tnum, lnum",
                        ),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Clip,
                        modifier = Modifier.alignByBaseline(),
                    )
                    if (ui.unit == HeightUnit.Cm) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "cm",
                            style = MmType.resultUnit,
                            maxLines = 1,
                            modifier = Modifier.alignByBaseline(),
                        )
                    }
                }

                Spacer(Modifier.height(4.dp))

                Text(
                    text = marginText(ui),
                    style = MmType.body2.copy(color = Mm.Ink2),
                    maxLines = 1,
                )
            }

            Ruler(
                ui = ui,
                rulerMax = rulerMax,
                scaleHeight = bandHeight,
                dpPerCm = dpPerCm,
                markerCm = if (inspection) ui.estCm.toFloat() else marker,
                modifier = Modifier
                    .width(64.dp)
                    .height(bandHeight),
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Photo stage: the full captured frame, fitted, never cropped
// ---------------------------------------------------------------------------

@Composable
private fun PhotoStage(
    photo: Bitmap?,
    modifier: Modifier = Modifier,
) {
    val inspection = LocalInspectionMode.current
    val reduced = rememberReducedMotion()
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }

    val progressRaw by animateFloatAsState(
        targetValue = if (inspection || entered) 1f else 0f,
        animationSpec = if (reduced || inspection) snap() else tween(350),
        label = "photo",
    )
    val progress = if (inspection) 1f else progressRaw
    val shape = RoundedCornerShape(28.dp)

    Box(
        modifier = modifier
            .graphicsLayer {
                alpha = progress
                translationY = (1f - progress) * 20.dp.toPx()
            }
            .shadow(
                elevation = 24.dp,
                shape = shape,
                clip = false,
                ambientColor = Mm.Ink.copy(alpha = 0.12f),
                spotColor = Mm.Ink.copy(alpha = 0.16f),
            )
            .clip(shape)
            .background(Mm.Inset)
            .border(1.dp, Mm.Ink.copy(alpha = 0.08f), shape)
            .clearAndSetSemantics {
                contentDescription = "Captured photo, full frame from head to feet"
            },
        contentAlignment = Alignment.Center,
    ) {
        if (photo != null) {
            val image = remember(photo) { photo.asImageBitmap() }
            Image(
                bitmap = image,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
            )
        } else {
            Text(text = "No photo", style = MmType.caption)
        }
    }
}

@Composable
private fun Ruler(
    ui: ResultUiState,
    rulerMax: Int,
    scaleHeight: Dp,
    dpPerCm: Dp,
    markerCm: Float,
    modifier: Modifier = Modifier,
) {
    val labels = remember(ui.unit, rulerMax) {
        if (ui.unit == HeightUnit.Cm) {
            (50..rulerMax step 50).map { value -> "$value" to value.toFloat() }
        } else {
            (1..(rulerMax / CM_PER_FOOT).toInt()).map { feet ->
                "$feet ft" to (feet * CM_PER_FOOT).toFloat()
            }
        }
    }

    Box(
        modifier = modifier.clearAndSetSemantics {
            contentDescription = readingContentDescription(ui)
        },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val pxPerCm = dpPerCm.toPx()
            val spineX = size.width - 12.dp.toPx()

            // Spine.
            drawLine(
                color = Mm.Ink.copy(alpha = 0.35f),
                start = Offset(spineX, 0f),
                end = Offset(spineX, size.height),
                strokeWidth = 1.5.dp.toPx(),
                cap = StrokeCap.Round,
            )

            // Ticks: 1 / 5 / 10 cm or 1 in / 6 in / 1 ft. The tape is shorter
            // than the old full-body stage, so when centimetres would crowd
            // together the smallest tick drops to every second centimetre;
            // 5s and 10s always stay.
            if (ui.unit == HeightUnit.Cm) {
                val everyCm = dpPerCm >= 2.2.dp
                var cm = 0
                while (cm <= rulerMax) {
                    val major = cm % 10 == 0
                    val mid = cm % 5 == 0
                    if (major || mid || everyCm || cm % 2 == 0) {
                        val length = when {
                            major -> 12.dp
                            mid -> 8.dp
                            else -> 4.dp
                        }
                        drawLine(
                            color = Mm.Ink.copy(
                                alpha = when {
                                    major -> 0.50f
                                    mid -> 0.38f
                                    else -> 0.20f
                                },
                            ),
                            start = Offset(spineX - length.toPx(), size.height - cm * pxPerCm),
                            end = Offset(spineX, size.height - cm * pxPerCm),
                            strokeWidth = if (major) 1.2.dp.toPx() else 0.8.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                    }
                    cm += 1
                }
            } else {
                val maxInches = (rulerMax / INCH_CM).toInt()
                var inch = 0
                while (inch <= maxInches) {
                    val major = inch % 12 == 0
                    val mid = inch % 6 == 0
                    val length = when {
                        major -> 12.dp
                        mid -> 8.dp
                        else -> 4.dp
                    }
                    val y = size.height - (inch * INCH_CM).toFloat() * pxPerCm
                    drawLine(
                        color = Mm.Ink.copy(
                            alpha = when {
                                major -> 0.50f
                                mid -> 0.38f
                                else -> 0.20f
                            },
                        ),
                        start = Offset(spineX - length.toPx(), y),
                        end = Offset(spineX, y),
                        strokeWidth = if (major) 1.2.dp.toPx() else 0.8.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    inch += 1
                }
            }

            // Marker: dot on the spine and a short accent line across the tape.
            val markerY = size.height - markerCm * pxPerCm
            drawLine(
                color = Mm.Accent,
                start = Offset(spineX - 22.dp.toPx(), markerY),
                end = Offset(spineX + 1.dp.toPx(), markerY),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawCircle(
                color = Mm.Accent,
                radius = 5.dp.toPx(),
                center = Offset(spineX, markerY),
            )
        }

        labels.forEach { (label, cm) ->
            val labelY = scaleHeight * (1f - cm / rulerMax)
            Text(
                text = label,
                style = MmType.rangeCaption.copy(color = Mm.Ink.copy(alpha = 0.60f)),
                maxLines = 1,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(y = labelY - 8.dp)
                    .padding(end = 30.dp),
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Details sheet
// ---------------------------------------------------------------------------

@Composable
private fun DetailsSheet(
    result: MeasureMeViewModel.Result,
    savedRows: Int,
    onClose: () -> Unit,
    onCalibrate: () -> Unit,
    onStudy: () -> Unit,
) {
    val calibrationValue = if (result.scaleFactor == 1.0f) {
        "Raw measurement"
    } else {
        "×${String.format(Locale.US, "%.3f", result.scaleFactor)} applied"
    }
    val calibrationDetail = if (result.scaleFactor == 1.0f) {
        "No factor yet. Set it once from a tape measurement."
    } else {
        "Your tape height now scales every new measurement."
    }
    val studyValue = if (savedRows > 0) {
        "$savedRows saved ${if (savedRows == 1) "row" else "rows"}"
    } else {
        "No rows yet"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = MmSpace.Screen)
            .padding(bottom = MmSpace.MD),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Details",
                style = MmType.title20,
                modifier = Modifier.weight(1f),
            )
            MmIconButton(
                icon = MmIcons.X,
                contentDescription = "Close details",
                onClick = onClose,
                size = 44.dp,
            )
        }
        Spacer(Modifier.height(MmSpace.XXS))
        Text(
            text = "Calibration, study data and the notes behind this number.",
            style = MmType.body2,
        )
        Spacer(Modifier.height(MmSpace.SM))

        PaperCard(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(18.dp),
        ) {
            Text("Personal calibration", style = MmType.label)
            Spacer(Modifier.height(MmSpace.XXS))
            Text(calibrationValue, style = MmType.title20)
            Spacer(Modifier.height(MmSpace.XXS))
            Text(calibrationDetail, style = MmType.body2)
            Spacer(Modifier.height(MmSpace.Gap))
            PaperPillButton(
                label = if (result.scaleFactor == 1.0f) "Set your height" else "Adjust height",
                onClick = onCalibrate,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Spacer(Modifier.height(MmSpace.Gap))

        PaperCard(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(18.dp),
        ) {
            Text("Study data", style = MmType.label)
            Spacer(Modifier.height(MmSpace.XXS))
            Text(studyValue, style = MmType.title20)
            Spacer(Modifier.height(MmSpace.XXS))
            Text(
                text = "Log the tape height for this photo, or export the study CSV.",
                style = MmType.body2,
            )
            Spacer(Modifier.height(MmSpace.Gap))
            PaperPillButton(
                label = "Open study data",
                onClick = onStudy,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Spacer(Modifier.height(MmSpace.Gap))

        PaperCard(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(18.dp),
        ) {
            Text("This measurement", style = MmType.label)
            Spacer(Modifier.height(MmSpace.XXS))
            Text(
                text = methodLine(result),
                style = MmType.body.copy(color = Mm.Ink),
            )
            Spacer(Modifier.height(MmSpace.XXS))
            Text(
                text = "±${result.marginCm} cm margin" +
                    if (result.classificationMarginCm > 0) {
                        " · reference uncertainty included"
                    } else {
                        ""
                    },
                style = MmType.body2,
            )
            noteFor(result)?.let { note ->
                Spacer(Modifier.height(MmSpace.Gap))
                Text(
                    text = note,
                    style = MmType.body2.copy(color = Mm.WarningInk),
                )
            }
        }

        Spacer(Modifier.height(MmSpace.SM))
    }
}

// ---------------------------------------------------------------------------
// Dialogs (moved out of the main composition into the Details sheet)
// ---------------------------------------------------------------------------

@Composable
private fun CalibrationDialog(
    currentHeightCm: Float?,
    lastRawHeightCm: Float?,
    currentSubjectId: String,
    onApply: (Float) -> Float?,
    onClear: () -> Unit,
    onSaveSubjectId: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var heightText by rememberSaveable { mutableStateOf("") }
    var subjectText by rememberSaveable(currentSubjectId) { mutableStateOf(currentSubjectId) }
    var errorText by rememberSaveable { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Mm.Surface,
        titleContentColor = Mm.Ink,
        textContentColor = Mm.Ink,
        shape = RoundedCornerShape(28.dp),
        title = { Text("Personal calibration", style = MmType.title20) },
        text = {
            Column {
                val rawLabel = when {
                    currentHeightCm != null ->
                        "Calibrated to ${String.format(Locale.US, "%.1f", currentHeightCm)} cm. "
                    lastRawHeightCm != null ->
                        "Your last raw estimate was " +
                            String.format(Locale.US, "%.1f", lastRawHeightCm) + " cm. "
                    else ->
                        "Take one measurement first. That gives the reference for your " +
                            "factor comes from your last photo. "
                }
                Text(
                    text = rawLabel +
                        "Enter your real height from a tape to make every " +
                        "measurement fit you.",
                    style = MmType.body2,
                )
                Spacer(Modifier.height(MmSpace.SM))
                OutlinedTextField(
                    value = heightText,
                    onValueChange = { heightText = it },
                    label = { Text("Your real height (cm)") },
                    singleLine = true,
                    isError = errorText != null,
                    supportingText = errorText?.let { { Text(it) } },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(MmSpace.XS))
                OutlinedTextField(
                    value = subjectText,
                    onValueChange = { subjectText = it },
                    label = { Text("Subject ID (logged in every result)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSaveSubjectId(subjectText)
                val value = heightText.toFloatOrNull()
                if (value == null) {
                    errorText = "Type a number, like 163.5"
                } else {
                    val factor = onApply(value)
                    if (factor == null) {
                        errorText = "Pick a height between 100 and 235 cm"
                    } else {
                        onDismiss()
                    }
                }
            }) { Text("Apply", color = Mm.Accent) }
        },
        dismissButton = {
            if (currentHeightCm != null) {
                TextButton(onClick = {
                    onClear()
                    onDismiss()
                }) { Text("Use raw", color = Mm.Ink2) }
            } else {
                TextButton(onClick = onDismiss) { Text("Cancel", color = Mm.Ink2) }
            }
        },
    )
}

@Composable
private fun StudyDataDialog(
    message: String?,
    savedRows: Int,
    onSave: (String) -> Unit,
    onExport: () -> Unit,
    onDismiss: () -> Unit,
) {
    var truthText by rememberSaveable { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Mm.Surface,
        titleContentColor = Mm.Ink,
        textContentColor = Mm.Ink,
        shape = RoundedCornerShape(28.dp),
        title = { Text("Study data", style = MmType.title20) },
        text = {
            Column {
                Text(
                    text = "Enter the tape-measured height for this photo. " +
                        "The row records the auto-classified reference, its " +
                        "estimated width, whether the 3D-pose fallback ran, " +
                        "and the shutter pitch.",
                    style = MmType.body2,
                )
                Spacer(Modifier.height(MmSpace.SM))
                OutlinedTextField(
                    value = truthText,
                    onValueChange = { truthText = it },
                    label = { Text("Tape height (cm)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (message != null) {
                    Spacer(Modifier.height(MmSpace.XS))
                    Text(message, style = MmType.body2.copy(color = Mm.Ink2))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(truthText) }) {
                Text(if (savedRows > 0) "Save row" else "Save first row", color = Mm.Accent)
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onExport) { Text("Export CSV", color = Mm.Ink2) }
                TextButton(onClick = onDismiss) { Text("Close", color = Mm.Ink2) }
            }
        },
    )
}

// ---------------------------------------------------------------------------
// Unit toggle
// ---------------------------------------------------------------------------

@Composable
private fun UnitToggle(
    selected: HeightUnit,
    onSelect: (HeightUnit) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(Mm.Inset)
            .border(1.dp, Mm.Line, CircleShape)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        HeightUnit.entries.forEach { candidate ->
            val isSelected = candidate == selected
            Text(
                text = candidate.label,
                style = MmType.segment.copy(
                    color = if (isSelected) Mm.OnAccent else Mm.Ink2,
                ),
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (isSelected) Mm.Accent else Color.Transparent)
                    .selectable(
                        selected = isSelected,
                        role = Role.RadioButton,
                        onClick = { onSelect(candidate) },
                    )
                    .padding(horizontal = 18.dp, vertical = 8.dp),
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Formatting
// ---------------------------------------------------------------------------

private const val CM_PER_FOOT = 30.48f
private const val INCH_CM = 2.54f

private fun rulerMaxCm(estCm: Int): Int {
    val needed = estCm + 20
    return ((needed + 9) / 10) * 10
}

private fun heroFontSize(
    isFt: Boolean,
    compact: Boolean,
    fontScale: Float,
): TextUnit {
    val base = when {
        isFt -> if (compact) 54f else 64f
        else -> if (compact) 68f else 80f
    }
    val cap = when {
        fontScale >= 1.25f -> 0.82f
        fontScale >= 1.10f -> 0.92f
        else -> 1f
    }
    return (base * cap).sp
}

private fun readingText(ui: ResultUiState, cm: Int = ui.estCm): String {
    if (ui.unit == HeightUnit.Cm) return "$cm"

    val (feet, inches) = ftIn(cm)
    return "$feet\u2032$inches\u2033"
}

private fun marginText(ui: ResultUiState): String {
    if (ui.unit == HeightUnit.Cm) {
        return "\u00B1 ${ui.marginCm} cm margin"
    }
    val inches = (ui.marginCm / INCH_CM).roundToInt().coerceAtLeast(1)
    return "\u00B1 $inches in margin"
}

private fun readingContentDescription(ui: ResultUiState): String {
    val reading = if (ui.unit == HeightUnit.Cm) {
        "${ui.estCm} centimetres"
    } else {
        val (feet, inches) = ftIn(ui.estCm)
        "$feet feet $inches inches"
    }
    val margin = if (ui.unit == HeightUnit.Cm) {
        "${ui.marginCm} centimetres"
    } else {
        val inches = (ui.marginCm / INCH_CM).roundToInt().coerceAtLeast(1)
        "$inches inches"
    }
    return "Height estimate: $reading. Plus or minus $margin."
}

private fun ftIn(heightCm: Int): Pair<Int, Int> {
    val totalInches = (heightCm / INCH_CM).roundToInt()
    return (totalInches / 12) to (totalInches % 12)
}

private fun explanationFor(result: MeasureMeViewModel.Result): String = when {
    result.outlierConflict ->
        com.measureme.app.pipeline.StatisticalFusionEngine.OUTLIER_CONFLICT_WARNING
    result.fallbackUsed ->
        "3D pose only. No paper detected, so the estimate has a wider margin."
    result.agreementWarning ->
        "The paper check and the pose check disagree. Hold the sheet flat " +
        "next time for a tighter margin."
    result.paperQuality == PaperQuality.SOFT ->
        PaperQuality.SOFT.warning ?: ""
    result.armExtended ->
        "You held the sheet away from your body, so the margin is wider."
    !result.warning.isNullOrBlank() -> result.warning
    else ->
        "Measured from your photo. Angle and stance can shift the estimate."
}

private fun methodLine(result: MeasureMeViewModel.Result): String = when {
    result.fallbackUsed -> "3D pose only · no reference detected"
    result.outlierConflict -> "A4 + 3D pose · estimator conflict · paper used"
    result.detectedReferenceLabel != null ->
        "3D pose + ${result.detectedReferenceLabel} reference"
    else -> "3D pose with reference check"
}

private fun noteFor(result: MeasureMeViewModel.Result): String? {
    val notes = buildList {
        if (result.agreementWarning && !result.outlierConflict) {
            add("Hold the paper flat against the wall, not your chest.")
        }
        if (result.armExtended) {
            add("The sheet was out in front of you. Keep it flat against your chest " +
            "next time.")
        }
        if (result.classificationMarginCm > 0) {
            add("We weren't sure of the reference size, so the margin carries an " +
            "extra ${result.classificationMarginCm} cm.")
        }
        if (!result.warning.isNullOrBlank() &&
            !result.fallbackUsed &&
            !result.outlierConflict &&
            result.paperQuality != PaperQuality.SOFT
        ) {
            add(result.warning)
        }
    }
    return notes.takeIf { it.isNotEmpty() }?.joinToString(" ")
}

// ---------------------------------------------------------------------------
// Previews, both target phones at 1.0× and 1.3×, three honest margins
// ---------------------------------------------------------------------------

@Preview(
    name = "360 × 640 · 1.0×",
    widthDp = 360,
    heightDp = 640,
    fontScale = 1f,
    showBackground = true,
    backgroundColor = 0xFFF4F1EA,
)
@Preview(
    name = "360 × 640 · 1.3×",
    widthDp = 360,
    heightDp = 640,
    fontScale = 1.3f,
    showBackground = true,
    backgroundColor = 0xFFF4F1EA,
)
@Preview(
    name = "411 × 891 · 1.0×",
    widthDp = 411,
    heightDp = 891,
    fontScale = 1f,
    showBackground = true,
    backgroundColor = 0xFFF4F1EA,
)
@Preview(
    name = "411 × 891 · 1.3×",
    widthDp = 411,
    heightDp = 891,
    fontScale = 1.3f,
    showBackground = true,
    backgroundColor = 0xFFF4F1EA,
)
private annotation class ResultPhonePreviews

@ResultPhonePreviews
@Composable
private fun ResultScreenPreviewTight() {
    ResultPreview(marginCm = 2)
}

@ResultPhonePreviews
@Composable
private fun ResultScreenPreviewTypical() {
    ResultPreview(marginCm = 8)
}

@ResultPhonePreviews
@Composable
private fun ResultScreenPreviewWide() {
    ResultPreview(marginCm = 18)
}

@Composable
private fun ResultPreview(
    marginCm: Int,
) {
    val context = LocalContext.current
    val photo = remember(context) {
        BitmapFactory.decodeResource(context.resources, R.drawable.sample_photo)
    }

    MeasureMeTheme {
        ResultScreen(
            result = MeasureMeViewModel.Result(
                heightCm = 172,
                marginCm = marginCm,
                rawHeightCm = 172.4,
                scaleFactor = 1f,
                detectedReferenceLabel = "A4 sheet",
                pitchAngleDeg = 0.8,
            ),
            photo = photo,
            onMeasureAgain = {},
            onApplyCalibration = { it },
            onClearCalibration = {},
            onSaveSubjectId = {},
        )
    }
}
