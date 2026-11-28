package com.measureme.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.measureme.app.ui.components.MmPrimaryButton
import com.measureme.app.ui.icons.MmIcons
import com.measureme.app.ui.theme.Mm
import com.measureme.app.ui.theme.MmSpace
import com.measureme.app.ui.theme.MmType

/**
 * The recovery screen: one soft warning mark, one sentence the user can act on,
 * and one way forward. Nothing else.
 *
 * Each failure carries its own [headline] where the cause is known (missing
 * sheet, curled paper, no person); when it does not, the sheet heuristic below
 * picks between the shared sheet title and the generic one. The subtitle is
 * always the pipeline's specific, fixable sentence.
 */
@Composable
fun ErrorState(
    message: String,
    onTryAgain: () -> Unit,
    headline: String? = null,
    modifier: Modifier = Modifier,
) {
    val sheetIssue = message.isBlank() ||
        message.contains("sheet", ignoreCase = true) ||
        message.contains("paper", ignoreCase = true) ||
        message.contains("A4", ignoreCase = true)
    val resolvedHeadline = headline
        ?: if (sheetIssue) SHEET_HEADLINE else OTHER_HEADLINE
    // The pipeline now produces one specific, fixable reason per failure ,
    // show it verbatim; the fallback tip is only for a blank message.
    val body = message.ifBlank { SHEET_TIP }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Mm.Paper)
            .windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MmSpace.Screen),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(96.dp)
                    .clip(CircleShape)
                    .background(Mm.Accent.copy(alpha = 0.10f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = MmIcons.AlertTriangle,
                    contentDescription = null,
                    tint = Mm.Accent,
                    modifier = Modifier.size(40.dp),
                )
            }

            Spacer(Modifier.height(MmSpace.MD))

            Text(
                text = resolvedHeadline,
                style = MmType.title,
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(MmSpace.XS))

            Text(
                text = body,
                style = MmType.body.copy(color = Mm.Ink2),
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 320.dp),
            )

            Spacer(Modifier.height(MmSpace.LG))

            MmPrimaryButton(
                label = "Try again",
                onClick = onTryAgain,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

private const val SHEET_HEADLINE = "Couldn't see the sheet."

private const val OTHER_HEADLINE = "That shot didn't work."

private const val SHEET_TIP =
    "We lost the paper. Hold the sheet flat against your chest so we can " +
        "see all four corners."
