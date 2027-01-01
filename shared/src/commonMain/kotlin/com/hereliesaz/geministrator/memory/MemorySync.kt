package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/*
 * Sync across devices (docs/Private-Repository.md, docs/Google-Drive.md). The sealed files are in the same form as a memory backup. In the
 * private repository every device shares one; in Google Drive each device writes its own and reads the others'. A sync brings in every file
 * by the import's rules (MemoryAdditiveImport.kt: only additions), then writes this device's file when no file already holds everything the
 * device does. The passphrase is typed by the keeper on each device; it is not stored and not sent, and no key is in a file.
 */

/** The file this device writes, as read: the sealed text, and the mark of that version of it. */
data class SyncedMemory(val sealed: String, val mark: String)

/** Where the synced memory is kept. It sees sealed text only. */
interface MemorySyncFile {
    /** The file as it is now, or null when there is none yet. Throws when it cannot be read. */
    suspend fun read(): SyncedMemory?

    /** The sealed files other devices keep beside this one, brought in and never written. None where all devices share one file. */
    suspend fun others(): List<String> = emptyList()

    /** Writes [sealed] only while the file is still the version [mark] names (null: still not there). False when it has changed. */
    suspend fun replace(sealed: String, mark: String?): Boolean
}

/** What a sync did, for the words the keeper reads. */
sealed interface MemorySyncOutcome {
    /** Done. [sent] is false when a file already held everything here; [unreadable] swarms could not be read and were not sent. */
    data class Synced(val sent: Boolean, val unreadable: Int = 0) : MemorySyncOutcome

    /** A file could not be opened or used; nothing there was changed, and a file that does not open changes nothing here either. */
    data class Failed(val failure: MemoryBackupFailure) : MemorySyncOutcome

    /** The file kept changing while this device was writing it. What it held was brought in; nothing was written. */
    data object Changing : MemorySyncOutcome
}

object MemorySync {
    private const val ATTEMPTS = 3

    /**
     * Brings [file] and the files beside it into [memory] and writes [file] again when [memory] holds more than each of them. Every file
     * is opened before any is brought in, so one that [passphrase] does not open changes nothing and nothing is written. A file another
     * device wrote in between is brought in again before anything is written.
     */
    suspend fun sync(
        memory: MemoryLayerController,
        file: MemorySyncFile,
        passphrase: String,
        nowEpochMillis: Long,
    ): MemorySyncOutcome {
        repeat(ATTEMPTS) {
            val there = file.read()
            val sealedThere = listOfNotNull(there?.sealed) + file.others()
            val theirs = try {
                val opened = withContext(Dispatchers.Default) { sealedThere.map { MemoryBackupCrypto.open(it, passphrase).plaintext } }
                val payloads = opened.map { MemoryBackupPayloadJson.decodePayload(it) }
                opened.forEach { memory.restoreEverythingJson(it) }
                payloads
            } catch (failure: MemoryBackupException) {
                return MemorySyncOutcome.Failed(failure.failure)
            } catch (failure: IllegalArgumentException) {
                // A document that does not hold together, or is not JSON of this shape.
                return MemorySyncOutcome.Failed(MemoryBackupFailure.NotABackup)
            }
            val export = memory.exportEverything()
            if (theirs.isNotEmpty()) {
                val mine = MemoryBackupPayloadJson.decodePayload(export.json)
                if (theirs.any { !holdsMore(mine, it) }) {
                    return MemorySyncOutcome.Synced(sent = false, unreadable = export.unreadable.size)
                }
            }
            val sealed = try {
                withContext(Dispatchers.Default) { MemoryBackupCrypto.seal(export.json, passphrase, nowEpochMillis) }
            } catch (failure: MemoryBackupException) {
                return MemorySyncOutcome.Failed(failure.failure)
            }
            if (file.replace(sealed, there?.mark)) return MemorySyncOutcome.Synced(sent = true, unreadable = export.unreadable.size)
        }
        return MemorySyncOutcome.Changing
    }
}
