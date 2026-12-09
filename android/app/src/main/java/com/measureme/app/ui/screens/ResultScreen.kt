package com.measureme.app.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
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
import com.measureme.app.ui.components.rememberReducedMotion
import com.measureme.app.ui.components.rememberSubjectAnchors
import com.measureme.app.ui.icons.MmIcons
import com.measureme.app.ui.theme.Mm
import com.measureme.app.ui.theme.MmSpace
import com.measureme.app.ui.theme.MmType
import com.measureme.app.ui.theme.MeasureMeTheme
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The answer as a measurement instrument: the captured person is the page, a
 * terracotta bracket runs from crown to soles, and the reading floats in a pill
 * just above the head. A translucent tape climbs the right edge from the soles,
 * scaled by the body itself, so its marker dot lands on the crown at exactly
 * the estimated height.
 *
 * The photo is drawn with [ContentScale.Fit], never cropped. Dark scrims at the
 * top and bottom edges carry the chrome; the middle stays untouched.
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
    val reduced = rememberReducedMotion()
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }

    // The digits count up once, on the same curve the old hero used.
    val reveal by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = if (reduced) snap() else tween(durationMillis = 700),
        label = "heroReveal",
    )
    val shownCm = countUpCm(ui.estCm, if (reduced) 1f else reveal)

    fun openFromSheet(action: () -> Unit) {
        scope.launch {
            runCatching { sheetState.hide() }
            showDetails = false
            action()
        }
    }

    val hasWarning =
        result.fallbackUsed ||
            result.outlierConflict ||
            result.agreementWarning ||
            result.armExtended ||
            result.paperQuality == PaperQuality.SOFT ||
            !result.warning.isNullOrBlank()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Mm.Paper)
            .systemBarsPadding()
            .padding(horizontal = MmSpace.Screen)
            .padding(top = MmSpace.XS, bottom = MmSpace.MD),
    ) {
        // Wordmark, details, and the unit. Nothing else competes up here.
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

        Spacer(Modifier.height(MmSpace.Gap))

        // Portrait left, tape right. Both take the row's full height.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(MmSpace.Gap),
        ) {
            PhotoCard(
                photo = photo,
                ui = ui,
                shownCm = shownCm,
                modifier = Modifier
                    .weight(0.6f)
                    .fillMaxHeight(),
            )
            Ruler(
                ui = ui,
                markerCm = ui.estCm.toFloat(),
                modifier = Modifier
                    .weight(0.4f)
                    .fillMaxHeight(),
            )
        }

        // One short line, only when something is off. No method, no headings.
        if (hasWarning) {
            Spacer(Modifier.height(MmSpace.Gap))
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
                    text = shortWarning(result),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    style = MmType.body2.copy(color = Mm.WarningInk),
                )
            }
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
// Portrait: the frame in a card, the bracket, and the reading pill
// ---------------------------------------------------------------------------

@Composable
private fun PhotoCard(
    photo: Bitmap?,
    ui: ResultUiState,
    shownCm: Int,
    modifier: Modifier = Modifier,
) {
    val anchors = rememberSubjectAnchors(photo)
    val bitmap = remember(photo) { photo?.asImageBitmap() }

    Card(
        // No semantics here: clearing on the card would wipe the pill's reading.
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = Mm.Inset),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            if (bitmap != null) {
                // Crop trims the studio background, never the person: the card
                // is taller than the frame is wide, so only width is lost.
                Image(
                    bitmap = bitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )

                Canvas(Modifier.fillMaxSize()) {
                    val x = anchors.x * size.width
                    val crown = anchors.crownY * size.height
                    val feet = anchors.feetY * size.height
                    val cap = 12.dp.toPx()
                    val stroke = 3.dp.toPx()
                    drawLine(Mm.Accent, Offset(x, crown), Offset(x, feet), stroke, StrokeCap.Round)
                    drawLine(Mm.Accent, Offset(x - cap, crown), Offset(x + cap, crown), stroke, StrokeCap.Round)
                    drawLine(Mm.Accent, Offset(x - cap, feet), Offset(x + cap, feet), stroke, StrokeCap.Round)
                }
            }

            // The reading floats just above the head, over the portrait.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(maxHeight * anchors.crownY),
            ) {
                HeightPill(
                    ui = ui,
                    shownCm = shownCm,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 8.dp),
                )
            }
        }
    }
}

/** The whole readout in one line: the height, then the margin. */
@Composable
private fun HeightPill(
    ui: ResultUiState,
    shownCm: Int,
    modifier: Modifier = Modifier,
) {
    val pill = RoundedCornerShape(percent = 50)
    Row(
        modifier = modifier
            .clearAndSetSemantics { contentDescription = readingContentDescription(ui) }
            .shadow(
                elevation = 12.dp,
                shape = pill,
                clip = false,
                ambientColor = Mm.Ink.copy(alpha = 0.16f),
                spotColor = Mm.Ink.copy(alpha = 0.20f),
            )
            .clip(pill)
            .background(Mm.Surface.copy(alpha = 0.94f))
            .border(1.dp, Mm.Ink.copy(alpha = 0.10f), pill)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(
            text = readingText(ui, shownCm),
            style = MmType.resultNumberPrecision.copy(
                fontSize = 26.sp,
                // Fraunces digits need room below the baseline or the glyph clips.
                lineHeight = 40.sp,
                color = Mm.Ink,
                fontFeatureSettings = "tnum, lnum",
            ),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Visible,
            modifier = Modifier.alignByBaseline(),
        )
        if (ui.unit == HeightUnit.Cm) {
            Text(
                text = "cm",
                style = MmType.resultUnit.copy(fontSize = 14.sp, lineHeight = 18.sp),
                maxLines = 1,
                modifier = Modifier
                    .alignByBaseline()
                    .padding(start = 4.dp),
            )
        }
        Text(
            text = "\u00B7 ${marginText(ui)}",
            style = MmType.label.copy(fontSize = 13.sp, lineHeight = 18.sp, color = Mm.Ink2),
            maxLines = 1,
            modifier = Modifier
                .alignByBaseline()
                .padding(start = 6.dp),
        )
    }
}

@Composable
private fun Ruler(
    ui: ResultUiState,
    markerCm: Float,
    modifier: Modifier = Modifier,
) {
    // Decorative: the pill carries the number for TalkBack.
    BoxWithConstraints(modifier = modifier.clearAndSetSemantics {}) {
        val rulerMax = rulerMaxCm(ui.estCm)
        val dpPerCm = maxHeight / rulerMax.toFloat()
        val labels = remember(ui.unit, rulerMax) {
            if (ui.unit == HeightUnit.Cm) {
                (50..rulerMax step 50).map { value -> "$value" to value.toFloat() }
            } else {
                (1..(rulerMax / CM_PER_FOOT).toInt()).map { feet ->
                    "$feet ft" to (feet * CM_PER_FOOT).toFloat()
                }
            }
        }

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
            // Keep the top label inside the tape instead of sliding under the header.
            val labelY = (maxHeight * (1f - cm / rulerMax))
                .coerceIn(8.dp, maxHeight - 8.dp)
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

private fun readingText(ui: ResultUiState, cm: Int = ui.estCm): String {
    if (ui.unit == HeightUnit.Cm) return "$cm"

    val (feet, inches) = ftIn(cm)
    return "$feet\u2032$inches\u2033"
}

private fun marginText(ui: ResultUiState): String {
    if (ui.unit == HeightUnit.Cm) {
        return "\u00B1${ui.marginCm} cm"
    }
    val inches = (ui.marginCm / INCH_CM).roundToInt().coerceAtLeast(1)
    return "\u00B1$inches in"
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

/** One short line for the warning card: no method, no headings, no range. */
private fun shortWarning(result: MeasureMeViewModel.Result): String = when {
    result.fallbackUsed -> "Paper not detected. Estimated using 3D pose."
    result.paperQuality == PaperQuality.SOFT -> "Paper looked bent."
    else -> "Paper and pose disagree."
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
