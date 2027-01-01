package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.hereliesaz.geministrator.memory.MemoryDeliveryLevel
import com.hereliesaz.geministrator.memory.MemoryLayerController
import com.hereliesaz.geministrator.memory.MemoryOrigin
import com.hereliesaz.geministrator.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/*
 * The Memory place, below its two switches: what is held, exporting, and sealed backups (docs/Keepers-Room.md, docs/PRIVACY.md). Nothing here
 * removes or overwrites memory: memory is never forgotten, cleared, trimmed or wiped, and a restore only adds to what is held.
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

/** Where a restore reads from. */
private enum class RestoreFrom { File, Repository, Drive }

/** What waits for the keeper's yes. */
private sealed interface Pending {
    /** A restore: from a file, the keeper's private repository or their Google Drive. */
    data class Restore(val from: RestoreFrom) : Pending
}

private val sectionTitle: TextStyle
    @Composable get() = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk)

@Composable
internal fun MemoryKeeperPanel(keeper: MemoryKeeperActions) {
    val scope = rememberLoggedScope()
    val usage by keeper.controller.rawUsage.collectAsState()
    // What came of the last thing asked, and whether it was the backup's: said under its own group, not at the foot of the page.
    var said by remember { mutableStateOf<Pair<Boolean, Said>?>(null) }
    var pending by remember { mutableStateOf<Pending?>(null) }
    var passphrase by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    /** Runs [work] off the click, one at a time; whatever it answers is shown, and a failure says so without detail. */
    fun launchWork(backup: Boolean = false, work: suspend () -> Said?) {
        if (busy) return
        busy = true
        scope.launch {
            said = try {
                work()?.let { backup to it }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: GoogleSignedOutException) {
                backup to Said(Res.string.repo_google_signed_out)
            } catch (failure: Exception) {
                backup to Said(Res.string.memctl_failed)
            } finally {
                busy = false
            }
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionItem {
            Text(
                if (usage.episodes == 0) stringResource(Res.string.memctl_held_none)
                else stringResource(Res.string.memctl_held, usage.episodes),
                style = deviceDim,
            )
        }

        // Export: plain copies, into the folder the keeper picks.
        SectionItem {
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
                    val result = MemoryWebExport.export(keeper.controller.webNoteFilesForRun(bank), subfolder)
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
                val export = keeper.controller.exportEverything()
                val name = service.write(folder.ref, MemoryWebExport.subfolderFor(stamp), "memory.json", export.json)
                when {
                    name == null -> Said(Res.string.memctl_failed)
                    export.unreadable.isEmpty() -> Said(Res.string.memctl_export_json_done, listOf(folder.displayName))
                    else -> Said(Res.string.memctl_export_json_partial, listOf(folder.displayName, export.unreadable.size))
                }
            }
        }, enabled = !busy, tag = "memory-export-json")
        said?.takeIf { !it.first }?.second?.let { Text(stringResource(it.res, *it.args.toTypedArray()), style = deviceDim) }
        }

        // Sealed backup and restore, to a file the keeper saves anywhere.
        SectionItem {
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
                    launchWork(backup = true) {
                        val files = keeper.files ?: return@launchWork Said(Res.string.memctl_backup_unavailable)
                        MemoryBackup.backUp(keeper.controller, LocalFileMemoryBackupDestination(files), passphrase, keeper.now()).said()
                    }
                }, tag = "memory-backup")
                HudAction(stringResource(Res.string.memctl_restore), { pending = Pending.Restore(RestoreFrom.File) }, tag = "memory-restore")
                if (PrivateRepositoryKeeper.repository != null) {
                    HudAction(stringResource(Res.string.memctl_backup_github), {
                        launchWork(backup = true) {
                            val repository = PrivateRepositoryKeeper.repository ?: return@launchWork Said(Res.string.memctl_backup_unavailable)
                            MemoryBackup.backUp(keeper.controller, GitHubMemoryBackupDestination(repository), passphrase, keeper.now()).said()
                        }
                    }, tag = "memory-backup-github")
                    HudAction(stringResource(Res.string.memctl_restore_github), { pending = Pending.Restore(RestoreFrom.Repository) }, tag = "memory-restore-github")
                }
                if (GoogleDriveKeeper.drive != null) {
                    HudAction(stringResource(Res.string.memctl_backup_google), {
                        launchWork(backup = true) {
                            val drive = GoogleDriveKeeper.drive ?: return@launchWork Said(Res.string.memctl_backup_unavailable)
                            val destination = GoogleDriveMemoryBackupDestination(drive, GoogleDriveKeeper.device())
                            MemoryBackup.backUp(keeper.controller, destination, passphrase, keeper.now()).said()
                        }
                    }, tag = "memory-backup-google")
                    HudAction(stringResource(Res.string.memctl_restore_google), { pending = Pending.Restore(RestoreFrom.Drive) }, tag = "memory-restore-google")
                }
            }
            // The one question that waits for a yes, under the button that asked it: restoring (which only adds).
            when (val asked = pending) {
                null -> Unit
                is Pending.Restore -> Confirm(
                    stringResource(Res.string.memctl_restore_confirm), stringResource(Res.string.memctl_restore_yes), "memory-restore-yes",
                    onNo = { pending = null },
                    onYes = {
                        pending = null
                        launchWork(backup = true) {
                            val from = when (asked.from) {
                                RestoreFrom.File -> keeper.files?.let(::LocalFileMemoryBackupDestination)
                                RestoreFrom.Repository -> PrivateRepositoryKeeper.repository?.let(::GitHubMemoryBackupDestination)
                                RestoreFrom.Drive -> GoogleDriveKeeper.drive?.let { GoogleDriveMemoryBackupDestination(it, GoogleDriveKeeper.device()) }
                            } ?: return@launchWork Said(Res.string.memctl_backup_unavailable)
                            MemoryBackup.restore(keeper.controller, from, passphrase).said()
                        }
                    },
                )
            }
            said?.takeIf { it.first }?.second?.let { Text(stringResource(it.res, *it.args.toTypedArray()), style = deviceDim) }
            Text(stringResource(Res.string.memctl_backup_clouds), style = deviceDim)
        }
        }
    }
}

/** A question with the words for yes and a way out. */
@Composable
private fun Confirm(question: String, yes: String, yesTag: String, onNo: () -> Unit, onYes: () -> Unit) {
    SectionItem {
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

/** How many memories recall has delivered, from inside and outside heredity, level by level. Counts only; nothing here steers recall. */
@Composable
internal fun DeliveredMemoryCounts(keeper: MemoryKeeperActions) {
    LaunchedEffect(keeper) { keeper.controller.loadDeliveryCounts() }
    val delivered by keeper.controller.deliveryCounts.collectAsState()
    Column(Modifier.fillMaxWidth()) {
        if (delivered.total == 0L) {
            Text(stringResource(Res.string.memctl_delivered_none), style = deviceDim)
        } else {
            Text(
                stringResource(
                    Res.string.memctl_delivered, delivered.total.toString(), delivered.insideHeredity.toString(),
                    delivered.outsideHeredity.toString(), delivered.of(MemoryOrigin.Unscoped).toString(),
                ),
                style = deviceDim,
            )
            MemoryDeliveryLevel.entries.filter { level -> delivered.at(level, *MemoryOrigin.entries.toTypedArray()) > 0L }.forEach { level ->
                Text(
                    stringResource(
                        Res.string.memctl_delivered_level,
                        stringResource(
                            when (level) {
                                MemoryDeliveryLevel.Tag -> Res.string.memctl_level_tag
                                MemoryDeliveryLevel.Phrase -> Res.string.memctl_level_phrase
                                MemoryDeliveryLevel.Gist -> Res.string.memctl_level_gist
                                MemoryDeliveryLevel.Summary -> Res.string.memctl_level_summary
                                MemoryDeliveryLevel.Detail -> Res.string.memctl_level_detail
                            },
                        ),
                        delivered.at(level, MemoryOrigin.Lineage, MemoryOrigin.Project, MemoryOrigin.Repository).toString(),
                        delivered.at(level, MemoryOrigin.Outside).toString(),
                        delivered.at(level, MemoryOrigin.Unscoped).toString(),
                    ),
                    style = deviceDim,
                )
            }
        }
        if (delivered.unreadableSegments > 0) Text(stringResource(Res.string.memctl_delivered_unreadable), style = deviceDim)
    }
}

private fun MemoryBackupOutcome.said(): Said = when (this) {
    MemoryBackupOutcome.Cancelled -> Said(Res.string.memctl_backup_cancelled)
    is MemoryBackupOutcome.Saved ->
        if (unreadable == 0) Said(Res.string.memctl_backup_saved, listOf(where, banks))
        else Said(Res.string.memctl_backup_saved_partial, listOf(where, banks, unreadable))
    is MemoryBackupOutcome.Restored ->
        if (unopened == 0) Said(Res.string.memctl_restore_done, listOf(banks))
        else Said(Res.string.memctl_restore_partial, listOf(banks, unopened))
    is MemoryBackupOutcome.Failed -> Said(failure.words())
}

/** The words for why sealed memory, a backup or the synced file, could not be used. */
internal fun MemoryBackupFailure?.words(): StringResource = when (this) {
    MemoryBackupFailure.UnsupportedVersion -> Res.string.memctl_backup_newer
    MemoryBackupFailure.WrongPassphrase -> Res.string.memctl_backup_wrong_passphrase
    MemoryBackupFailure.CryptoUnavailable -> Res.string.memctl_backup_no_crypto
    MemoryBackupFailure.NotABackup, null -> Res.string.memctl_backup_not_a_backup
}
