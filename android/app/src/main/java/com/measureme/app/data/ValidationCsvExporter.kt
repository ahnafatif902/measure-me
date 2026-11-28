package com.measureme.app.data

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Outcome of a validation-data export, without leaking Android types to the UI. */
sealed interface ExportResult {
    data class Success(val fileName: String) : ExportResult
    data class Failure(val message: String) : ExportResult
}

/**
 * Writes the validation CSV next to the captured photos in
 * Downloads/MeasureMe_Data.
 *
 * Android 10+ uses MediaStore, which needs no storage permission. Android
 * 9 and older fall back to the legacy public Downloads path and require the
 * caller to have requested WRITE_EXTERNAL_STORAGE.
 */
object ValidationCsvExporter {

    fun buildCsv(records: List<MeasurementRecord>): String = buildString {
        append(VALIDATION_CSV_HEADER)
        append("\r\n")
        records.forEach { record ->
            append(record.toCsvRow())
            append("\r\n")
        }
    }

    suspend fun export(context: Context, records: List<MeasurementRecord>): ExportResult =
        withContext(Dispatchers.IO) {
            if (records.isEmpty()) {
                return@withContext ExportResult.Failure(
                    "No validation records saved yet. Save a measurement first.",
                )
            }
            val csv = buildCsv(records)
            val fileName = "measureme_validation_${fileNameTimestamp()}.csv"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                exportViaMediaStore(context, fileName, csv)
            } else {
                exportViaLegacyDownloads(context, fileName, csv)
            }
        }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun exportViaMediaStore(
        context: Context,
        fileName: String,
        csv: String,
    ): ExportResult {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/csv")
            put(
                MediaStore.MediaColumns.RELATIVE_PATH,
                Environment.DIRECTORY_DOWNLOADS + File.separator + FOLDER_NAME,
            )
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val uri = try {
            resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        } catch (t: Throwable) {
            Log.w(TAG, "Could not create CSV in Downloads", t)
            null
        } ?: return ExportResult.Failure("Could not create the CSV in Downloads/$FOLDER_NAME.")

        return try {
            resolver.openOutputStream(uri, "w")?.use { output ->
                output.write(csv.toByteArray(Charsets.UTF_8))
            } ?: throw IOException("Could not open the CSV for writing.")

            val complete = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            resolver.update(uri, complete, null, null)
            Log.i(TAG, "Exported validation CSV to $uri")
            ExportResult.Success(fileName)
        } catch (t: Throwable) {
            Log.w(TAG, "Could not write CSV", t)
            runCatching { resolver.delete(uri, null, null) }
            ExportResult.Failure("Could not save the CSV. Try again.")
        }
    }

    @Suppress("DEPRECATION")
    private fun exportViaLegacyDownloads(
        context: Context,
        fileName: String,
        csv: String,
    ): ExportResult {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_EXTERNAL_STORAGE,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            return ExportResult.Failure("Storage permission is needed to save to Downloads.")
        }

        val downloads = Environment.getExternalStoragePublicDirectory(
            Environment.DIRECTORY_DOWNLOADS,
        )
        val folder = File(downloads, FOLDER_NAME)
        if (!folder.exists() && !folder.mkdirs()) {
            return ExportResult.Failure("Could not open the validation folder.")
        }

        return try {
            File(folder, fileName).writeText(csv, Charsets.UTF_8)
            Log.i(TAG, "Exported validation CSV to ${folder.absolutePath}/$fileName")
            ExportResult.Success(fileName)
        } catch (t: Throwable) {
            Log.w(TAG, "Could not write CSV to Downloads", t)
            ExportResult.Failure("Could not save the CSV. Try again.")
        }
    }

    private fun fileNameTimestamp(): String =
        SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())

    private const val FOLDER_NAME = ValidationStorage.FOLDER_NAME
    private const val TAG = "MeasureMeExport"
}
