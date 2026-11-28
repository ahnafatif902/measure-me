package com.measureme.app.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * One measurement saved for the validation study, tied to its photo.
 *
 * Timestamps are stored already formatted so the on-device history file and
 * the exported CSV are byte-for-byte the same rows. Values are formatted with
 * Locale.US because the CSV must parse the same way on every phone.
 *
 * A row only exists after the user enters the tape-measured truth and taps
 * "Save Validation Record" on the Result screen, so every exported row has a
 * ground truth and a matching image in Downloads/MeasureMe_Data.
 */
data class MeasurementRecord(
    val timestamp: String,
    val imageFileName: String,
    val mode: String,
    val estimatedHeightCm: Double,
    val rangeLowCm: Double,
    val rangeHighCm: Double,
    val groundTruthCm: Double,
    /** Study metadata may be absent on legacy/non-study records; blank is not treated as a value. */
    val autoClassifiedObject: String? = null,
    val classifiedObject: String? = null,
    val estimatedObjectWidthCm: Double? = null,
    val referenceWidthUsedCm: Double? = null,
    val fallbackUsed: Boolean? = null,
    val pitchAngleDeg: Double? = null,
    val referenceObjectDimensions: String? = null,
) {
    fun toCsvRow(): String {
        val margin = maxOf(kotlin.math.abs(estimatedHeightCm - rangeLowCm), kotlin.math.abs(rangeHighCm - estimatedHeightCm))
        val fields = listOf(
            timestamp,
            imageFileName,
            mode,
            formatValidationCm(estimatedHeightCm),
            formatValidationCm(rangeLowCm),
            formatValidationCm(rangeHighCm),
            formatValidationCm(groundTruthCm),
            imageFileName,
            formatValidationCm(groundTruthCm),
            formatValidationCm(estimatedHeightCm),
            formatValidationCm(margin),
            // New rows have no separate manual category: the auto label is
            // the classified object. Keeping both columns filled means the
            // evaluator can read either one without an empty column.
            classifiedObject?.takeIf { it.isNotBlank() } ?: autoClassifiedObject.orEmpty(),
            autoClassifiedObject.orEmpty(),
            estimatedObjectWidthCm?.let(::formatValidationCm).orEmpty(),
            referenceWidthUsedCm?.let(::formatValidationCm).orEmpty(),
            fallbackUsed?.toString().orEmpty(),
            pitchAngleDeg?.let { String.format(Locale.US, "%.2f", it) }.orEmpty(),
            referenceObjectDimensions.orEmpty(),
        )
        return fields.joinToString(",") { it.csvCell() }
    }
}

private fun String.csvCell(): String =
    if (contains(',') || contains('"') || contains('\n') || contains('\r')) {
        "\"${replace("\"", "\"\"")}\""
    } else {
        this
    }

/** CSV header shared by the on-device log and the Downloads export. */
internal const val VALIDATION_CSV_HEADER =
    "Timestamp,Image_Filename,Mode,Estimated_cm,Range_Low_cm,Range_High_cm,Ground_Truth_cm," +
        "Image_Path,Ground_Truth_Height_cm,App_Estimated_Height_cm,Margin_cm,Classified_Object," +
        "Auto_Classified_Object,Estimated_Object_Width_cm,Reference_Width_Used_cm,FallbackUsed," +
        "PitchAngle,Reference_Object_Dimensions"

/** Human- and machine-readable; the +0600 offset keeps the local time explicit. */
fun validationTimestamp(millis: Long = System.currentTimeMillis()): String =
    SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US).format(Date(millis))

internal fun formatValidationCm(value: Double): String =
    String.format(Locale.US, "%.1f", value)

/**
 * Append-only, on-device history of validated measurements.
 *
 * The file is the same CSV format that gets exported, so the validation data
 * survives app restarts and can be inspected without a database dependency.
 */
class MeasurementHistory(context: Context) {

    private val file = File(context.filesDir, FILE_NAME)
    private val mutex = Mutex()
    private val _records = MutableStateFlow<List<MeasurementRecord>>(emptyList())
    val records: StateFlow<List<MeasurementRecord>> = _records.asStateFlow()
    private var loaded = false

    suspend fun load() = withContext(Dispatchers.IO) {
        mutex.withLock { ensureLoadedLocked() }
    }

    suspend fun add(record: MeasurementRecord) = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureLoadedLocked()
            if (!file.exists() || file.length() == 0L) {
                file.writeText(
                    VALIDATION_CSV_HEADER + "\n" + record.toCsvRow() + "\n",
                    Charsets.UTF_8,
                )
            } else {
                file.appendText(record.toCsvRow() + "\n", Charsets.UTF_8)
            }
            _records.value = _records.value + record
        }
    }

    suspend fun snapshot(): List<MeasurementRecord> = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureLoadedLocked()
            _records.value.toList()
        }
    }

    private fun ensureLoadedLocked() {
        if (loaded) return
        loaded = true
        if (!file.exists()) return
        try {
            val lines = file.readLines(Charsets.UTF_8)
            val parsed = lines
                .asSequence()
                .filterNot { it.startsWith("Timestamp") }
                .mapNotNull(::parseRecord)
                .toList()
            _records.value = parsed
            if (lines.firstOrNull() != VALIDATION_CSV_HEADER) {
                // Rows from the pre-image/ground-truth format cannot be
                // exported honestly; rewrite the log in the current format.
                rewriteLocked(parsed)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Could not read saved measurements", t)
        }
    }

    private fun rewriteLocked(records: List<MeasurementRecord>) {
        val text = buildString {
            append(VALIDATION_CSV_HEADER).append('\n')
            records.forEach { record ->
                append(record.toCsvRow()).append('\n')
            }
        }
        file.writeText(text, Charsets.UTF_8)
    }

    /**
     * Rows from other formats (pre-image, or the earlier margin column) are
     * skipped rather than exported with made-up values. The `.jpg` check also
     * rejects legacy rows whose second column was a mode, not a filename.
     */
    private fun parseRecord(line: String): MeasurementRecord? {
        if (line.isBlank()) return null
        val parts = parseCsvLine(line) ?: return null
        // Preserve validation records written with the previous seven-column
        // schema when upgrading the on-device history to include study fields.
        if (parts.size != CSV_COLUMNS.size && parts.size != LEGACY_CSV_COLUMNS.size) return null
        val imageFileName = parts[1].trim()
        if (!imageFileName.endsWith(".jpg")) return null
        return MeasurementRecord(
            timestamp = parts[0].trim(),
            imageFileName = imageFileName,
            mode = parts[2].trim(),
            estimatedHeightCm = parts[3].trim().toDoubleOrNull() ?: return null,
            rangeLowCm = parts[4].trim().toDoubleOrNull() ?: return null,
            rangeHighCm = parts[5].trim().toDoubleOrNull() ?: return null,
            groundTruthCm = parts[6].trim().toDoubleOrNull() ?: return null,
            classifiedObject = parts.getOrNull(11)?.ifBlank { null },
            autoClassifiedObject = parts.getOrNull(12)?.ifBlank { null },
            estimatedObjectWidthCm = parts.getOrNull(13)?.toDoubleOrNull(),
            referenceWidthUsedCm = parts.getOrNull(14)?.toDoubleOrNull(),
            fallbackUsed = parts.getOrNull(15)?.toBooleanStrictOrNull(),
            pitchAngleDeg = parts.getOrNull(16)?.toDoubleOrNull(),
            referenceObjectDimensions = parts.getOrNull(17)?.ifBlank { null },
        )
    }

    private fun parseCsvLine(line: String): List<String>? {
        val cells = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var index = 0
        while (index < line.length) {
            val char = line[index]
            when {
                char == '"' && quoted && index + 1 < line.length && line[index + 1] == '"' -> {
                    cell.append('"')
                    index++
                }
                char == '"' -> quoted = !quoted
                char == ',' && !quoted -> {
                    cells += cell.toString()
                    cell.setLength(0)
                }
                else -> cell.append(char)
            }
            index++
        }
        if (quoted) return null
        cells += cell.toString()
        return cells
    }

    private companion object {
        const val FILE_NAME = "validation_measurements.csv"
        const val TAG = "MeasureMeHistory"
        val CSV_COLUMNS = VALIDATION_CSV_HEADER.split(',')
        val LEGACY_CSV_COLUMNS =
            "Timestamp,Image_Filename,Mode,Estimated_cm,Range_Low_cm,Range_High_cm,Ground_Truth_cm".split(',')
    }
}
