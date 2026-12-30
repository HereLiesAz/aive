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
 * The controller's whole-memory controls behind the Memory place: the plain export and its restore, which only ever ADD. There is
 * no forgetting, clearing or trimming of memory, so none is tested but its absence (MemoryNeverDeletesTest).
 */
class MemoryKeeperControlsTest {
    private class Fixture(val controller: MemoryLayerController, val a: MemoryStore, val b: MemoryStore) {
        /** The first line of every held episode, newest first, across both swarms: what the keeper's memory holds. */
        suspend fun held(): List<String> =
            (a.read().episodes + b.read().episodes).sortedWith(compareByDescending<MemoryEpisode> { it.createdAtEpochMillis }.thenBy { it.id.value })
                .map { it.userPrompt.lineSequence().first().trim() }
    }

    private fun fixture(now: Long = 1_000L): Fixture {
        val a = rustMemoryStore(allowExternalReferences = true)
        val b = rustMemoryStore(allowExternalReferences = true)
        val controller = MemoryLayerController(
            banks = rustMemoryBanks(mapOf("wf-a" to a, "wf-b" to b)),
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
    fun restoringTheWholeExportOverWhatItCameFromAddsNothing() = runBlocking {
        val f = fixture()
        f.controller.drainHeld = true
        f.seed()
        val before = listOf(f.a.read(), f.b.read())
        val exported = f.controller.exportEverything().json

        assertEquals(2, f.controller.restoreEverythingJson(exported))
        assertEquals(before.map { it.episodes }, listOf(f.a.read().episodes, f.b.read().episodes))
        assertEquals(before.map { it.queue.size }, listOf(f.a.read().queue.size, f.b.read().queue.size))
    }

    @Test
    fun anAlteredRecordIsAddedBesideTheHeldOneAndOnlyOnce() = runBlocking {
        val f = fixture()
        f.controller.drainHeld = true
        f.b.session("wf-b", "b1", "Only in B", 1_000L)
        val whole = MemoryBackupPayloadJson.decodePayload(f.controller.exportEverything().json)
        val bank = whole.banks.getValue("wf-b")
        val altered = MemoryBackupPayloadJson.encodePayload(
            whole.copy(banks = mapOf("wf-b" to bank.copy(episodes = bank.episodes.map { it.copy(userPrompt = "Rewritten") }))),
        )
        f.controller.restoreEverythingJson(altered)
        f.controller.restoreEverythingJson(altered)
        assertEquals(listOf("Only in B", "Rewritten"), f.held().sorted())
        assertTrue(f.b.read().episodes.containsAll(bank.episodes))
    }

    @Test
    fun aRestoreOnlyAddsToTheSwarmsItNames() = runBlocking {
        val source = fixture()
        source.controller.drainHeld = true
        source.b.session("wf-b", "b1", "Only in B", 1_000L)
        val whole = MemoryBackupPayloadJson.decodePayload(source.controller.exportEverything().json)
        val onlyB = MemoryBackupPayloadJson.encodePayload(whole.copy(banks = whole.banks.filterKeys { it == "wf-b" }))
        val f = fixture()
        f.controller.drainHeld = true
        f.a.session("wf-a", "a1", "Kept in A", 5_000L)

        assertEquals(1, f.controller.restoreEverythingJson(onlyB))
        assertEquals(listOf("Kept in A", "Only in B"), f.held())
        assertEquals(1, f.a.read().episodes.size)
    }

    @Test
    fun aMatchingMemoryIsDiscardedAndAnAlteredOneSharesItsTag() = runBlocking {
        val f = fixture()
        f.controller.drainHeld = true
        val episode = MemoryEpisode(MemoryEpisodeId("e1"), "s1", workflowRunId = "wf-a", userPrompt = "Cache moved", chunks = emptyList(), createdAtEpochMillis = 7L)
        val section = MemorySection(MemorySectionId("sec1"), episode.id, emptySet(), 0, "Cache moved")
        val n1 = MemoryNode(MemoryNodeId("n1"), MemoryNodeKind.Context, "The cache moved.", sourceEpisodeIds = setOf(episode.id), sourceSectionIds = setOf(section.id), createdAtEpochMillis = 7L)
        val n2 = MemoryNode(memoryTagId("cache"), MemoryNodeKind.NounTag, "cache", sourceEpisodeIds = setOf(episode.id), createdAtEpochMillis = 7L)
        val tagged = MemoryTagged(n2.id, mapOf(n1.id.value to 1f))
        val payload = MemoryBackupPayloadJson.encodePayload(
            MemoryBackupPayload(banks = mapOf("wf-a" to MemorySnapshot(episodes = listOf(episode), sections = listOf(section), nodes = listOf(n1, n2), tagged = listOf(tagged)))),
        )
        f.controller.restoreEverythingJson(payload)
        f.controller.restoreEverythingJson(payload)
        assertEquals(1, f.a.read().episodes.size)
        assertEquals(n1.id, f.a.read().nodes.single { it.kind == MemoryNodeKind.Context }.id)

        val rewritten = payload.replace("The cache moved.", "The cache moved again.")
        f.controller.restoreEverythingJson(rewritten)
        f.controller.restoreEverythingJson(rewritten)
        val held = f.a.read()
        assertEquals(1, held.episodes.size)
        val copies = held.nodes.filter { it.kind == MemoryNodeKind.Context }
        assertEquals(2, copies.size)
        // One tag, and it finds both.
        assertEquals(n2.id, held.nodes.single { it.kind == MemoryNodeKind.NounTag }.id)
        assertEquals(copies.map { it.id.value }.toSet(), held.tagged.single().memories.keys)
    }

    @Test
    fun importingASwarmsOwnExportAddsNothing() = runBlocking {
        val f = fixture()
        f.controller.drainHeld = true
        f.controller.selectBank("wf-a")
        f.a.session("wf-a", "a1", "Held already", 1_000L)
        val held = f.a.read()
        val exported = f.controller.exportJson()

        f.controller.importJson(exported)
        f.controller.importJson(exported)
        assertEquals(held.episodes, f.a.read().episodes)
        assertEquals(0, f.b.read().episodes.size)
    }

    @Test
    fun aDocumentThatDoesNotHoldTogetherWritesNothing() = runBlocking {
        val f = fixture()
        f.controller.drainHeld = true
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
        assertEquals("association linker", MemoryMicroAgentRole.AssociationLinker.stageWords())
    }

    @Test
    fun onlyStagesThatGoToAHostedModelNowAreNamed() {
        val hosted = MemoryStageEngine(MemoryEngineKind.HostedModel, providerId = "openai", model = "m1")
        val file = MemoryLayerSettings(
            engines = mapOf(
                MemoryMicroAgentRole.SummarySynthesizer to hosted,
                MemoryMicroAgentRole.AssociationLinker to MemoryStageEngine(MemoryEngineKind.LocalModel),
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
