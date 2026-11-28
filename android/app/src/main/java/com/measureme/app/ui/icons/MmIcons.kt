package com.measureme.app.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * The five lucide icons the reference design uses (lucide-static v0.462.0,
 * ISC licence), converted 1:1 to stroked ImageVectors:
 * 24×24 viewport, stroke-width 2, round caps and joins, no fill.
 * `circle`/`polyline`/`line` elements are expressed as path data with the
 * same coordinates.
 */
object MmIcons {

    val Ruler = icon(
        "Ruler",
        "M21.3 15.3a2.4 2.4 0 0 1 0 3.4l-2.6 2.6a2.4 2.4 0 0 1-3.4 0L2.7 8.7a2.41 2.41 0 0 1 0-3.4l2.6-2.6a2.41 2.41 0 0 1 3.4 0Z",
        "m14.5 12.5 2-2",
        "m11.5 9.5 2-2",
        "m8.5 6.5 2-2",
        "m17.5 15.5 2-2",
    )

    val Upload = icon(
        "Upload",
        "M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4",
        "M17 8 12 3 7 8",
        "M12 3 12 15",
    )

    val Camera = icon(
        "Camera",
        "M14.5 4h-5L7 7H4a2 2 0 0 0-2 2v9a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2V9a2 2 0 0 0-2-2h-3l-2.5-3z",
        "M9 13a3 3 0 1 0 6 0a3 3 0 1 0-6 0",
    )

    val ImagePlus = icon(
        "ImagePlus",
        "M16 5h6",
        "M19 2v6",
        "M21 11.5V19a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h7.5",
        "m21 15-3.086-3.086a2 2 0 0 0-2.828 0L6 21",
        "M7 9a2 2 0 1 0 4 0a2 2 0 1 0-4 0",
    )

    val AlertTriangle = icon(
        "AlertTriangle",
        "m21.73 18-8-14a2 2 0 0 0-3.48 0l-8 14A2 2 0 0 0 4 21h16a2 2 0 0 0 1.73-3Z",
        "M12 9v4",
        "M12 17h.01",
    )

    /** A standing figure, used for the Police target. */
    val Person = icon(
        "Person",
        "M14 4.8a2 2 0 1 0-4 0 2 2 0 1 0 4 0",
        "M12 6.8v7.2",
        "M12 9.3 8.5 12.3",
        "M12 9.3l3.5 3",
        "M12 14 9.5 19.5",
        "M12 14l2.5 5.5",
    )

    /** A phone held level, used by the onboarding illustration. */
    val PhoneTilt = icon(
        "PhoneTilt",
        "M9.5 2.5h5A1.5 1.5 0 0 1 16 4v16a1.5 1.5 0 0 1-1.5 1.5h-5A1.5 1.5 0 0 1 8 20V4a1.5 1.5 0 0 1 1.5-1.5z",
        "M3.5 12h17",
    )

    /** A bi-fold wallet, one of the three reference objects. */
    val Wallet = icon(
        "Wallet",
        "M19 7V4a1 1 0 0 0-1-1H5a2 2 0 0 0 0 4h15a1 1 0 0 1 1 1v4h-3a2 2 0 0 0 0 4h3a1 1 0 0 0 1-1v-2a1 1 0 0 0-1-1",
        "M3 5v14a2 2 0 0 0 2 2h15a1 1 0 0 0 1-1v-4",
    )

    /** A small bound notebook, one of the three reference objects. */
    val Notebook = icon(
        "Notebook",
        "M2 6h4",
        "M2 10h4",
        "M2 14h4",
        "M2 18h4",
        "M6 2H18A2 2 0 0 1 20 4V20A2 2 0 0 1 18 22H6A2 2 0 0 1 4 20V4A2 2 0 0 1 6 2Z",
        "M16 2v20",
    )

    /** The A4 ruler, used for the BGB target and onboarding. */
    val Page = icon(
        "Page",
        "M14.5 2.5H7A1.5 1.5 0 0 0 5.5 4v16A1.5 1.5 0 0 0 7 21.5h10a1.5 1.5 0 0 0 1.5-1.5V7z",
        "M14.5 2.5V7h4",
    )

    /** Back arrow for navigation (lucide arrow-left). */
    val ArrowBack = icon(
        "ArrowBack",
        "M19 12H5",
        "m12 19-7-7 7-7",
    )

    /** Hands-free countdown (lucide timer). */
    val Timer = icon(
        "Timer",
        "M10 2h4",
        "m12 14 3-3",
        "M12 22a8 8 0 1 0 0-16 8 8 0 0 0 0 16",
    )

    /** Validation CSV export (lucide download). */
    val Download = icon(
        "Download",
        "M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4",
        "m7 10 5 5 5-5",
        "M12 15V3",
    )

    /** Standard picker chevron (lucide chevron-down). */
    val ChevronDown = icon(
        "ChevronDown",
        "m6 9 6 6 6-6",
    )

    /** Selected item and the "meets" verdict (lucide check). */
    val Check = icon(
        "Check",
        "M20 6 9 17l-5-5",
    )

    /** "Below" verdict (lucide x). */
    val X = icon(
        "X",
        "M18 6 6 18",
        "m6 6 12 12",
    )

    /** Neutral information glyph (lucide info), never a warning. */
    val Info = icon(
        "Info",
        "M12 22a10 10 0 1 0 0-20 10 10 0 0 0 0 20",
        "M12 16v-4",
        "M12 8h.01",
    )

    /** Settings entry point (lucide settings). */
    val Settings = icon(
        "Settings",
        "M12.22 2h-.44a2 2 0 0 0-2 2v.18a2 2 0 0 1-1 1.73l-.43.25a2 2 0 0 1-2 0l-.15-.08a2 2 0 0 0-2.73.73l-.22.38a2 2 0 0 0 .73 2.73l.15.1a2 2 0 0 1 1 1.72v.51a2 2 0 0 1-1 1.74l-.15.09a2 2 0 0 0-.73 2.73l.22.38a2 2 0 0 0 2.73.73l.15-.08a2 2 0 0 1 2 0l.43.25a2 2 0 0 1 1 1.73V20a2 2 0 0 0 2 2h.44a2 2 0 0 0 2-2v-.18a2 2 0 0 1 1-1.73l.43-.25a2 2 0 0 1 2 0l.15.08a2 2 0 0 0 2.73-.73l.22-.39a2 2 0 0 0-.73-2.73l-.15-.08a2 2 0 0 1-1-1.74v-.5a2 2 0 0 1 1-1.74l.15-.09a2 2 0 0 0 .73-2.73l-.22-.38a2 2 0 0 0-2.73-.73l-.15.08a2 2 0 0 1-2 0l-.43-.25a2 2 0 0 1-1-1.73V4a2 2 0 0 0-2-2z",
        "M9 12a3 3 0 1 0 6 0a3 3 0 1 0-6 0",
    )

    private fun icon(name: String, vararg paths: String): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            paths.forEach { d ->
                addPath(
                    pathData = addPathNodes(d),
                    stroke = SolidColor(Color.Black),
                    strokeLineWidth = 2f,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()
}
