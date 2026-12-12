package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.memory.LocalFileMemoryBackupDestination
import com.hereliesaz.geministrator.memory.MemoryBackup
import com.hereliesaz.geministrator.memory.MemoryBackupFailure
import com.hereliesaz.geministrator.memory.MemoryBackupOutcome
import com.hereliesaz.geministrator.memory.MemoryEpisodeListing
import com.hereliesaz.geministrator.memory.MemoryLayerController
import com.hereliesaz.geministrator.memory.MemoryLayerSettings
import com.hereliesaz.geministrator.memory.MemoryRawRetention
import com.hereliesaz.geministrator.memory.RawRetentionChoice
import com.hereliesaz.geministrator.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/*
 * Settings > Memory, below its two switches: what is held, forgetting one thing, clearing all, exporting, how long raw history is kept, and sealed
 * backups (docs/Keepers-Room.md, docs/PRIVACY.md). Every action that erases asks once, in words that say what goes and that it cannot be undone.
 * The sealing itself is MemoryBackupCrypto; this file only asks for the passphrase and shows what happened.
 */

/** What the keeper's controls need besides the settings: the layer, a place to save files, and a folder to export into. Each may be missing on a platform. */
internal class MemoryKeeperActions(
    val controller: MemoryLayerController,
    val files: ProjectFileService?,
    val folders: ArtifactFolderService?,
    val now: () -> Long = ::currentEpochMillis,
)

/** One line of feedback, kept as a string resource and its numbers so it is worded when drawn. */
private class Said(val res: StringResource, val args: List<Any> = emptyList())

/** What waits for the keeper's yes. */
private sealed interface Pending {
    data object Clear : Pending
    data object Restore : Pending
    class Forget(val row: MemoryEpisodeListing) : Pending
    class Retain(val choice: RawRetentionChoice, val goesNow: Int) : Pending
}

/** How many episodes the Forget list shows at once, newest first. */
private const val FORGET_ROWS = 30

private val sectionTitle: TextStyle
    @Composable get() = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk)

@Composable
internal fun MemoryKeeperPanel(keeper: MemoryKeeperActions, settings: MemoryLayerSettings, update: ((MemoryLayerSettings) -> MemoryLayerSettings) -> Unit) {
    val scope = rememberCoroutineScope()
    val usage by keeper.controller.rawUsage.collectAsState()
    var said by remember { mutableStateOf<Said?>(null) }
    var pending by remember { mutableStateOf<Pending?>(null) }
    var listing by remember { mutableStateOf<List<MemoryEpisodeListing>?>(null) }
    var passphrase by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    /** Runs [work] off the click, one at a time; whatever it answers is shown, and a failure says so without detail. */
    fun launchWork(work: suspend () -> Said?) {
        if (busy) return
        busy = true
        scope.launch {
            said = try {
                work()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Said(Res.string.memctl_failed)
            } finally {
                busy = false
            }
        }
    }

    fun reloadListing() {
        scope.launch { listing = runCatching { keeper.controller.episodeListing() }.getOrNull() }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            if (usage.episodes == 0) stringResource(Res.string.memctl_held_none)
            else stringResource(Res.string.memctl_held, usage.episodes, usage.purgedEpisodes),
            style = deviceDim,
        )

        // Forget one thing.
        Text(stringResource(Res.string.memctl_forget_title), style = sectionTitle)
        Text(stringResource(Res.string.memctl_forget_lead), style = deviceDim)
        val rows = listing
        if (rows == null) {
            HudAction(stringResource(Res.string.memctl_forget_open), { reloadListing() }, tag = "memory-forget-open")
        } else {
            if (rows.isEmpty()) Text(stringResource(Res.string.memctl_forget_none), style = deviceDim)
            rows.take(FORGET_ROWS).forEach { row ->
                val preview = row.preview.ifEmpty { stringResource(Res.string.memctl_forget_row_removed) }
                Text(stringResource(Res.string.memctl_forget_row, MemoryWebExport.stampOf(row.createdAtEpochMillis).take(10), preview), style = deviceDim)
                HudAction(stringResource(Res.string.memctl_forget_one), { pending = Pending.Forget(row) }, tag = "memory-forget-row-${row.id.value}")
            }
            if (rows.size > FORGET_ROWS) Text(stringResource(Res.string.memctl_forget_more, FORGET_ROWS, rows.size), style = deviceDim)
            HudAction(stringResource(Res.string.memctl_forget_close), { listing = null; if (pending is Pending.Forget) pending = null }, tag = "memory-forget-close")
        }

        // Clear all.
        HudAction(stringResource(Res.string.memctl_clear_open), { pending = Pending.Clear }, tag = "memory-clear-open")

        // The one question that waits for a yes, wherever it was asked from.
        when (val ask = pending) {
            null -> Unit
            Pending.Clear -> Confirm(
                stringResource(Res.string.memctl_clear_confirm), stringResource(Res.string.memctl_clear_yes), "memory-clear-yes",
                onNo = { pending = null },
                onYes = {
                    pending = null
                    launchWork {
                        keeper.controller.clearEverything()
                        listing = null
                        Said(Res.string.memctl_clear_done)
                    }
                },
            )
            is Pending.Forget -> Confirm(
                stringResource(Res.string.memctl_forget_confirm), stringResource(Res.string.memctl_forget_yes), "memory-forget-yes",
                onNo = { pending = null },
                onYes = {
                    pending = null
                    launchWork {
                        keeper.controller.forgetEpisodeFrom(ask.row.bank, ask.row.id)
                        listing = keeper.controller.episodeListing()
                        Said(Res.string.memctl_forget_done)
                    }
                },
            )
            is Pending.Retain -> Confirm(
                stringResource(Res.string.memctl_retention_confirm, ask.choice.days ?: 0, ask.goesNow), stringResource(Res.string.memctl_retention_yes), "memory-retention-yes",
                onNo = { pending = null },
                onYes = {
                    pending = null
                    update { it.copy(rawRetention = ask.choice.toRetention()) }
                    said = Said(Res.string.memctl_retention_saved_days, listOf(ask.choice.days ?: 0))
                },
            )
            Pending.Restore -> Confirm(
                stringResource(Res.string.memctl_restore_confirm), stringResource(Res.string.memctl_restore_yes), "memory-restore-yes",
                onNo = { pending = null },
                onYes = {
                    pending = null
                    launchWork {
                        val files = keeper.files ?: return@launchWork Said(Res.string.memctl_backup_unavailable)
                        val outcome = MemoryBackup.restore(keeper.controller, LocalFileMemoryBackupDestination(files), passphrase)
                        listing = null
                        outcome.said()
                    }
                },
            )
        }

        // Export: plain copies, into the folder the keeper picks.
        Text(stringResource(Res.string.memctl_export_title), style = sectionTitle)
        Text(stringResource(Res.string.memctl_export_lead), style = deviceDim)
        HudAction(stringResource(Res.string.memctl_export_notes), {
            launchWork {
                val folder = exportFolder(keeper) ?: return@launchWork Said(Res.string.memctl_export_no_folder)
                val stamp = MemoryWebExport.stampOf(keeper.now())
                val banks = keeper.controller.heldBanks()
                var written = 0
                var failed = 0
                banks.forEachIndexed { index, bank ->
                    val subfolder = MemoryWebExport.subfolderFor(if (banks.size > 1) "$stamp ${index + 1}" else stamp)
                    val result = MemoryWebExport.export(keeper.controller.webSourceForRun(bank), subfolder)
                    written += result.written
                    failed += result.failed
                }
                if (failed == 0) Said(Res.string.memctl_export_notes_done, listOf(written, folder.displayName))
                else Said(Res.string.memctl_export_notes_partial, listOf(written, folder.displayName, failed))
            }
        }, enabled = !busy, tag = "memory-export-notes")
        HudAction(stringResource(Res.string.memctl_export_json), {
            launchWork {
                val folder = exportFolder(keeper) ?: return@launchWork Said(Res.string.memctl_export_no_folder)
                val service = keeper.folders ?: return@launchWork Said(Res.string.memctl_export_unavailable)
                val stamp = MemoryWebExport.stampOf(keeper.now())
                val name = service.write(folder.ref, MemoryWebExport.subfolderFor(stamp), "memory.json", keeper.controller.exportEverythingJson())
                if (name == null) Said(Res.string.memctl_failed) else Said(Res.string.memctl_export_json_done, listOf(folder.displayName))
            }
        }, enabled = !busy, tag = "memory-export-json")

        // How long raw history is kept.
        Text(stringResource(Res.string.memctl_retention_title), style = sectionTitle)
        Text(stringResource(Res.string.memctl_retention_lead), style = deviceDim)
        val chosen = RawRetentionChoice.of(settings.rawRetention)
        Text(
            when {
                chosen == RawRetentionChoice.KeepAll -> stringResource(Res.string.memctl_retention_now_all)
                chosen != null -> stringResource(Res.string.memctl_retention_now_days, chosen.days ?: 0)
                else -> stringResource(Res.string.memctl_retention_now_other)
            },
            style = deviceDim,
        )
        RawRetentionChoice.entries.forEach { choice ->
            if (choice == chosen) return@forEach
            val label = when (choice) {
                RawRetentionChoice.KeepAll -> stringResource(Res.string.memctl_retention_keep_all)
                RawRetentionChoice.Days365 -> stringResource(Res.string.memctl_retention_year)
                else -> stringResource(Res.string.memctl_retention_days, choice.days ?: 0)
            }
            HudAction(label, {
                if (choice == RawRetentionChoice.KeepAll) {
                    // Keeping everything deletes nothing, so it needs no yes.
                    update { it.copy(rawRetention = MemoryRawRetention.KeepAll) }
                    said = Said(Res.string.memctl_retention_saved_all)
                } else {
                    scope.launch {
                        val goes = runCatching { keeper.controller.rawHistoryThatWouldGo(choice.toRetention()) }.getOrDefault(0)
                        pending = Pending.Retain(choice, goes)
                    }
                }
            }, enabled = !busy, tag = "memory-retention-${choice.name.lowercase()}")
        }

        // Sealed backup and restore, to a file the keeper saves anywhere.
        Text(stringResource(Res.string.memctl_backup_title), style = sectionTitle)
        if (keeper.files == null) {
            Text(stringResource(Res.string.memctl_backup_unavailable), style = deviceDim)
        } else {
            Text(stringResource(Res.string.memctl_backup_lead), style = deviceDim)
            HudField(
                passphrase, { passphrase = it }, stringResource(Res.string.memctl_backup_passphrase_hint),
                stringResource(Res.string.memctl_backup_passphrase_label), hidden = true,
            )
            if (passphrase.isNotEmpty() && !busy) {
                HudAction(stringResource(Res.string.memctl_backup_now), {
                    launchWork {
                        val files = keeper.files ?: return@launchWork Said(Res.string.memctl_backup_unavailable)
                        MemoryBackup.backUp(keeper.controller, LocalFileMemoryBackupDestination(files), passphrase, keeper.now()).said()
                    }
                }, tag = "memory-backup-now")
                HudAction(stringResource(Res.string.memctl_restore), { pending = Pending.Restore }, tag = "memory-restore")
            }
            Text(stringResource(Res.string.memctl_backup_clouds), style = deviceDim)
        }

        said?.let { Text(stringResource(it.res, *it.args.toTypedArray()), style = deviceDim) }
    }
}

/** A question that erases something, with the words for yes and a way out. */
@Composable
private fun Confirm(question: String, yes: String, yesTag: String, onNo: () -> Unit, onYes: () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(question, style = deviceDim)
        HudAction(yes, onYes, tag = yesTag)
        HudAction(stringResource(Res.string.memctl_cancel), onNo, tag = "$yesTag-cancel")
    }
}

/** The folder exports go into: the one chosen before, or one the keeper picks now. Null when there is none to use. */
private suspend fun exportFolder(keeper: MemoryKeeperActions): ArtifactFolderRef? {
    ArtifactFolderSettings.folder(MemoryWebExport.FOLDER_KEY)?.let { return it }
    val service = keeper.folders ?: return null
    val picked = service.chooseFolder() ?: return null
    ArtifactFolderSettings.setFolder(MemoryWebExport.FOLDER_KEY, picked)
    return picked
}

private fun MemoryBackupOutcome.said(): Said = when (this) {
    MemoryBackupOutcome.Cancelled -> Said(Res.string.memctl_backup_cancelled)
    is MemoryBackupOutcome.Saved -> Said(Res.string.memctl_backup_saved, listOf(where, banks))
    is MemoryBackupOutcome.Restored -> Said(Res.string.memctl_restore_done, listOf(banks))
    is MemoryBackupOutcome.Failed -> Said(
        when (failure) {
            MemoryBackupFailure.UnsupportedVersion -> Res.string.memctl_backup_newer
            MemoryBackupFailure.WrongPassphrase -> Res.string.memctl_backup_wrong_passphrase
            MemoryBackupFailure.CryptoUnavailable -> Res.string.memctl_backup_no_crypto
            MemoryBackupFailure.NotABackup, null -> Res.string.memctl_backup_not_a_backup
        },
    )
}
