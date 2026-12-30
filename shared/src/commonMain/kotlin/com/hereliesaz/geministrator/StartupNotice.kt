package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.resources.startup_please_wait
import com.hereliesaz.geministrator.resources.startup_opening_your_saved_hives
import com.hereliesaz.geministrator.resources.startup_are_you_sure
import com.hereliesaz.geministrator.resources.startup_every_saved_hive_is_erased_a
import com.hereliesaz.geministrator.resources.startup_yes
import com.hereliesaz.geministrator.resources.startup_no
import com.hereliesaz.geministrator.resources.startup_something_went_wrong
import com.hereliesaz.geministrator.resources.startup_your_saved_hives_could_not_b
import com.hereliesaz.geministrator.resources.startup_try_again
import com.hereliesaz.geministrator.resources.startup_start_fresh
import com.hereliesaz.geministrator.resources.startup_file_altered
import com.hereliesaz.geministrator.resources.startup_file_found
import com.hereliesaz.geministrator.resources.startup_file_leave
import com.hereliesaz.geministrator.resources.startup_file_open
import com.hereliesaz.geministrator.resources.startup_file_open_this
import com.hereliesaz.geministrator.resources.startup_file_unknown_signer
import com.hereliesaz.geministrator.resources.startup_file_unsigned
import com.hereliesaz.geministrator.workflow.BundleTrust
import com.hereliesaz.geministrator.resources.Res
import org.jetbrains.compose.resources.stringResource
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
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.hereliesaz.geministrator.log.AppLog
import com.hereliesaz.geministrator.persistence.DurableWorkflowPersistence
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import com.hereliesaz.geministrator.resources.startup_save_damaged
import com.hereliesaz.geministrator.resources.startup_damaged_unreadable
import com.hereliesaz.geministrator.resources.startup_damaged_not_saved
import com.hereliesaz.geministrator.resources.app_setup_saved_to
import com.hereliesaz.geministrator.resources.app_setup_nothing_saved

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

/** Saves what [store] holds, readable or not, where the keeper chooses, and says what happened. */
internal suspend fun saveDamagedData(files: ProjectFileService, store: DurableWorkflowPersistence): String = try {
    val content = store.exportDamaged()
    if (content == null) getString(Res.string.startup_damaged_unreadable)
    else files.saveJsonAs("aive-damaged-data", content)?.let { getString(Res.string.app_setup_saved_to, it.displayName) }
        ?: getString(Res.string.app_setup_nothing_saved)
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    AppLog.record("App", "Saving the damaged data failed: ${failure.message ?: failure::class.simpleName}")
    getString(Res.string.startup_damaged_not_saved)
}

/** The first line of [message], trimmed and cut to [STARTUP_REASON_MAX] characters; empty when it says nothing. */
internal fun startupReason(message: String): String {
    val line = message.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return ""
    return if (line.length <= STARTUP_REASON_MAX) line else line.take(STARTUP_REASON_MAX - 1).trimEnd() + "…"
}

/**
 * The card in the world's glass that says the saved hives are being opened, or could not be: with Try again, and (only for damaged data)
 * Save a copy of the data as it stands, and Start fresh, which asks before it erases anything. Draws nothing when the store opened.
 */
@Composable
internal fun StartupNoticeCard(
    state: ApplicationRuntimeState,
    onRetry: () -> Unit,
    /** Erases the damaged saved hives and opens again; null where the platform cannot. */
    onStartFresh: (() -> Unit)?,
    /** Saves the damaged data where the keeper chooses and says what happened; null where the platform cannot. */
    onSaveDamaged: (suspend () -> String)?,
    modifier: Modifier = Modifier,
) {
    val notice = startupNoticeOf(state) ?: return
    var confirming by remember(notice) { mutableStateOf(false) }
    var saving by remember(notice) { mutableStateOf(false) }
    var said by remember(notice) { mutableStateOf<String?>(null) }
    val scope = rememberLoggedScope()
    Box(modifier.fillMaxWidth().padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
        HudCard(Modifier.widthIn(max = DialogWidths.Startup)) {
            when (notice) {
                StartupNotice.Opening -> {
                    HudCaption(stringResource(Res.string.startup_please_wait))
                    Text(stringResource(Res.string.startup_opening_your_saved_hives), style = TextStyle(fontFamily = hudSerif(), fontSize = 21.sp, color = HudInk))
                }
                is StartupNotice.Failed -> if (confirming) {
                    Text(stringResource(Res.string.startup_are_you_sure), style = TextStyle(fontFamily = hudSerif(), fontSize = 21.sp, color = HudInk))
                    Text(stringResource(Res.string.startup_every_saved_hive_is_erased_a),
                        style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 15.sp, lineHeight = 22.sp, color = HudDim),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        HudAction(stringResource(Res.string.startup_yes), { confirming = false; onStartFresh?.invoke() }, tag = "startup-reset-yes")
                        HudAction(stringResource(Res.string.startup_no), { confirming = false }, tag = "startup-reset-no")
                    }
                } else {
                    HudCaption(stringResource(Res.string.startup_something_went_wrong))
                    Text(stringResource(Res.string.startup_your_saved_hives_could_not_b), style = TextStyle(fontFamily = hudSerif(), fontSize = 21.sp, color = HudInk))
                    if (notice.reason.isNotEmpty()) {
                        Text(plainFailureLine(notice.reason), style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 15.sp, lineHeight = 22.sp, color = HudDim))
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        HudAction(stringResource(Res.string.startup_try_again), onRetry, tag = "startup-retry")
                        if (notice.canReset && onSaveDamaged != null) HudAction(stringResource(Res.string.startup_save_damaged), {
                            if (!saving) {
                                saving = true
                                said = null
                                scope.launch { try { said = onSaveDamaged() } finally { saving = false } }
                            }
                        }, enabled = !saving, tag = "startup-save-damaged")
                        if (notice.canReset && onStartFresh != null) HudAction(stringResource(Res.string.startup_start_fresh), { confirming = true }, tag = "startup-reset")
                    }
                    said?.let { Text(it, style = deviceDim, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                }
            }
        }
    }
}

/** A saved file found at the start that this device did not sign, and the keeper's two answers. */
internal class HeldProjectAsk(val file: HeldProjectFile, val open: () -> Unit, val leave: () -> Unit)

/**
 * The startup card for a file that was found with no saved hives here: whose it is, as far as this device can tell, before anything in it
 * is imported. A file this device signed is opened without asking.
 */
@Composable
internal fun HeldProjectCard(ask: HeldProjectAsk, modifier: Modifier = Modifier) {
    val file = ask.file
    val warning = bundleWarning(file.trust, file.fileName)
    Box(modifier.fillMaxWidth().padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
        HudCard(Modifier.widthIn(max = DialogWidths.Startup)) {
            HudCaption(stringResource(Res.string.startup_file_found))
            Text(
                stringResource(Res.string.startup_file_open_this, file.projectName),
                style = TextStyle(fontFamily = hudSerif(), fontSize = 21.sp, color = HudInk),
            )
            if (warning != null) {
                Text(warning, style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 15.sp, lineHeight = 22.sp, color = HudDim))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                HudAction(stringResource(Res.string.startup_file_open), ask.open, tag = "startup-file-open")
                HudAction(stringResource(Res.string.startup_file_leave), ask.leave, tag = "startup-file-leave")
            }
        }
    }
}

/** What the keeper should know of a project file's signature before opening it; null for one this device signed. */
@Composable
internal fun bundleWarning(trust: BundleTrust, name: String): String? = when (trust) {
    BundleTrust.ThisDevice -> null
    BundleTrust.Unsigned -> stringResource(Res.string.startup_file_unsigned, name)
    BundleTrust.UnknownSigner -> stringResource(Res.string.startup_file_unknown_signer, name)
    BundleTrust.Altered -> stringResource(Res.string.startup_file_altered, name)
}
