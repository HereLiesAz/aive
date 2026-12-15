package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.memory.ChatArchiveDocument
import com.hereliesaz.geministrator.memory.ChatArchiveImportResult
import com.hereliesaz.geministrator.memory.MemoryLayerController
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.memadd_import_action
import com.hereliesaz.geministrator.resources.memadd_import_cancelled
import com.hereliesaz.geministrator.resources.memadd_import_done
import com.hereliesaz.geministrator.resources.memadd_import_empty
import com.hereliesaz.geministrator.resources.memadd_import_failed
import com.hereliesaz.geministrator.resources.memadd_import_lead
import com.hereliesaz.geministrator.resources.memadd_import_memory_off
import com.hereliesaz.geministrator.resources.memadd_import_nothing_new
import com.hereliesaz.geministrator.resources.memadd_import_title
import com.hereliesaz.geministrator.resources.memadd_import_too_big
import com.hereliesaz.geministrator.resources.memadd_import_unsupported
import com.hereliesaz.geministrator.resources.memadd_import_working
import com.hereliesaz.geministrator.resources.memadd_write_action
import com.hereliesaz.geministrator.resources.memadd_write_blank
import com.hereliesaz.geministrator.resources.memadd_write_done
import com.hereliesaz.geministrator.resources.memadd_write_failed
import com.hereliesaz.geministrator.resources.memadd_write_field
import com.hereliesaz.geministrator.resources.memadd_write_hint
import com.hereliesaz.geministrator.resources.memadd_write_lead
import com.hereliesaz.geministrator.resources.memadd_write_no_bank
import com.hereliesaz.geministrator.resources.memadd_write_title
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/*
 * Settings > Memory: bring in a chat export (MemoryLayerController.importChatArchives) and write a memory by hand
 * (MemoryLayerController.bankKeeperMemory). docs/Memory-layer.md ("chat-history import"), docs/Memory-Web.md ("Writing a memory").
 */

/** How one chat-history import ended, before it is worded. */
internal sealed interface ChatImportOutcome {
    data object Cancelled : ChatImportOutcome
    data class Imported(val added: Int, val alreadyRetained: Int) : ChatImportOutcome
    data object TooLarge : ChatImportOutcome
    data object Unsupported : ChatImportOutcome
    data object Empty : ChatImportOutcome
    data object MemoryOff : ChatImportOutcome
    data object Interrupted : ChatImportOutcome
}

/** How banking one hand-written memory ended. */
internal enum class WriteMemoryOutcome { Remembered, Blank, NoBank, Failed }

/** Sorts a failure of the import into a case the person can be told about. Cancellation is never sorted: it must pass through. */
internal fun classifyImportFailure(failure: Throwable): ChatImportOutcome {
    val said = failure.message.orEmpty()
    return when {
        failure is IllegalStateException && said.contains("Enable memory") -> ChatImportOutcome.MemoryOff
        failure is IllegalArgumentException && (said.contains("32 MiB") || said.contains("20,000") || said.contains("1–256")) -> ChatImportOutcome.TooLarge
        failure is IllegalArgumentException && said.contains("No supported chat messages") -> ChatImportOutcome.Empty
        failure is IllegalArgumentException || (failure is IllegalStateException && said.contains("Unsupported")) -> ChatImportOutcome.Unsupported
        else -> ChatImportOutcome.Interrupted
    }
}

/** Imports the chosen documents (null when the person chose none) and reports how it ended. */
internal suspend fun importChatHistory(
    controller: MemoryLayerController,
    chosen: List<ChatArchiveDocument>?,
): ChatImportOutcome {
    if (chosen.isNullOrEmpty()) return ChatImportOutcome.Cancelled
    return try {
        val result: ChatArchiveImportResult = controller.importChatArchives(chosen)
        ChatImportOutcome.Imported(result.added, result.alreadyRetained)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        classifyImportFailure(failure)
    }
}

/** Banks the person's own [text]; a blank text banks nothing. */
internal suspend fun writeMemoryByHand(controller: MemoryLayerController, text: String): WriteMemoryOutcome {
    if (text.isBlank()) return WriteMemoryOutcome.Blank
    return try {
        if (controller.bankKeeperMemory(text) == null) WriteMemoryOutcome.NoBank else WriteMemoryOutcome.Remembered
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        WriteMemoryOutcome.Failed
    }
}

private class MemoryLine(val res: StringResource, val args: List<Any> = emptyList())

private fun ChatImportOutcome.line(): MemoryLine = when (this) {
    ChatImportOutcome.Cancelled -> MemoryLine(Res.string.memadd_import_cancelled)
    is ChatImportOutcome.Imported ->
        if (added == 0) MemoryLine(Res.string.memadd_import_nothing_new, listOf(alreadyRetained))
        else MemoryLine(Res.string.memadd_import_done, listOf(added, alreadyRetained))
    ChatImportOutcome.TooLarge -> MemoryLine(Res.string.memadd_import_too_big)
    ChatImportOutcome.Unsupported -> MemoryLine(Res.string.memadd_import_unsupported)
    ChatImportOutcome.Empty -> MemoryLine(Res.string.memadd_import_empty)
    ChatImportOutcome.MemoryOff -> MemoryLine(Res.string.memadd_import_memory_off)
    ChatImportOutcome.Interrupted -> MemoryLine(Res.string.memadd_import_failed)
}

private fun WriteMemoryOutcome.line(): MemoryLine = when (this) {
    WriteMemoryOutcome.Remembered -> MemoryLine(Res.string.memadd_write_done)
    WriteMemoryOutcome.Blank -> MemoryLine(Res.string.memadd_write_blank)
    WriteMemoryOutcome.NoBank -> MemoryLine(Res.string.memadd_write_no_bank)
    WriteMemoryOutcome.Failed -> MemoryLine(Res.string.memadd_write_failed)
}

private val addSectionTitle: TextStyle
    @Composable get() = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk)

/** Settings > Memory: Import chat history, and a field to write a memory by hand. */
@Composable
internal fun MemoryImportWriteControls(keeper: MemoryKeeperActions) {
    val scope = rememberCoroutineScope()
    var importing by remember { mutableStateOf(false) }
    var importSaid by remember { mutableStateOf<MemoryLine?>(null) }
    var draft by remember { mutableStateOf("") }
    var writing by remember { mutableStateOf(false) }
    var writeSaid by remember { mutableStateOf<MemoryLine?>(null) }
    val files = keeper.files

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (files != null) {
            Text(stringResource(Res.string.memadd_import_title), style = addSectionTitle)
            Text(stringResource(Res.string.memadd_import_lead), style = deviceDim)
            HudAction(
                stringResource(if (importing) Res.string.memadd_import_working else Res.string.memadd_import_action),
                {
                    if (!importing) {
                        importing = true
                        scope.launch {
                            importSaid = try {
                                var pickFailure: ChatImportOutcome? = null
                                val chosen = try {
                                    files.chooseChatArchive()
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (failure: Exception) {
                                    // The picker reads the file before it returns: a read failure is not a cancelled choice.
                                    pickFailure = classifyImportFailure(failure)
                                    null
                                }
                                // Parsing hashes, decodes and redacts a whole export: keep it off the UI dispatcher.
                                (pickFailure ?: withContext(Dispatchers.Default) { importChatHistory(keeper.controller, chosen) }).line()
                            } finally {
                                importing = false
                            }
                        }
                    }
                },
                enabled = !importing, tag = "memory-import-chat",
            )
            importSaid?.let { Text(stringResource(it.res, *it.args.toTypedArray()), style = deviceDim) }
        }

        Text(stringResource(Res.string.memadd_write_title), style = addSectionTitle)
        Text(stringResource(Res.string.memadd_write_lead), style = deviceDim)
        HudField(draft, { draft = it }, stringResource(Res.string.memadd_write_hint), stringResource(Res.string.memadd_write_field))
        HudAction(
            stringResource(Res.string.memadd_write_action),
            {
                if (!writing) {
                    writing = true
                    scope.launch {
                        try {
                            val outcome = writeMemoryByHand(keeper.controller, draft)
                            if (outcome == WriteMemoryOutcome.Remembered) draft = ""
                            writeSaid = outcome.line()
                        } finally {
                            writing = false
                        }
                    }
                }
            },
            enabled = !writing && draft.isNotBlank(), tag = "memory-write-memory",
        )
        writeSaid?.let { Text(stringResource(it.res, *it.args.toTypedArray()), style = deviceDim) }
    }
}
