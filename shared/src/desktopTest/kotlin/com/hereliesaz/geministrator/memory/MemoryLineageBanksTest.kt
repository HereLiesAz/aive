package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.domain.RepositorySource
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.providers.AgentEvent
import com.hereliesaz.geministrator.providers.AgentOrchestrationContext
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.providers.ProviderActionResult
import com.hereliesaz.geministrator.workflow.ManagedSessionHandle
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Workflow banks and lineage: continuation, merge, project access, provenance, migration,
 * bridge-folded contrasts, the size curve and time ranges.
 */
class MemoryLineageBanksTest {
    private inner class World {
        val banks = rustMemoryBanks()
        val lineage = MemoryLineage()
        val memory = MemoryLayerController(
            banks = banks,
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            lineage = lineage,
            nowEpochMillis = { 1_000L },
        )

        fun view(workflow: String) = LineageMemoryStore(workflow, runBlocking { banks.store(workflow) }) {
            lineage.ancestorsOf(workflow).map { banks.store(it) }
        }

        /** Writes Context memories (one episode each) into [workflow]'s bank through its lineage view. */
        suspend fun write(workflow: String, vararg memories: Pair<String, String>, at: Long = 1L) {
            val view = view(workflow)
            val snapshot = view.read()
            assertTrue(
                view.commit(
                    snapshot.revision,
                    MemoryStoreMutation(
                        episodesToAdd = memories.map { (id, _) -> episode(id, workflow, at) },
                        nodesToAdd = memories.map { (id, text) -> node(id, text, at) },
                    ),
                ),
            )
        }

        suspend fun texts(hits: List<MemoryRecallHit>) = hits.map { it.node.text }
    }

    private fun episode(id: String, workflow: String?, at: Long = 1L, task: String? = null) = MemoryEpisode(
        id = MemoryEpisodeId("e-$id"),
        sourceSessionId = "s-$id",
        workflowRunId = workflow,
        taskRunId = task,
        userPrompt = "prompt",
        chunks = emptyList(),
        createdAtEpochMillis = at,
    )

    private fun node(id: String, text: String, at: Long = 1L, vararg episodes: String = arrayOf(id)) =
        MemoryNode(MemoryNodeId(id), MemoryNodeKind.Context, text, sourceEpisodeIds = episodes.mapTo(linkedSetOf()) { MemoryEpisodeId("e-$it") }, createdAtEpochMillis = at)

    // ---- lineage ----------------------------------------------------------------------------------

    @Test
    fun aRecallReadsOnlyTheNewestSiblingBanksAndTheLogIsDecodedOncePerChange() = runBlocking {
        val settings = MapSettings()
        val lineage = MemoryLineage(settings)
        lineage.registerWorkflow("me", "project-1", atEpochMillis = 1L)
        repeat(MemoryLineage.MAX_READ_ONLY_NEIGHBOURS + 8) { lineage.registerWorkflow("sibling-$it", "project-1", atEpochMillis = 2L + it) }

        val neighbours = lineage.readOnlyNeighboursOf("me")

        assertEquals(MemoryLineage.MAX_READ_ONLY_NEIGHBOURS, neighbours.size)
        assertEquals("sibling-${MemoryLineage.MAX_READ_ONLY_NEIGHBOURS + 7}", neighbours.last())
        assertTrue("sibling-0" !in neighbours)
        // A second instance over the same settings (another process view) still sees later writes.
        val other = MemoryLineage(settings)
        assertEquals(neighbours, other.readOnlyNeighboursOf("me"))
        lineage.registerWorkflow("late", "project-1", atEpochMillis = 99L)
        assertEquals("late", other.readOnlyNeighboursOf("me").last())
    }

    @Test
    fun aContinuationInheritsItsParentsBankAndContributesToItsOwn() = runBlocking<Unit> {
        val w = World()
        w.memory.registerWorkflow("root", "P")
        w.write("root", "r1" to "The keystore lives in the vault.")
        w.memory.registerWorkflow("next", "P", parents = listOf("root"))
        w.write("next", "n1" to "The keystore password rotates monthly.")

        val hits = w.memory.recallFor("next", "keystore")
        assertEquals(setOf("r1", "n1"), hits.map { it.node.id.value }.toSet())
        val inherited = hits.single { it.node.id.value == "r1" }.provenance!!
        assertEquals("root", inherited.producedByWorkflow)
        assertEquals(listOf("root", "next"), inherited.lineagePath)
        assertEquals("s-r1", inherited.producedBySession)
        // Nothing was copied: each bank holds only its own records.
        assertEquals(listOf("r1"), w.banks.store("root").read().nodes.map { it.id.value })
        assertEquals(listOf("n1"), w.banks.store("next").read().nodes.map { it.id.value })
        // The parent does not see its continuation's records as lineage.
        assertTrue(w.memory.recallFor("root", "keystore").filter { it.provenance?.readOnlyFromWorkflow == null }.none { it.node.id.value == "n1" })
    }

    @Test
    fun aMergeReadsBothAncestriesAndFlagsTheirContrastsWithoutResolvingThem() = runBlocking<Unit> {
        val w = World()
        w.memory.registerWorkflow("a", "P")
        w.memory.registerWorkflow("b", "P")
        w.write("a", "a1" to "I chose Postgres for the database.")
        w.write("b", "b1" to "I chose MySQL for the database.")
        val aBefore = w.banks.store("a").read()
        val bBefore = w.banks.store("b").read()

        w.memory.registerWorkflow("m", "P", parents = listOf("a", "b"))

        val merged = w.banks.store("m").read()
        assertEquals(listOf("diverges:a1|b1"), merged.edges.filter { it.relation == MemoryRelationKind.Diverges }.map { it.id.value })
        assertEquals(aBefore, w.banks.store("a").read())
        assertEquals(bBefore, w.banks.store("b").read())
        val hits = w.memory.recallFor("m", "database")
        val a1 = hits.single { it.node.id.value == "a1" }
        assertEquals(listOf("b1"), a1.conflicts.map { it.id.value })
        assertEquals(listOf("a", "m"), a1.provenance!!.lineagePath)
        assertEquals(listOf("b", "m"), hits.single { it.node.id.value == "b1" }.provenance!!.lineagePath)
        // Neither side is superseded: nothing was resolved.
        assertTrue(w.view("m").read().edges.none { it.relation == MemoryRelationKind.Supersedes })
    }

    @Test
    fun allProjectsParticipateInRecallWithReadOnlyProvenance() = runBlocking<Unit> {
        val w = World()
        w.memory.registerWorkflow("mine", "P")
        w.memory.registerWorkflow("sibling", "P")
        w.memory.registerWorkflow("elsewhere", "Q")
        w.write("mine", "m1" to "The release keystore is in the vault.")
        w.write("sibling", "s1" to "The staging keystore is in the bucket.")
        w.write("elsewhere", "x1" to "The other keystore is on a laptop.")
        val siblingBefore = w.banks.store("sibling").read()

        val hits = w.memory.recallFor("mine", "keystore")
        assertEquals(setOf("m1", "s1", "x1"), hits.map { it.node.id.value }.toSet())
        val sibling = hits.single { it.node.id.value == "s1" }
        assertEquals("Q", hits.single { it.node.id.value == "x1" }.provenance!!.projectId)
        assertEquals("sibling", sibling.provenance!!.readOnlyFromWorkflow)
        assertNull(sibling.provenance!!.lineagePath)
        assertTrue(sibling.sourceLabel().contains("read-only from workflow sibling"))
        assertEquals(siblingBefore, w.banks.store("sibling").read())

        // Project expansion records history; it is not required for cognitive recall.
        w.memory.expandProject("P", "Q", by = "user", reason = "Q was folded into P")
        assertTrue(w.memory.recallFor("mine", "keystore").any { it.node.id.value == "x1" && it.provenance?.readOnlyFromWorkflow == "elsewhere" })
        assertEquals(1, w.lineage.log().expansions.size)
    }

    /** Projects linked to one repository share it; recall walks run, project, repository, and copies nothing. */
    @Test
    fun recallWalksRunThenProjectThenRepository() = runBlocking<Unit> {
        val w = World()
        // Registered out of walk order, so bank registration order alone cannot produce it.
        w.memory.registerWorkflow("elsewhere", "R", repositoryId = "github:o/other")
        w.memory.registerWorkflow("cousin", "Q", repositoryId = "github:o/r")
        w.memory.registerWorkflow("sibling", "P", repositoryId = "github:o/r")
        w.memory.registerWorkflow("mine", "P", repositoryId = "github:o/r")
        w.write("elsewhere", "x1" to "The other keystore is on a laptop.")
        w.write("cousin", "q1" to "The staging keystore is in the bucket.")
        w.write("sibling", "s1" to "The staging keystore is in the bucket.")
        w.write("mine", "m1" to "The release keystore is in the vault.")

        assertEquals(listOf("sibling", "cousin"), w.lineage.heredityOf("mine"))
        assertEquals(listOf("sibling", "cousin"), w.lineage.readOnlyNeighboursOf("mine"))
        assertEquals(listOf("cousin", "sibling", "mine"), w.lineage.repositoryWorkflows("github:o/r"))
        val order = w.memory.recallFor("mine", "keystore").map { it.node.id.value }
        assertEquals(listOf("m1", "s1", "q1", "x1"), order, "The same text in two banks is held and recalled twice")
        assertEquals(listOf("q1"), w.banks.store("cousin").read().nodes.map { it.id.value })
    }

    @Test
    fun repositoryLinksAreAddOnlyAndKeyedByForgeOwnerAndName() = runBlocking<Unit> {
        val settings = MapSettings()
        val lineage = MemoryLineage(settings)
        lineage.registerWorkflow("a", "P", atEpochMillis = 1L, repositoryId = "github:o/r")
        assertTrue(!lineage.linkRepository("P", "github:o/r", 2L))
        assertTrue(lineage.linkRepository("P", "github:o/moved", 3L))
        assertEquals(listOf("github:o/r", "github:o/moved"), MemoryLineage(settings).repositoriesOf("P"))
        // Without a project there is nothing to link.
        lineage.registerWorkflow("loose", null, atEpochMillis = 4L, repositoryId = "github:o/r")
        assertEquals(listOf("a"), lineage.repositoryWorkflows("github:o/r"))

        assertEquals("github:o/r", memoryRepositoryKey(RepositoryRef("O", "R.git")))
        assertEquals("gitlab:o/r", memoryRepositoryKey(RepositoryRef("o", "r", source = RepositorySource.GitLab)))
        assertEquals("local:/src/r", memoryRepositoryKey(RepositoryRef("", "r", source = RepositorySource.Local, localPath = "/src/r/")))
        assertNull(memoryRepositoryKey(RepositoryRef("", "r")))
        assertNull(memoryRepositoryKey(null))
    }

    @Test
    fun aBankRefusesAnotherWorkflowsEpisodesAndForeignTags() = runBlocking<Unit> {
        val w = World()
        val store = w.view("a")
        assertFailsWith<MemoryCrossBankException> {
            store.commit(0, MemoryStoreMutation(episodesToAdd = listOf(episode("x", "b"))))
        }
        assertFailsWith<IllegalArgumentException> {
            store.commit(0, MemoryStoreMutation(nodesToAdd = listOf(node("n", "text").copy(sourceEpisodeIds = emptySet(), metadata = mapOf(PRODUCED_BY_WORKFLOW to "b")))))
        }
        assertEquals("session:t1", memoryWorkflowOf(null, "t1", "s1"))
    }

    @Test
    fun aCyclicContinuationIsRefused() = runBlocking<Unit> {
        val lineage = MemoryLineage()
        lineage.registerWorkflow("a", "P", atEpochMillis = 1)
        lineage.registerWorkflow("b", "P", listOf("a"), 2)
        assertFailsWith<IllegalArgumentException> { lineage.registerWorkflow("a", "P", listOf("b"), 3) }
    }

    @Test
    fun aCondensationAfterAMergeIsTaggedWithTheMergeAndReachesBothLineages() = runBlocking<Unit> {
        val w = World()
        w.memory.registerWorkflow("a", "P")
        w.memory.registerWorkflow("b", "P")
        w.write("a", "a1" to "The connection pool is shared.")
        w.write("b", "b1" to "The connection pool is shared.")
        w.memory.registerWorkflow("m", "P", parents = listOf("a", "b"))
        val view = w.view("m")
        val snapshot = view.read()
        val em = episode("m1", "m")
        assertTrue(
            view.commit(
                snapshot.revision,
                MemoryStoreMutation(
                    episodesToAdd = listOf(em),
                    nodesToAdd = listOf(node("m1", "The connection pool is shared.")),
                    edgesToAdd = listOf("a1" to "b1", "a1" to "m1", "b1" to "m1").map { (x, y) ->
                        MemoryEdge(MemoryEdgeId("sim-$x-$y"), MemoryNodeId(x), MemoryNodeId(y), MemoryRelationKind.SimilarTo, 0.95f, 5L)
                    },
                    queueUpserts = listOf(MemoryQueueEntry(MemoryQueueId("q"), 1L, em.id, stage = MemoryConsolidationStage.Consolidation, createdAtEpochMillis = 1L)),
                ),
            ),
        )
        val policy = MemoryConsolidationPolicy(maxSimilarPerKind = MemoryConsolidationPolicy().maxSimilarPerKind + (MemoryNodeKind.Context to 2))
        val consolidator = MemoryConsolidator(view, condenser(), policy)
        repeat(20) { if (consolidator.processNext(10L) is MemoryConsolidationResult.Idle) return@repeat }

        val after = view.read()
        val generalized = after.nodes.single { it.id.value.startsWith("g-") }
        assertEquals("m", generalized.metadata[PRODUCED_BY_WORKFLOW])
        val sources = after.edges.filter { it.relation == MemoryRelationKind.ConsolidatedFrom && it.from == generalized.id }.map { it.to }
        val sourceWorkflows = sources.mapNotNull { id -> after.nodes.single { it.id == id }.metadata[PRODUCED_BY_WORKFLOW] }.toSet()
        assertEquals(setOf("a", "b", "m"), sourceWorkflows)
        // The lineage is derived from the DAG, not stored on the memory.
        assertEquals(setOf("a", "b"), w.lineage.ancestorsOf("m").toSet())
        assertTrue(generalized.metadata.keys.none { "lineage" in it.lowercase() })
        // The ancestors' banks hold nothing new.
        assertEquals(listOf("a1"), w.banks.store("a").read().nodes.map { it.id.value })
    }

    private suspend fun contrastingPair(w: World): LexicalMemoryTool {
        w.memory.registerWorkflow("wf", "P")
        w.write("wf", "c1" to "I chose Postgres for the database.", "c2" to "I chose MySQL for the database.")
        val view = w.view("wf")
        view.commit(view.read().revision, view.nativeContrast(MemoryEpisodeId("e-c1"), 2L))
        return LexicalMemoryTool(NativeBackedMemoryTool(view, MemoryConsolidationQueue(view)))
    }

    // ---- no deliberation command for agents ---------------------------------------------------

    @Test
    fun aDivergentHitTeachesNoCommandAndALegacyDeliberateLineIsJustText() = runBlocking<Unit> {
        val w = World()
        contrastingPair(w)
        val hit = w.memory.recallFor("wf", "Postgres").single { it.node.id.value == "c1" }
        assertEquals(listOf("c2"), hit.conflicts.map { it.id.value })

        val handle = ManagedSessionHandle(TaskRunId("agent-d"), AgentProviderId("p"), ProviderRunId("r"))
        w.memory.observer.onSessionStarted(
            handle,
            AgentTaskRequest(
                TaskRunId("agent-d"), "Pick the database", "", emptyList(),
                orchestrationContext = AgentOrchestrationContext(workflowRunId = WorkflowRunId("wf"), projectId = ProjectId("P")),
            ),
        )
        val sent = mutableListOf<String>()
        w.memory.observer.onSessionEvent(
            handle,
            AgentEvent.Thinking(ProviderRunId("r"), "/deliberate memory-node:c1 memory-node:c2 chosen=memory-node:c1 | Postgres; MySQL was dropped."),
        ) { sent += it; ProviderActionResult.Accepted }
        assertTrue(sent.none { "deliberation" in it }, "$sent")
        assertTrue(w.view("wf").read().nodes.none { it.kind == MemoryNodeKind.Deliberation })
    }

    // ---- contrasts folded by a bridge ------------------------------------------------------------------

    @Test
    fun aContrastFoldedByABridgeIsOneCurrentMemoryOfTheConsolidatingWorkflowAndReopensOnNewContrast() = runBlocking<Unit> {
        val w = World()
        w.memory.registerWorkflow("wf", "P")
        val orders = "The billing service stores orders in Postgres. It runs in the staging cluster."
        w.write("wf", "c1" to orders, at = 1L)
        w.write("wf", "c2" to orders.replace("Postgres", "MySQL"), at = 2L)
        // Later an agent noticed the two disagree, went and looked, and said so; that session was banked.
        w.write("wf", "c3" to "Billing service stores orders, runs staging cluster: Postgres, not MySQL.", at = 5L)
        val view = w.view("wf")
        val banked = view.read()
        assertTrue(
            view.commit(
                banked.revision,
                MemoryStoreMutation(
                    queueUpserts = listOf("c1", "c2", "c3").mapIndexed { index, id ->
                        MemoryQueueEntry(MemoryQueueId("q-$id"), index + 1L, MemoryEpisodeId("e-$id"), stage = MemoryConsolidationStage.Consolidation, createdAtEpochMillis = 1L)
                    },
                ),
            ),
        )
        val noClerk = object : MemoryManagerAgent {
            override suspend fun process(packet: MemoryWorkPacket): MemoryMutationBatch = error("a bridge fold asks no clerk")
        }
        val consolidator = MemoryConsolidator(
            view, noClerk,
            MemoryConsolidationPolicy(maxSimilarPerKind = MemoryConsolidationPolicy().maxSimilarPerKind + (MemoryNodeKind.Context to 2)),
        )
        // The contrast step marks c1 and c2 as it reaches them; the bridge is c3's own entry.
        var passes = 0
        while (consolidator.processNext(10L) !is MemoryConsolidationResult.Idle) assertTrue(++passes < 80, "consolidation did not finish")

        val current = w.memory.recallFor("wf", "billing orders").single()
        assertTrue(current.node.id.value.startsWith("bridge:"))
        assertTrue(current.conflicts.isEmpty(), "a folded contrast is recalled as one memory")
        assertEquals("wf", current.node.metadata[PRODUCED_BY_WORKFLOW])
        // History: the two sides and the bridge, all kept.
        assertEquals(setOf("c1", "c2", "c3"), view.read().historyOf(current.node.id).filter { it.kind == MemoryNodeKind.Context }.map { it.id.value }.toSet())

        // New contrasting evidence reopens it as a live divergence.
        w.write("wf", "c4" to "The billing service stores orders in SQLite. It runs in the staging cluster.", at = 6L)
        view.commit(view.read().revision, view.nativeContrast(MemoryEpisodeId("e-c4"), 7L))
        val reopened = w.memory.recallFor("wf", "billing orders").single { it.node.id == current.node.id }
        assertEquals(listOf("c4"), reopened.conflicts.map { it.id.value })
    }

    // ---- the size curve -----------------------------------------------------------------------------

    @Test
    fun theBudgetFollowsAnSCurveToARelativeFloor() {
        val budgets = (0..MEMORY_LIFESPAN_PASSES + 4).map { memorySizeBudget(1000, it.toDouble()) }
        assertEquals(1000, budgets.first())
        assertTrue(budgets.zipWithNext().all { (a, b) -> b <= a }, "monotonic: $budgets")
        assertEquals(memoryFloor(1000), 200)
        assertTrue(budgets.all { it >= 200 })
        val deltas = budgets.zipWithNext().map { (a, b) -> a - b }
        val steepest = deltas.indexOf(deltas.max())
        val midpoint = (MEMORY_MIDPOINT_FRACTION * MEMORY_LIFESPAN_PASSES).toInt()
        assertTrue(steepest >= midpoint - 1 && steepest <= midpoint + 1, "steepest at $steepest: $deltas")
        assertTrue(deltas.first() < deltas.max() / 4 && deltas.last() < deltas.max() / 4, "$deltas")
    }

    @Test
    fun successiveRewritesStrictlyShrinkToTheFloor() {
        var state = MemorySizeState(1000, 1000, 0.0)
        val sizes = mutableListOf(state.size)
        repeat(40) {
            val limit = memoryRewriteLimit(listOf(state))
            state = MemorySizeState(limit, 1000, state.pass + 1)
            sizes += limit
        }
        assertTrue(sizes.zipWithNext().all { (a, b) -> b < a || a == memoryFloor(1000) }, "$sizes")
        assertEquals(200, sizes.last())
    }

    @Test
    fun combiningReBasesTheCurveByWeight() {
        val old = MemorySizeState(600, 600, 4.0, weight = 3.0)
        val new = MemorySizeState(200, 200, 0.0, weight = 1.0)
        val (original, pass) = memoryRewriteState(listOf(old, new))
        assertEquals(500, original)
        assertEquals(100, memoryFloor(original))
        assertEquals(4.0, pass) // weighted position 3, plus this pass
        assertEquals(minOf(memorySizeBudget(500, 4.0), 599), memoryRewriteLimit(listOf(old, new)))
        // A young memory joining pulls the life position back up the curve.
        val young = memoryRewriteState(listOf(old, MemorySizeState(200, 200, 0.0, weight = 3.0))).second
        assertTrue(young < pass)
    }

    @Test
    fun theStoreRejectsARewriteThatDoesNotShrink() = runBlocking<Unit> {
        val long = "x".repeat(900)
        val base = MemorySnapshot(episodes = listOf(episode("a", "w")), nodes = listOf(node("a", long)))
        val store = rustMemoryStore(base)
        val grown = node("v", long + " more").copy(sourceEpisodeIds = setOf(MemoryEpisodeId("e-a")))
        assertFailsWith<IllegalArgumentException> {
            store.commit(
                store.revision(),
                MemoryStoreMutation(
                    nodesToAdd = listOf(grown),
                    edgesToAdd = listOf(MemoryEdge(MemoryEdgeId("v-s-a"), grown.id, MemoryNodeId("a"), MemoryRelationKind.Supersedes, createdAtEpochMillis = 1L)),
                ),
            )
        }
    }

    @Test
    fun fittingKeepsHigherWeightSentencesAndSpillsTheRest() {
        val text = "Filler sentence about nothing much at all here. The timeout is 30 seconds. More filler about the weather today."
        val weight = { s: String -> if ("30" in s) 3.0 else 1.0 }
        val fitted = MemoryRewrite.compress(text, 40, weight)
        assertEquals("The timeout is 30 seconds.", fitted.text)
        assertEquals(2, fitted.dropped.size)
    }

    // ---- raw history is never removed -------------------------------------------------------------

    private suspend fun rawWorld(): World {
        val w = World()
        w.memory.registerWorkflow("wf", "P")
        val view = w.view("wf")
        val raw = { id: String, at: Long ->
            episode(id, "wf", at).copy(
                userPrompt = "prompt $id",
                chunks = listOf(MemorySourceChunk(MemoryChunkId("c-$id"), MemoryEpisodeId("e-$id"), 0, MemorySourceKind.Message, "m", "raw chat of $id")),
            )
        }
        val snapshot = view.read()
        view.commit(
            snapshot.revision,
            MemoryStoreMutation(
                episodesToAdd = listOf(raw("old", 0L), raw("new", 900L)),
                nodesToAdd = listOf(node("old", "Old memory.", 0L).copy(metadata = mapOf(MEMORY_TIME_FROM to "0", MEMORY_TIME_TO to "0", MEMORY_OCCURRENCES to "3"))),
            ),
        )
        return w
    }

    @Test
    fun oldRawHistoryIsNeverRemoved() = runBlocking<Unit> {
        val w = rawWorld()
        val before = w.banks.store("wf").read()
        w.memory.drain()
        val after = w.banks.store("wf").read()
        // Every episode, with its full raw text, is still held; nothing ages out and nothing is trimmed.
        assertTrue(after.episodes.containsAll(before.episodes))
        assertTrue(after.episodes.all { it.chunks.isNotEmpty() && it.userPrompt.isNotEmpty() })
        // Consolidated memory, its range and count are untouched.
        assertTrue(after.nodes.containsAll(before.nodes))
        assertEquals("~3 times, 1970-01-01", MemoryTimeRange.label(before.nodes.single()))
    }

    private fun condenser() = object : MemoryManagerAgent {
        override suspend fun process(packet: MemoryWorkPacket): MemoryMutationBatch {
            val generalized = MemoryNode(
                id = MemoryNodeId("g-${packet.packetKey}"),
                kind = MemoryNodeKind.Context,
                text = packet.items.first().text,
                sourceEpisodeIds = packet.items.flatMapTo(linkedSetOf()) { item ->
                    item.metadata["sourceEpisodeIds"].orEmpty().split(',').filter(String::isNotBlank).map(::MemoryEpisodeId)
                },
                createdAtEpochMillis = 10L,
            )
            return MemoryMutationBatch(
                nodesToAdd = listOf(generalized),
                edgesToAdd = packet.items.map { MemoryEdge(MemoryEdgeId("${generalized.id.value}-${it.id}"), generalized.id, MemoryNodeId(it.id), MemoryRelationKind.ConsolidatedFrom, createdAtEpochMillis = 10L) },
            )
        }
    }
}
