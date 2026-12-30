package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.ProjectFileService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/*
 * What a memory backup holds and where it can be put. The notes and sources of every swarm's memory are the payload; it is sealed by
 * [MemoryBackupCrypto] before it reaches a [MemoryBackupDestination], so a destination only ever sees the sealed text.
 *
 * Not in a backup: settings, keys, downloaded models, procedures and the lineage between swarms (each restored swarm's memory stands on its
 * own). Keys are never in a backup of any kind.
 */

/** The unsealed payload: each swarm's own memory, by the swarm's id. */
@Serializable
data class MemoryBackupPayload(
    val formatVersion: Int = 1,
    val banks: Map<String, MemorySnapshot> = emptyMap(),
)

/** Everything held as one unsealed payload: how many swarms' memory is in it, and the swarms whose bank could not be read and is not. */
data class MemoryExport(val json: String, val banks: Int, val unreadable: List<String>)

/**
 * What kind of place a backup can go to. [LocalFile] and [GitHub] (the keeper's private repository) are built: the clouds need an OAuth client
 * (or a server address) the keeper has not supplied.
 */
enum class MemoryBackupDestinationKind { LocalFile, GitHub, GoogleDrive, Dropbox, WebDav, S3 }

/**
 * A place the keeper's sealed backup goes to and comes from. It receives text that is already sealed: an implementation never sees the passphrase
 * or the notes, and must not change the text. A cloud destination (Google Drive, Dropbox, WebDAV, S3) implements this and nothing else here changes.
 */
interface MemoryBackupDestination {
    val kind: MemoryBackupDestinationKind

    /** Stores [sealed] under [suggestedName]. Returns where it went (words for the keeper), or null when the keeper cancelled or nothing was stored. */
    suspend fun save(suggestedName: String, sealed: String): String?

    /** The sealed text the keeper chose, or null when they cancelled or nothing could be read. */
    suspend fun load(): String?
}

/** A file on this device or one the keeper's system can reach, saved and chosen through the platform's own pickers. */
class LocalFileMemoryBackupDestination(private val files: ProjectFileService) : MemoryBackupDestination {
    override val kind: MemoryBackupDestinationKind = MemoryBackupDestinationKind.LocalFile

    override suspend fun save(suggestedName: String, sealed: String): String? =
        files.saveMemoryBackupAs(suggestedName.asMemoryBackupFileName(), sealed)?.displayName

    override suspend fun load(): String? = files.chooseAndReadMemoryBackup()?.content
}

/** What backing up or restoring did, for the words the keeper reads. */
sealed interface MemoryBackupOutcome {
    /** The keeper cancelled, or the platform has no picker. */
    data object Cancelled : MemoryBackupOutcome

    /** Saved: where, how many swarms' memory it holds, and how many could not be read and are not in it. */
    data class Saved(val where: String, val banks: Int, val unreadable: Int = 0) : MemoryBackupOutcome

    /** Restored: how many swarms' memory was put back. */
    data class Restored(val banks: Int) : MemoryBackupOutcome

    /** Could not be opened ([MemoryBackupFailure]) or used. */
    data class Failed(val failure: MemoryBackupFailure?) : MemoryBackupOutcome
}

object MemoryBackup {
    /** Seals everything [memory] holds under [passphrase] and hands it to [destination]. */
    suspend fun backUp(
        memory: MemoryLayerController,
        destination: MemoryBackupDestination,
        passphrase: String,
        nowEpochMillis: Long,
        suggestedName: String = "The Aive memory",
    ): MemoryBackupOutcome {
        val export = memory.exportEverything()
        // 600,000 rounds of key derivation take a moment: off the main thread.
        val sealed = withContext(Dispatchers.Default) { MemoryBackupCrypto.seal(export.json, passphrase, nowEpochMillis) }
        val where = destination.save(suggestedName, sealed) ?: return MemoryBackupOutcome.Cancelled
        return MemoryBackupOutcome.Saved(where, export.banks, export.unreadable.size)
    }

    /**
     * Reads a sealed backup from [destination], opens it under [passphrase] and adds its swarms' memory beside what is held for the
     * same swarms. A wrong passphrase, a foreign file or a backup that does not hold together changes nothing.
     */
    suspend fun restore(
        memory: MemoryLayerController,
        destination: MemoryBackupDestination,
        passphrase: String,
    ): MemoryBackupOutcome {
        val sealed = destination.load() ?: return MemoryBackupOutcome.Cancelled
        val opened = try {
            withContext(Dispatchers.Default) { MemoryBackupCrypto.open(sealed, passphrase) }
        } catch (failure: MemoryBackupException) {
            return MemoryBackupOutcome.Failed(failure.failure)
        }
        return try {
            MemoryBackupOutcome.Restored(memory.restoreEverythingJson(opened.plaintext))
        } catch (failure: IllegalArgumentException) {
            // A document that does not hold together, or is not JSON of this shape (a serialization error is one too).
            MemoryBackupOutcome.Failed(MemoryBackupFailure.NotABackup)
        }
    }
}

internal object MemoryBackupPayloadJson {
    fun encodePayload(payload: MemoryBackupPayload): String =
        MemoryPersistence.defaultJson.encodeToString(MemoryBackupPayload.serializer(), payload)

    fun decodePayload(text: String): MemoryBackupPayload =
        MemoryPersistence.defaultJson.decodeFromString(MemoryBackupPayload.serializer(), text)
}
