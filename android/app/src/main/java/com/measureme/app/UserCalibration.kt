package com.measureme.app

import android.content.Context
import android.content.SharedPreferences

/**
 * UserCalibration, the per-user height calibration, stored on-device.
 *
 * MediaPipe's metric world-landmark scale under-reads stature by a roughly
 * proportional amount (see [com.measureme.app.pipeline.GeometryEngine]). If the
 * user knows their real height, one measured photo fixes their personal
 * factor:
 *
 *     scaleFactor = actualHeightCm / rawMeasuredHeightCm
 *
 * applied by the engine to every future measurement; without it the factor is
 * 1.0 and the app displays the raw model span. Preference keys:
 *
 *  - [KEY_FACTOR]        the factor, float, default 1.0
 *  - [KEY_PERSONAL_CM]   the actual height they entered, for the UI
 *  - [KEY_LAST_RAW_CM]   the raw span of the most recent successful photo,
 *                        captured when a result is produced
 *  - [KEY_SUBJECT_ID]    the study label (S01…) logged in the HeightCalc CSV
 *
 * All writes go through [prefs] with plain `apply()`, the values are tiny and
 * read once per measurement.
 */
object UserCalibration {

    const val PREFS_NAME = "measureme_calibration"
    const val KEY_FACTOR = "scale_factor"
    const val KEY_PERSONAL_CM = "personal_height_cm"
    const val KEY_LAST_RAW_CM = "last_raw_height_cm"
    const val KEY_SUBJECT_ID = "subject_id"

    /** Study CSV label when no subject ID has been entered. Not a real ID. */
    const val DEFAULT_SUBJECT_ID = "UNSET"

    /** Sensible human bounds, matching the engine's plausibility window. */
    private const val MIN_HEIGHT_CM = 100.0f
    private const val MAX_HEIGHT_CM = 235.0f

    /** The user's calibration factor for future measurements (default 1.0). */
    fun scaleFactor(context: Context): Float =
        prefs(context).getFloat(KEY_FACTOR, 1.0f)

    /** The actual height the user entered, or null when not calibrated. */
    fun personalHeightCm(context: Context): Float? {
        val v = prefs(context).getFloat(KEY_PERSONAL_CM, Float.NaN)
        return if (v.isNaN()) null else v
    }

    /** The raw (factor-independent) span of the last successful photo, cm. */
    fun lastRawHeightCm(context: Context): Float? {
        val v = prefs(context).getFloat(KEY_LAST_RAW_CM, Float.NaN)
        return if (v.isNaN()) null else v
    }

    /** The study label stamped into the HeightCalc CSV line. */
    fun subjectId(context: Context): String =
        prefs(context).getString(KEY_SUBJECT_ID, DEFAULT_SUBJECT_ID) ?: DEFAULT_SUBJECT_ID

    /** Record a successful photo's raw span, feeds the calibration dialog. */
    fun recordMeasurement(context: Context, rawHeightCm: Float) {
        prefs(context).edit().putFloat(KEY_LAST_RAW_CM, rawHeightCm).apply()
    }

    /**
     * Calibrate to a height the user measured themselves. The factor is that
     * height over the raw span of the last successful photo; returns the
     * factor written, or null when there is nothing to divide by or the
     * height is outside the human window.
     */
    fun calibrateTo(context: Context, actualHeightCm: Float): Float? {
        require(actualHeightCm.isFinite())
        if (actualHeightCm in MIN_HEIGHT_CM..MAX_HEIGHT_CM) {
            val lastRaw = lastRawHeightCm(context)
            if (lastRaw != null && lastRaw > 20f) {
                val factor = actualHeightCm / lastRaw
                prefs(context).edit()
                    .putFloat(KEY_FACTOR, factor)
                    .putFloat(KEY_PERSONAL_CM, actualHeightCm)
                    .apply()
                return factor
            }
        }
        return null
    }

    /** Forget the personal calibration: future measurements are raw again. */
    fun clear(context: Context) {
        prefs(context).edit()
            .remove(KEY_FACTOR)
            .remove(KEY_PERSONAL_CM)
            .apply()
    }

    /** Set (or change) the study subject label, e.g. "S12". */
    fun setSubjectId(context: Context, id: String) {
        val trimmed = id.trim().take(32)
        prefs(context).edit()
            .putString(KEY_SUBJECT_ID, if (trimmed.isEmpty()) DEFAULT_SUBJECT_ID else trimmed)
            .apply()
    }

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
