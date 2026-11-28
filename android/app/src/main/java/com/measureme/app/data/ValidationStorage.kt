package com.measureme.app.data

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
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

/** Outcome of copying a captured photo into the validation folder. */
sealed interface ImageSaveResult {
    data class Success(val fileName: String) : ImageSaveResult
    data class Failure(val message: String) : ImageSaveResult
}

/**
 * The one place validation artefacts live: Downloads/MeasureMe_Data.
 *
 * Images and the CSV export share the folder, so a validation session can be
 * pulled off the phone in one go. Android 10+ writes through MediaStore and
 * needs no storage permission; Android 9 and older use the public Downloads
 * path when the caller holds WRITE_EXTERNAL_STORAGE, and fall back to the
 * app's own external files directory when it does not, so a captured photo is
 * never lost.
 */
object ValidationStorage {

    internal const val FOLDER_NAME = "MeasureMe_Data"

    /** User-facing folder path, identical to where the CSV export lands. */
    const val DISPLAY_FOLDER = "Downloads/$FOLDER_NAME"

    private const val JPEG_QUALITY = 92
    private const val JPEG_SUFFIX = ".jpg"

    /**
     * `20261023_143000_Reference.jpg`, the measurement time plus the mode
     * that produced it. Seconds are enough: one run at a time is the point.
     */
    fun imageFileName(millis: Long, modeLabel: String): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(millis))
        val safeMode = modeLabel.replace(Regex("[^A-Za-z0-9]+"), "_").trim('_')
        val suffix = safeMode.ifBlank { "Measurement" }
        return "${stamp}_$suffix$JPEG_SUFFIX"
    }

    suspend fun saveImage(
        context: Context,
        bitmap: Bitmap,
        millis: Long,
        modeLabel: String,
    ): ImageSaveResult = withContext(Dispatchers.IO) {
        val fileName = imageFileName(millis, modeLabel)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveViaMediaStore(context, bitmap, fileName)
        } else {
            saveToDirectory(context, bitmap, fileName)
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun saveViaMediaStore(
        context: Context,
        bitmap: Bitmap,
        fileName: String,
    ): ImageSaveResult {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            put(
                MediaStore.MediaColumns.RELATIVE_PATH,
                Environment.DIRECTORY_DOWNLOADS + File.separator + FOLDER_NAME,
            )
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val uri = try {
            resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        } catch (t: Throwable) {
            Log.w(TAG, "Could not create validation photo", t)
            null
        } ?: return ImageSaveResult.Failure("Could not save the captured photo.")

        return try {
            resolver.openOutputStream(uri, "w")?.use { output ->
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, output)) {
                    throw IOException("JPEG compression failed.")
                }
            } ?: throw IOException("Could not open the photo for writing.")

            val complete = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            resolver.update(uri, complete, null, null)
            // MediaStore may de-duplicate the display name; the CSV must record
            // the file that is actually on disk, not the one we requested.
            val actualName = displayNameOf(context, uri) ?: fileName
            Log.i(TAG, "Saved validation photo to $uri as $actualName")
            ImageSaveResult.Success(actualName)
        } catch (t: Throwable) {
            Log.w(TAG, "Could not write validation photo", t)
            runCatching { resolver.delete(uri, null, null) }
            ImageSaveResult.Failure("Could not save the captured photo.")
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun displayNameOf(context: Context, uri: android.net.Uri): String? = try {
        context.contentResolver.query(
            uri,
            arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    } catch (t: Throwable) {
        Log.w(TAG, "Could not read the saved photo name", t)
        null
    }

    /**
     * Android 9 and older: public Downloads with permission, otherwise the
     * app's external files directory (always writable, still user-visible).
     */
    @Suppress("DEPRECATION")
    private fun saveToDirectory(
        context: Context,
        bitmap: Bitmap,
        fileName: String,
    ): ImageSaveResult {
        val canUsePublicDownloads = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_EXTERNAL_STORAGE,
        ) == PackageManager.PERMISSION_GRANTED

        val parent = if (canUsePublicDownloads) {
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        } else {
            context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                ?: context.filesDir
        }
        val dir = File(parent, FOLDER_NAME)
        if (!dir.exists() && !dir.mkdirs()) {
            return ImageSaveResult.Failure("Could not open the validation folder.")
        }

        val file = uniqueFile(dir, fileName)
        return try {
            file.outputStream().use { output ->
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, output)) {
                    throw IOException("JPEG compression failed.")
                }
            }
            Log.i(TAG, "Saved validation photo to ${file.absolutePath}")
            ImageSaveResult.Success(file.name)
        } catch (t: Throwable) {
            Log.w(TAG, "Could not write validation photo", t)
            runCatching { file.delete() }
            ImageSaveResult.Failure("Could not save the captured photo.")
        }
    }

    /** Never overwrite someone else's run when two land in the same second. */
    private fun uniqueFile(dir: File, fileName: String): File {
        val base = fileName.removeSuffix(JPEG_SUFFIX)
        var candidate = File(dir, fileName)
        var suffix = 2
        while (candidate.exists()) {
            candidate = File(dir, "${base}_$suffix$JPEG_SUFFIX")
            suffix += 1
        }
        return candidate
    }

    private const val TAG = "MeasureMeValidation"
}
