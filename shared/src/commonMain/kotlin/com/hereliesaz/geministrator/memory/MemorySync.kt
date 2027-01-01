package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/*
 * Sync across devices (docs/Private-Repository.md). Every device shares one sealed file, in the same form as a memory backup. A sync
 * brings the file in by the import's rules (MemoryAdditiveImport.kt: only additions), then writes the file again when this device holds
 * something it lacks. The passphrase is typed by the keeper on each device; it is not stored and not sent, and no key is in the file.
 */

/** The shared file as read: the sealed text, and the mark of that version of it. */
data class SyncedMemory(val sealed: String, val mark: String)

/** Where the shared file is kept. It sees sealed text only. */
interface MemorySyncFile {
    /** The file as it is now, or null when there is none yet. Throws when it cannot be read. */
    suspend fun read(): SyncedMemory?

    /** Writes [sealed] only while the file is still the version [mark] names (null: still not there). False when it has changed. */
    suspend fun replace(sealed: String, mark: String?): Boolean
}

/** What a sync did, for the words the keeper reads. */
sealed interface MemorySyncOutcome {
    /** Done. [sent] is false when the file already held everything here; [unreadable] swarms could not be read and were not sent. */
    data class Synced(val sent: Boolean, val unreadable: Int = 0) : MemorySyncOutcome

    /** The file could not be opened or used; nothing here and nothing there was changed. */
    data class Failed(val failure: MemoryBackupFailure) : MemorySyncOutcome

    /** The file kept changing while this device was writing it. What it held was brought in; nothing was written. */
    data object Changing : MemorySyncOutcome
}

object MemorySync {
    private const val ATTEMPTS = 3

    /**
     * Brings [file] into [memory] and writes it again when [memory] holds more. A file that [passphrase] does not open is never
     * written over. A file another device wrote in between is brought in again before anything is written.
     */
    suspend fun sync(
        memory: MemoryLayerController,
        file: MemorySyncFile,
        passphrase: String,
        nowEpochMillis: Long,
    ): MemorySyncOutcome {
        repeat(ATTEMPTS) {
            val there = file.read()
            var theirs: MemoryBackupPayload? = null
            if (there != null) {
                theirs = try {
                    val opened = withContext(Dispatchers.Default) { MemoryBackupCrypto.open(there.sealed, passphrase) }
                    memory.restoreEverythingJson(opened.plaintext)
                    MemoryBackupPayloadJson.decodePayload(opened.plaintext)
                } catch (failure: MemoryBackupException) {
                    return MemorySyncOutcome.Failed(failure.failure)
                } catch (failure: IllegalArgumentException) {
                    // A document that does not hold together, or is not JSON of this shape.
                    return MemorySyncOutcome.Failed(MemoryBackupFailure.NotABackup)
                }
            }
            val export = memory.exportEverything()
            val held = theirs
            if (held != null && !holdsMore(MemoryBackupPayloadJson.decodePayload(export.json), held)) {
                return MemorySyncOutcome.Synced(sent = false, unreadable = export.unreadable.size)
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
