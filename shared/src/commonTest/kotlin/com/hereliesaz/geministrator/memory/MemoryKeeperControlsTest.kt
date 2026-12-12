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
 * The controller's whole-memory controls behind Settings > Memory: listing, forgetting one episode, clearing everything, the plain export
 * and its restore, and how much raw history a retention choice would remove. Numbers are worked out by hand in each test.
 */
class MemoryKeeperControlsTest {
    private val day = 86_400_000L

    private class Fixture(val controller: MemoryLayerController, val a: InMemoryMemoryStore, val b: InMemoryMemoryStore)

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

    private suspend fun MemoryStore.addEpisode(id: String, prompt: String, createdAt: Long) {
        val snapshot = read()
        val episode = MemoryEpisode(id = MemoryEpisodeId(id), sourceSessionId = id, userPrompt = prompt, chunks = emptyList(), createdAtEpochMillis = createdAt)
        check(commit(snapshot.revision, MemoryStoreMutation(episodesToAdd = listOf(episode))))
    }

    /** One session in swarm A (closed at 3,000), two in swarm B (1,000 and 2,000). */
    private suspend fun Fixture.seed() {
        a.session("wf-a", "a1", "Newest session.\nIts second line.", 3_000L)
        b.session("wf-b", "b1", "Oldest session", 1_000L)
        b.session("wf-b", "b2", "Middle session", 2_000L)
    }

    @Test
    fun theListingIsNewestFirstAcrossSwarmsWithTheFirstLineAsPreview() = runBlocking {
        val f = fixture()
        f.seed()
        val rows = f.controller.episodeListing()
        assertEquals(listOf(3_000L, 2_000L, 1_000L), rows.map { it.createdAtEpochMillis })
        assertEquals(listOf("wf-a", "wf-b", "wf-b"), rows.map { it.bank })
        assertEquals(listOf("Newest session.", "Middle session", "Oldest session"), rows.map { it.preview })
        assertEquals(listOf(false, false, false), rows.map { it.purged })
    }

    @Test
    fun aPreviewIsCutAtEightyCharactersAndSkipsBlankLines() {
        assertEquals("x".repeat(80), episodePreview("x".repeat(100)))
        assertEquals("second", episodePreview("\n  \n second \nthird"))
        assertEquals("", episodePreview("  \n "))
    }

    @Test
    fun forgettingOneEpisodeTouchesOnlyThatEpisodeInThatSwarm() = runBlocking {
        val f = fixture()
        f.seed()
        val middle = f.controller.episodeListing().first { it.preview == "Middle session" }
        f.controller.forgetEpisodeFrom(middle.bank, middle.id)
        assertEquals(listOf("Newest session.", "Oldest session"), f.controller.episodeListing().map { it.preview })
        assertEquals(1, f.a.read().episodes.size)
        assertEquals(1, f.b.read().episodes.size)
    }

    @Test
    fun clearingEverythingEmptiesEverySwarmAndKeepsTheSelection() = runBlocking {
        val f = fixture()
        f.seed()
        f.controller.selectBank("wf-b")
        f.controller.clearEverything()
        assertEquals(emptyList<MemoryEpisodeListing>(), f.controller.episodeListing())
        assertEquals(0, f.a.read().episodes.size)
        assertEquals(0, f.b.read().episodes.size)
        assertEquals("wf-b", f.controller.selectedBank.value)
    }

    @Test
    fun theWholeExportRestoresWhatWasClearedAndCountsTheSwarms() = runBlocking {
        val f = fixture()
        f.controller.updateSettings { it.copy(consolidationPaused = true) }
        f.seed()
        val exported = f.controller.exportEverythingJson()
        f.controller.clearEverything()
        assertEquals(0, f.controller.episodeListing().size)

        assertEquals(2, f.controller.restoreEverythingJson(exported))
        assertEquals(listOf("Newest session.", "Middle session", "Oldest session"), f.controller.episodeListing().map { it.preview })
    }

    @Test
    fun aRestoreOnlyReplacesTheSwarmsItNames() = runBlocking {
        val f = fixture()
        f.controller.updateSettings { it.copy(consolidationPaused = true) }
        f.b.session("wf-b", "b1", "Only in B", 1_000L)
        val whole = MemoryBackupPayloadJson.decodePayload(f.controller.exportEverythingJson())
        val onlyB = MemoryBackupPayloadJson.encodePayload(whole.copy(banks = whole.banks.filterKeys { it == "wf-b" }))
        f.controller.clearEverything()
        f.a.session("wf-a", "a1", "Kept in A", 5_000L)

        assertEquals(1, f.controller.restoreEverythingJson(onlyB))
        // Swarm A was not named, so it keeps what it had; swarm B has its session back. Newest first.
        assertEquals(listOf("Kept in A", "Only in B"), f.controller.episodeListing().map { it.preview })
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
        assertEquals(listOf("Kept"), f.controller.episodeListing().map { it.preview })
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

    /**
     * Now is day 100. Episodes were banked on day 5 (95 days old), day 20 (80 days old) and day 80 (20 days old). Each age cap removes the raw text
     * of the episodes older than it: 90 days takes one, 30 days takes two, keeping everything takes none.
     */
    @Test
    fun aRetentionChoiceSaysHowManyEpisodesItWouldTakeBeforeItIsApplied() = runBlocking {
        val f = fixture(now = 100 * day)
        // Added straight to the banks, with nothing waiting in any queue: raw text still waiting for consolidation is never removed.
        f.a.addEpisode("a1", "Day five", 5 * day)
        f.a.addEpisode("a2", "Day twenty", 20 * day)
        f.b.addEpisode("b1", "Day eighty", 80 * day)
        assertEquals(1, f.controller.rawHistoryThatWouldGo(RawRetentionChoice.Days90.toRetention()))
        assertEquals(2, f.controller.rawHistoryThatWouldGo(RawRetentionChoice.Days30.toRetention()))
        assertEquals(0, f.controller.rawHistoryThatWouldGo(RawRetentionChoice.KeepAll.toRetention()))
        // Asking changed nothing.
        assertEquals(listOf(false, false, false), f.controller.episodeListing().map { it.purged })
    }

    @Test
    fun theDefaultKeepsEverythingAndRemovesNothing() {
        assertEquals(MemoryRawRetention.KeepAll, MemoryLayerSettings().rawRetention)
        assertEquals(RawRetentionChoice.KeepAll, RawRetentionChoice.of(MemoryLayerSettings().rawRetention))
    }

    @Test
    fun retentionChoicesAreWholeDaysInMilliseconds() {
        // 30 x 86,400,000 = 2,592,000,000; 90 x = 7,776,000,000; 365 x = 31,536,000,000.
        assertEquals(2_592_000_000L, RawRetentionChoice.Days30.toRetention().maxAgeMillis)
        assertEquals(7_776_000_000L, RawRetentionChoice.Days90.toRetention().maxAgeMillis)
        assertEquals(31_536_000_000L, RawRetentionChoice.Days365.toRetention().maxAgeMillis)
        assertEquals(MemoryRawRetention.Mode.KeepAll, RawRetentionChoice.KeepAll.toRetention().mode)
        RawRetentionChoice.entries.forEach { assertEquals(it, RawRetentionChoice.of(it.toRetention())) }
    }

    @Test
    fun aRetentionTheScreenDoesNotOfferIsNotMistakenForAChoice() {
        assertEquals(null, RawRetentionChoice.of(MemoryRawRetention(MemoryRawRetention.Mode.CapBySize, maxCharacters = 1_000L)))
        assertEquals(null, RawRetentionChoice.of(MemoryRawRetention(MemoryRawRetention.Mode.CapByAge, maxAgeMillis = 45 * day)))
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
