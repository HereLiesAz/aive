package com.hereliesaz.geministrator.memory

import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * The controller's whole-memory controls behind Settings > Memory: the plain export and its restore, which only ever ADD. There is
 * no forgetting, clearing or trimming of memory, so none is tested but its absence (MemoryNeverDeletesTest).
 */
class MemoryKeeperControlsTest {
    private class Fixture(val controller: MemoryLayerController, val a: InMemoryMemoryStore, val b: InMemoryMemoryStore) {
        /** The first line of every held episode, newest first, across both swarms: what the keeper's memory holds. */
        suspend fun held(): List<String> =
            (a.read().episodes + b.read().episodes).sortedWith(compareByDescending<MemoryEpisode> { it.createdAtEpochMillis }.thenBy { it.id.value })
                .map { it.userPrompt.lineSequence().first().trim() }
    }

    private fun fixture(now: Long = 1_000L): Fixture {
        val a = InMemoryMemoryStore(allowExternalReferences = true)
        val b = InMemoryMemoryStore(allowExternalReferences = true)
        val controller = MemoryLayerController(
            banks = MemoryBanks.inMemory(mapOf("wf-a" to a, "wf-b" to b)),
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { now },
        )
        return Fixture(controller, a, b)
    }

    private suspend fun MemoryStore.session(workflow: String, id: String, prompt: String, closedAt: Long) {
        MemoryConsolidationQueue(this).enqueueSession(
            MemorySessionEnvelope(id, workflowRunId = workflow, userPrompt = prompt, parts = emptyList(), closedAtEpochMillis = closedAt),
        )
    }

    /** One session in swarm A (closed at 3,000), two in swarm B (1,000 and 2,000). */
    private suspend fun Fixture.seed() {
        a.session("wf-a", "a1", "Newest session.\nIts second line.", 3_000L)
        b.session("wf-b", "b1", "Oldest session", 1_000L)
        b.session("wf-b", "b2", "Middle session", 2_000L)
    }

    @Test
    fun theWholeExportComesBackAsNewRecordsBesideWhatIsHeld() = runBlocking {
        val f = fixture()
        f.controller.updateSettings { it.copy(consolidationPaused = true) }
        f.seed()
        val before = listOf(f.a.read(), f.b.read())
        val exported = f.controller.exportEverythingJson()

        assertEquals(2, f.controller.restoreEverythingJson(exported))
        // Every session is now held twice: what was there stays, and the file's copy is added.
        assertEquals(
            listOf("Newest session.", "Newest session.", "Middle session", "Middle session", "Oldest session", "Oldest session"),
            f.held(),
        )
        // Nothing that was held changed: each old episode is still there, exactly as it was.
        assertTrue(f.a.read().episodes.containsAll(before[0].episodes))
        assertTrue(f.b.read().episodes.containsAll(before[1].episodes))
    }

    @Test
    fun theSameDocumentRestoredTwiceIsHeldThreeTimesAndNothingIsDeduplicated() = runBlocking {
        val f = fixture()
        f.controller.updateSettings { it.copy(consolidationPaused = true) }
        f.b.session("wf-b", "b1", "Only in B", 1_000L)
        val exported = f.controller.exportEverythingJson()
        f.controller.restoreEverythingJson(exported)
        f.controller.restoreEverythingJson(exported)
        assertEquals(listOf("Only in B", "Only in B", "Only in B"), f.held())
        assertEquals(3, f.b.read().episodes.map { it.id }.distinct().size)
    }

    @Test
    fun aRestoreOnlyAddsToTheSwarmsItNames() = runBlocking {
        val f = fixture()
        f.controller.updateSettings { it.copy(consolidationPaused = true) }
        f.b.session("wf-b", "b1", "Only in B", 1_000L)
        val whole = MemoryBackupPayloadJson.decodePayload(f.controller.exportEverythingJson())
        val onlyB = MemoryBackupPayloadJson.encodePayload(whole.copy(banks = whole.banks.filterKeys { it == "wf-b" }))
        f.a.session("wf-a", "a1", "Kept in A", 5_000L)

        assertEquals(1, f.controller.restoreEverythingJson(onlyB))
        // Swarm A was not named, so it is untouched; swarm B holds its own session and the file's. Newest first.
        assertEquals(listOf("Kept in A", "Only in B", "Only in B"), f.held())
        assertEquals(1, f.a.read().episodes.size)
    }

    @Test
    fun anImportedGraphKeepsItsLinksBetweenItsOwnNewRecords() = runBlocking {
        val f = fixture()
        f.controller.updateSettings { it.copy(consolidationPaused = true) }
        val episode = MemoryEpisode(MemoryEpisodeId("e1"), "s1", workflowRunId = "wf-a", userPrompt = "Cache moved", chunks = emptyList(), createdAtEpochMillis = 7L)
        val section = MemorySection(MemorySectionId("sec1"), episode.id, emptySet(), 0, "Cache moved")
        val n1 = MemoryNode(MemoryNodeId("n1"), MemoryNodeKind.Context, "The cache moved.", sourceEpisodeIds = setOf(episode.id), sourceSectionIds = setOf(section.id), createdAtEpochMillis = 7L)
        val n2 = MemoryNode(MemoryNodeId("n2"), MemoryNodeKind.NounTag, "cache", sourceEpisodeIds = setOf(episode.id), createdAtEpochMillis = 7L)
        val edge = MemoryEdge(MemoryEdgeId("e-n2-n1"), n2.id, n1.id, MemoryRelationKind.Indexes, createdAtEpochMillis = 7L)
        val payload = MemoryBackupPayloadJson.encodePayload(
            MemoryBackupPayload(banks = mapOf("wf-a" to MemorySnapshot(episodes = listOf(episode), sections = listOf(section), nodes = listOf(n1, n2), edges = listOf(edge)))),
        )
        f.controller.restoreEverythingJson(payload)
        f.controller.restoreEverythingJson(payload)
        val held = f.a.read()
        assertEquals(2, held.episodes.size)
        assertEquals(4, held.nodes.size)
        assertEquals(2, held.edges.size)
        // Each copy points at its own new records, not at the other copy's.
        held.edges.forEach { link ->
            val from = held.nodes.first { it.id == link.from }
            val to = held.nodes.first { it.id == link.to }
            assertEquals(from.sourceEpisodeIds, to.sourceEpisodeIds)
        }
        assertEquals(2, held.nodes.map { it.sourceEpisodeIds.single() }.distinct().size)
    }

    @Test
    fun importingASwarmExportTwiceAddsTwiceAndLeavesTheHeldRecordsAlone() = runBlocking {
        val f = fixture()
        f.controller.updateSettings { it.copy(consolidationPaused = true) }
        f.controller.selectBank("wf-a")
        f.a.session("wf-a", "a1", "Held already", 1_000L)
        val held = f.a.read()
        val exported = f.controller.exportJson()

        f.controller.importJson(exported)
        assertEquals(listOf("Held already", "Held already"), f.a.read().episodes.map { it.userPrompt })
        f.controller.importJson(exported)
        assertEquals(3, f.a.read().episodes.size)
        // The record that was held is exactly as it was.
        assertTrue(f.a.read().episodes.contains(held.episodes.single()))
        assertEquals(0, f.b.read().episodes.size)
    }

    @Test
    fun aDocumentThatDoesNotHoldTogetherWritesNothing() = runBlocking {
        val f = fixture()
        f.controller.updateSettings { it.copy(consolidationPaused = true) }
        f.a.session("wf-a", "a1", "Kept", 1_000L)
        val ghost = MemoryNode(
            MemoryNodeId("n1"), MemoryNodeKind.Context, "Cites an episode the document does not hold.",
            sourceEpisodeIds = setOf(MemoryEpisodeId("ghost")), createdAtEpochMillis = 1L,
        )
        val broken = MemoryBackupPayloadJson.encodePayload(MemoryBackupPayload(banks = mapOf("wf-a" to MemorySnapshot(nodes = listOf(ghost)))))
        assertFailsWith<IllegalArgumentException> { f.controller.restoreEverythingJson(broken) }
        assertEquals(listOf("Kept"), f.held())
    }

    @Test
    fun aNoteMarkedAsAnotherSwarmsIsRefused() = runBlocking {
        val f = fixture()
        val episode = MemoryEpisode(MemoryEpisodeId("e1"), "s1", userPrompt = "p", chunks = emptyList(), createdAtEpochMillis = 1L)
        val foreign = MemoryNode(
            MemoryNodeId("n1"), MemoryNodeKind.Context, "Made by swarm B.", sourceEpisodeIds = setOf(episode.id), createdAtEpochMillis = 1L,
            metadata = mapOf(PRODUCED_BY_WORKFLOW to "wf-b"),
        )
        val payload = MemoryBackupPayloadJson.encodePayload(MemoryBackupPayload(banks = mapOf("wf-a" to MemorySnapshot(episodes = listOf(episode), nodes = listOf(foreign)))))
        assertFailsWith<IllegalArgumentException> { f.controller.restoreEverythingJson(payload) }
        assertEquals(0, f.a.read().episodes.size)
    }

    @Test
    fun notJsonOfThisShapeIsRefused() = runBlocking<Unit> {
        val f = fixture()
        assertFailsWith<IllegalArgumentException> { f.controller.restoreEverythingJson("not json") }
        assertFailsWith<IllegalArgumentException> { f.controller.restoreEverythingJson("{\"formatVersion\":2}") }
    }

    @Test
    fun stageNamesReadAsWords() {
        assertEquals("sectioner", MemoryMicroAgentRole.Sectioner.stageWords())
        assertEquals("salience filter", MemoryMicroAgentRole.SalienceFilter.stageWords())
        assertEquals("condensation rewriter", MemoryMicroAgentRole.CondensationRewriter.stageWords())
    }

    @Test
    fun onlyStagesThatGoToAHostedModelNowAreNamed() {
        val hosted = MemoryStageEngine(MemoryEngineKind.HostedModel, providerId = "openai", model = "m1")
        val file = MemoryLayerSettings(
            engines = mapOf(
                MemoryMicroAgentRole.SummarySynthesizer to hosted,
                MemoryMicroAgentRole.Sectioner to MemoryStageEngine(MemoryEngineKind.LocalModel),
                MemoryMicroAgentRole.CategoryClassifier to hosted,
            ),
        )
        // Nothing hosted here yet: the two hosted stages are named, in stage order (Summary comes before Category).
        assertEquals(
            listOf(MemoryMicroAgentRole.SummarySynthesizer, MemoryMicroAgentRole.CategoryClassifier),
            newHostedMemoryStages(file, MemoryLayerSettings()),
        )
        // Summary already goes to the same source and model; only Category is new.
        val already = MemoryLayerSettings(engines = mapOf(MemoryMicroAgentRole.SummarySynthesizer to hosted))
        assertEquals(listOf(MemoryMicroAgentRole.CategoryClassifier), newHostedMemoryStages(file, already))
        // The same stage moved to another model is named again.
        val elsewhere = MemoryLayerSettings(engines = mapOf(MemoryMicroAgentRole.SummarySynthesizer to hosted.copy(model = "other")))
        assertTrue(MemoryMicroAgentRole.SummarySynthesizer in newHostedMemoryStages(file, elsewhere))
        // A file with no memory settings, or nothing hosted, names nothing.
        assertEquals(emptyList<MemoryMicroAgentRole>(), newHostedMemoryStages(null, MemoryLayerSettings()))
        assertEquals(emptyList<MemoryMicroAgentRole>(), newHostedMemoryStages(MemoryLayerSettings(), MemoryLayerSettings()))
    }
}
