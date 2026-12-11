package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** What the world says while the saved hives are opened, or when they could not be. */
internal sealed interface StartupNotice {
    /** The store is being opened. */
    data object Opening : StartupNotice

    /** The store could not be opened. [reason] is one short line of why; [canReset] is true when the data is damaged, so starting fresh can mend it. */
    data class Failed(val reason: String, val canReset: Boolean) : StartupNotice
}

/** The longest reason the card shows. */
internal const val STARTUP_REASON_MAX = 160

/** The notice for [state], or null when the saved hives opened (or none are being asked about). */
internal fun startupNoticeOf(state: ApplicationRuntimeState): StartupNotice? = when (state) {
    ApplicationRuntimeState.Loading -> StartupNotice.Opening
    is ApplicationRuntimeState.ResumeFailed -> StartupNotice.Failed(startupReason(state.message), canReset = state.isCorrupted)
    else -> null
}

/** The first line of [message], trimmed and cut to [STARTUP_REASON_MAX] characters; empty when it says nothing. */
internal fun startupReason(message: String): String {
    val line = message.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return ""
    return if (line.length <= STARTUP_REASON_MAX) line else line.take(STARTUP_REASON_MAX - 1).trimEnd() + "…"
}

/**
 * The card in the world's glass that says the saved hives are being opened, or could not be: with Try again, and (only for damaged data)
 * Start fresh, which asks before it erases anything. Draws nothing when the store opened.
 */
@Composable
internal fun StartupNoticeCard(
    state: ApplicationRuntimeState,
    onRetry: () -> Unit,
    /** Erases the damaged saved hives and opens again; null where the platform cannot. */
    onStartFresh: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val notice = startupNoticeOf(state) ?: return
    var confirming by remember(notice) { mutableStateOf(false) }
    Box(modifier.fillMaxWidth().padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
        HudCard(Modifier.widthIn(max = 440.dp)) {
            when (notice) {
                StartupNotice.Opening -> {
                    HudCaption("Please wait")
                    Text("Opening your saved hives…", style = TextStyle(fontFamily = hudSerif(), fontSize = 21.sp, color = HudInk))
                }
                is StartupNotice.Failed -> if (confirming) {
                    Text("Are you sure?", style = TextStyle(fontFamily = hudSerif(), fontSize = 21.sp, color = HudInk))
                    Text(
                        "Every saved hive is erased and you start fresh. A copy of the damaged data is kept aside.",
                        style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 15.sp, lineHeight = 22.sp, color = HudDim),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        HudAction("Yes", { confirming = false; onStartFresh?.invoke() }, tag = "startup-reset-yes")
                        HudAction("No", { confirming = false }, tag = "startup-reset-no")
                    }
                } else {
                    HudCaption("Something went wrong")
                    Text("Your saved hives could not be opened.", style = TextStyle(fontFamily = hudSerif(), fontSize = 21.sp, color = HudInk))
                    if (notice.reason.isNotEmpty()) {
                        Text(notice.reason, style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 15.sp, lineHeight = 22.sp, color = HudDim))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        HudAction("Try again", onRetry, tag = "startup-retry")
                        if (notice.canReset && onStartFresh != null) HudAction("Start fresh", { confirming = true }, tag = "startup-reset")
                    }
                }
            }
        }
    }
}
