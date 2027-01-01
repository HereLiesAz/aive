package com.hereliesaz.geministrator.memory

import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Two devices and the file they share, with the real sealing and the real merge. */
class MemorySyncTest {
    /** The repository's file: a new mark with every write, and a write only over the version that was read. */
    private class SharedFile : MemorySyncFile {
        var held: SyncedMemory? = null
        var writes = 0

        override suspend fun read(): SyncedMemory? = held

        override suspend fun replace(sealed: String, mark: String?): Boolean {
            if (held?.mark != mark) return false
            held = SyncedMemory(sealed, (++writes).toString())
            return true
        }
    }

    private class Device {
        val store = rustMemoryStore(allowExternalReferences = true)
        val memory = MemoryLayerController(
            banks = rustMemoryBanks(mapOf("wf-a" to store)),
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 1_000L },
        ).also { it.drainHeld = true }

        suspend fun session(id: String, prompt: String) {
            MemoryConsolidationQueue(store).enqueueSession(
                MemorySessionEnvelope(id, workflowRunId = "wf-a", userPrompt = prompt, parts = emptyList(), closedAtEpochMillis = 1L),
            )
        }

        suspend fun node(id: String, text: String) {
            val episode = store.read().episodes.first { it.sourceSessionId == "a1" }
            val node = MemoryNode(
                MemoryNodeId(id), MemoryNodeKind.Summary, text, sourceEpisodeIds = setOf(episode.id), salience = 0.5f, createdAtEpochMillis = 1L,
            )
            assertTrue(store.commit(store.revision(), MemoryStoreMutation(nodesToAdd = listOf(node))))
        }

        suspend fun texts(): List<String> = store.read().nodes.filter { it.kind == MemoryNodeKind.Summary }.map { it.text }.sorted()
    }

    private val passphrase = "a long enough passphrase"

    private suspend fun Device.sync(file: SharedFile, words: String = passphrase) = MemorySync.sync(memory, file, words, 5_000L)

    @Test
    fun whatEachDeviceHoldsReachesTheOtherAndSyncingAgainWritesNothing(): Unit = runBlocking {
        val file = SharedFile()
        val first = Device()
        val second = Device()
        first.session("a1", "The staging host is zebra-17.")
        second.session("b1", "Deploys run from main.")

        assertEquals(MemorySyncOutcome.Synced(sent = true), first.sync(file))
        assertTrue("zebra-17" !in file.held!!.sealed)
        assertEquals(MemorySyncOutcome.Synced(sent = true), second.sync(file))
        assertEquals(MemorySyncOutcome.Synced(sent = false), first.sync(file))

        val sessions = listOf("a1", "b1")
        assertEquals(sessions, first.store.read().episodes.map { it.sourceSessionId }.sorted())
        assertEquals(sessions, second.store.read().episodes.map { it.sourceSessionId }.sorted())
        assertEquals(MemorySyncOutcome.Synced(sent = false), second.sync(file))
        assertEquals(MemorySyncOutcome.Synced(sent = false), first.sync(file))
        assertEquals(2, file.writes)
        assertEquals(sessions, first.store.read().episodes.map { it.sourceSessionId }.sorted())
    }

    @Test
    fun oneIdHeldTwoWaysIsKeptBothWaysOnBothDevicesAndSettles(): Unit = runBlocking {
        val file = SharedFile()
        val first = Device()
        val second = Device()
        first.session("a1", "The staging host is zebra-17.")
        first.sync(file)
        second.sync(file)
        first.node("n", "the host is zebra-17")
        second.node("n", "the host is okapi-3")

        first.sync(file)
        second.sync(file)
        first.sync(file)
        second.sync(file)

        val both = listOf("the host is okapi-3", "the host is zebra-17")
        assertEquals(both, first.texts())
        assertEquals(both, second.texts())
        // Nothing was replaced: each still holds its own under the id it gave it.
        assertEquals("the host is zebra-17", first.store.read().nodes.single { it.id.value == "n" }.text)
        assertEquals("the host is okapi-3", second.store.read().nodes.single { it.id.value == "n" }.text)
        val writes = file.writes
        assertEquals(MemorySyncOutcome.Synced(sent = false), first.sync(file))
        assertEquals(MemorySyncOutcome.Synced(sent = false), second.sync(file))
        assertEquals(writes, file.writes)
    }

    @Test
    fun aPassphraseThatDoesNotOpenTheFileChangesNothingOnEitherSide(): Unit = runBlocking {
        val file = SharedFile()
        val first = Device()
        val second = Device()
        first.session("a1", "The staging host is zebra-17.")
        first.sync(file)
        val written = file.held

        assertEquals(MemorySyncOutcome.Failed(MemoryBackupFailure.WrongPassphrase), second.sync(file, "not it"))
        assertEquals(written, file.held)
        assertNull(second.store.read().episodes.firstOrNull())
    }

    @Test
    fun aFileWrittenWhileThisDeviceWasWritingIsBroughtInFirst(): Unit = runBlocking {
        val file = SharedFile()
        val other = Device()
        other.session("b1", "Deploys run from main.")
        other.sync(file)
        val theirs = file.held!!
        file.held = null
        // The first read finds nothing; by the time of the write the other device's file is there.
        val racing = object : MemorySyncFile {
            override suspend fun read(): SyncedMemory? = file.read()
            override suspend fun replace(sealed: String, mark: String?): Boolean {
                if (mark == null && file.held == null) {
                    file.held = theirs
                    return false
                }
                return file.replace(sealed, mark)
            }
        }
        val first = Device()
        first.session("a1", "The staging host is zebra-17.")

        assertEquals(MemorySyncOutcome.Synced(sent = true), MemorySync.sync(first.memory, racing, passphrase, 5_000L))
        assertEquals(listOf("a1", "b1"), first.store.read().episodes.map { it.sourceSessionId }.sorted())
    }
}
