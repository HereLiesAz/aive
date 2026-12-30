package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.ProjectFileDescriptor
import com.hereliesaz.geministrator.ProjectFileReadResult
import com.hereliesaz.geministrator.ProjectFileService
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Backing up and restoring through a local file, end to end with the real sealing: what the file holds, that a wrong passphrase changes nothing,
 * and that the right one brings every swarm's memory back. The file is a string held by a stand-in for the platform's pickers.
 */
class MemoryBackupFlowTest {
    /** The pickers, as a keeper would use them: one saved file, offered again when asked to open. */
    private class FakeFiles : ProjectFileService {
        var savedName: String? = null
        var saved: String? = null
        override suspend fun detected(): List<ProjectFileDescriptor> = emptyList()
        override suspend fun saveDefault(fileName: String, content: String): ProjectFileDescriptor = error("not used")
        override suspend fun saveAs(fileName: String, content: String): ProjectFileDescriptor? = error("not used")
        override suspend fun read(descriptor: ProjectFileDescriptor): ProjectFileReadResult? = error("not used")
        override suspend fun chooseAndRead(): ProjectFileReadResult? = error("not used")

        override suspend fun saveMemoryBackupAs(fileName: String, content: String): ProjectFileDescriptor {
            savedName = fileName
            saved = content
            return ProjectFileDescriptor(id = fileName, displayName = fileName, locationLabel = "test")
        }

        override suspend fun chooseAndReadMemoryBackup(): ProjectFileReadResult? =
            saved?.let { ProjectFileReadResult(ProjectFileDescriptor("f", "f", "test"), it) }
    }

    private suspend fun MemoryStore.session(workflow: String, id: String, prompt: String, closedAt: Long) {
        MemoryConsolidationQueue(this).enqueueSession(
            MemorySessionEnvelope(id, workflowRunId = workflow, userPrompt = prompt, parts = emptyList(), closedAtEpochMillis = closedAt),
        )
    }

    private val passphrase = "a long enough passphrase"

    @Test
    fun aBackupIsSealedAndRestoresEverySwarm() = runBlocking {
        val a = rustMemoryStore(allowExternalReferences = true)
        val b = rustMemoryStore(allowExternalReferences = true)
        val memory = MemoryLayerController(
            banks = rustMemoryBanks(mapOf("wf-a" to a, "wf-b" to b)),
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 1_000L },
        )
        memory.drainHeld = true
        a.session("wf-a", "a1", "The staging host is zebra-17.", 3_000L)
        b.session("wf-b", "b1", "Deploys run from main.", 1_000L)
        b.session("wf-b", "b2", "Signing keys live in the vault.", 2_000L)
        fun MemoryStoreMutation.into(store: MemoryStore) = runBlocking { assertTrue(store.commit(store.revision(), this@into)) }
        val episode = a.read().episodes.single()
        val section = MemorySection(MemorySectionId("sec"), episode.id, episode.chunks.mapTo(linkedSetOf()) { it.id }, 0, "The staging host is zebra-17.")
        val nodes = listOf("n1" to "zebra-17 is the staging host", "n2" to "staging runs on one host").map { (id, text) ->
            MemoryNode(MemoryNodeId(id), MemoryNodeKind.Summary, text, sourceEpisodeIds = setOf(episode.id), sourceSectionIds = setOf(section.id), salience = 0.75f, createdAtEpochMillis = 1L)
        }
        val link = MemoryEdge(MemoryEdgeId("l"), nodes[0].id, nodes[1].id, MemoryRelationKind.AssociatedWith, weight = 0.25f, createdAtEpochMillis = 1L)
        MemoryStoreMutation(sectionsToAdd = listOf(section), nodesToAdd = nodes, edgesToAdd = listOf(link)).into(a)
        val files = FakeFiles()
        val destination = LocalFileMemoryBackupDestination(files)

        // Back up: two swarms, under the file name the picker was offered, and nothing readable in the file.
        val saved = MemoryBackup.backUp(memory, destination, passphrase, nowEpochMillis = 5_000L)
        assertEquals(MemoryBackupOutcome.Saved("The Aive memory.aive-memory", 2), saved)
        assertEquals("The Aive memory.aive-memory", files.savedName)
        val file = assertNotNull(files.saved)
        assertTrue("aive.memory-backup" in file)
        assertFalse("zebra-17" in file, "the file must not hold the notes in the clear")
        assertFalse("vault" in file, "the file must not hold the notes in the clear")

        // A restore adds to what is held; it never replaces it. A wrong passphrase changes nothing.
        val held = listOf(a.read().episodes, b.read().episodes)
        assertEquals(1, held[0].size)
        assertEquals(2, held[1].size)
        assertEquals(MemoryBackupOutcome.Failed(MemoryBackupFailure.WrongPassphrase), MemoryBackup.restore(memory, destination, "not it"))
        assertEquals(held, listOf(a.read().episodes, b.read().episodes))

        // The right one, over the memory it came from, finds every record already held and adds nothing.
        val before = a.read()
        assertEquals(MemoryBackupOutcome.Restored(2), MemoryBackup.restore(memory, destination, passphrase))
        assertEquals(held, listOf(a.read().episodes, b.read().episodes))
        assertEquals(before.nodes, a.read().nodes)

        // Into banks that hold nothing it brings every swarm's records back as they were.
        val freshA = rustMemoryStore(allowExternalReferences = true)
        val freshB = rustMemoryStore(allowExternalReferences = true)
        val fresh = MemoryLayerController(
            banks = rustMemoryBanks(mapOf("wf-a" to freshA, "wf-b" to freshB)),
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 1_000L },
        )
        fresh.drainHeld = true
        assertEquals(MemoryBackupOutcome.Restored(2), MemoryBackup.restore(fresh, destination, passphrase))
        val after = freshA.read()
        assertEquals(before.episodes.toSet(), after.episodes.toSet())
        assertEquals(b.read().episodes.toSet(), freshB.read().episodes.toSet())
        assertEquals(before.sections.toSet(), after.sections.toSet())
        assertEquals(before.nodes.toSet(), after.nodes.toSet())
        assertEquals(before.edges.toSet(), after.edges.toSet())
    }

    @Test
    fun cancellingThePickerSavesAndReadsNothing() = runBlocking {
        val memory = MemoryLayerController(
            banks = rustMemoryBanks(),
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
        )
        val nothing = object : MemoryBackupDestination {
            override val kind = MemoryBackupDestinationKind.LocalFile
            override suspend fun save(suggestedName: String, sealed: String): String? = null
            override suspend fun load(): String? = null
        }
        assertEquals(MemoryBackupOutcome.Cancelled, MemoryBackup.backUp(memory, nothing, passphrase, 1L))
        assertEquals(MemoryBackupOutcome.Cancelled, MemoryBackup.restore(memory, nothing, passphrase))
    }

    @Test
    fun aFileThatIsNotABackupChangesNothing() = runBlocking {
        val memory = MemoryLayerController(
            banks = rustMemoryBanks(),
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
        )
        val other = object : MemoryBackupDestination {
            override val kind = MemoryBackupDestinationKind.LocalFile
            override suspend fun save(suggestedName: String, sealed: String): String? = null
            override suspend fun load(): String? = "just some text"
        }
        assertEquals(MemoryBackupOutcome.Failed(MemoryBackupFailure.NotABackup), MemoryBackup.restore(memory, other, passphrase))
    }
}
