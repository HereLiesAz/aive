package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.domain.RepositorySource
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.orchestration.MemoryQueryPlan
import com.hereliesaz.geministrator.orchestration.MemoryQuerySpec
import com.hereliesaz.geministrator.orchestration.MemoryResolution as QueryResolution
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Workflow banks and lineage: continuation, merge, project access, provenance, migration,
 * consolidated contrasts, the size curve and time ranges.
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
    fun aRecallReturnsEveryMatchNotTheFirstSix() = runBlocking<Unit> {
        val w = World()
        w.memory.registerWorkflow("one", "P")
        val ids = (1..20).map { "k$it" }
        w.write("one", *ids.map { it to "The keystore note numbered $it is kept in drawer $it." }.toTypedArray())
        w.memory.registerWorkflow("two", "P")

        assertEquals(ids.toSet(), w.memory.recallFor("one", "keystore").map { it.node.id.value }.toSet())
        // From another bank too.
        assertEquals(ids.toSet(), w.memory.recallFor("two", "keystore").map { it.node.id.value }.toSet())
        // A caller that names a number still gets it.
        assertEquals(3, w.memory.recallFor("one", "keystore", maxResults = 3).size)
    }

    @Test
    fun aPromptIsGivenEveryMemoryThereIsRoomFor() = runBlocking<Unit> {
        val w = World()
        w.memory.registerWorkflow("one", "P")
        val ids = (1..20).map { "k$it" }
        w.write("one", *ids.map { it to "The keystore note numbered $it is kept in drawer $it." }.toTypedArray())
        val plan = MemoryQueryPlan(listOf(MemoryQuerySpec("keystore", QueryResolution.GranularEvidence, "TEST")), enoughEvidence = false)
        // A word that is in all twenty is a weak association, which the default dial keeps silent. This is about room, not the dial.
        w.memory.setDefaultAttentionLevel(1f)

        val recall = w.memory.promptContextProvider.recallFor(
            AgentTaskRequest(
                TaskRunId("t"), "Check the keystore", "", emptyList(),
                orchestrationContext = AgentOrchestrationContext(workflowRunId = WorkflowRunId("one")),
            ),
            plan,
        )

        assertEquals(ids.mapTo(HashSet()) { "memory-node:$it" }, recall.memoryAddresses)
        val block = recall.blocks.single { it.label == "Relevant memory" }.content
        assertTrue(ids.all { "numbered $it is kept in drawer $it." in block }, block)
        assertEquals(null, recall.maxContextTokens, "a total would push a block out when recall is full")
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

    /** What a finished run remembers is for its ancestors too, whether or not either has a project. */
    @Test
    fun aRunWithNoProjectRecallsFromTheRunsThatContinueIt() = runBlocking<Unit> {
        val w = World()
        w.memory.registerWorkflow("stranger", null)
        w.memory.registerWorkflow("parent", null)
        w.memory.registerWorkflow("child", null, parents = listOf("parent"))
        w.memory.registerWorkflow("grandchild", "P", parents = listOf("child"))
        w.write("grandchild", "g1" to "The keystore moved to the vault.")

        assertEquals(listOf("child", "grandchild"), w.lineage.heredityOf("parent"))
        assertEquals(listOf("child", "grandchild"), w.lineage.readOnlyNeighboursOf("parent"))
        assertEquals(emptyList(), w.lineage.heredityOf("stranger"))
        assertEquals(emptyList(), w.lineage.heredityOf("grandchild"), "an ancestor is read through the lineage bank, not beside it")
        val hit = w.memory.recallFor("parent", "keystore").single()
        assertEquals("g1" to "grandchild", hit.node.id.value to hit.provenance?.readOnlyFromWorkflow)
        assertEquals(emptyList(), w.banks.store("parent").read().nodes, "nothing is written into an ancestor's bank")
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
    fun aConsolidationAfterAMergeIsOfTheMergesOwnBankAndLeavesItsAncestorsAlone() = runBlocking<Unit> {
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
                    nodesToAdd = listOf(
                        node("m1", "The connection pool is shared."),
                        node("m2", "The connection pool is shared by the gateway.", 1L, "m1"),
                    ),
                    edgesToAdd = listOf(MemoryEdge(MemoryEdgeId("sim-m1-m2"), MemoryNodeId("m1"), MemoryNodeId("m2"), MemoryRelationKind.SimilarTo, 1f, 5L)),
                    queueUpserts = listOf(MemoryQueueEntry(MemoryQueueId("q"), 1L, em.id, stage = MemoryConsolidationStage.Consolidation, createdAtEpochMillis = 1L)),
                ),
            ),
        )
        val consolidator = MemoryConsolidator(view, noClerk)
        repeat(20) { if (consolidator.processNext(10L) is MemoryConsolidationResult.Idle) return@repeat }

        val after = view.read()
        val consolidated = after.nodes.single { it.id.value.startsWith("consolidated:") }
        assertEquals("m", consolidated.metadata[PRODUCED_BY_WORKFLOW])
        val sources = after.edges.filter { it.relation == MemoryRelationKind.ConsolidatedFrom && it.from == consolidated.id }.map { it.to }
        assertEquals(setOf("m1", "m2"), sources.map { it.value }.toSet(), "ancestors' memories say the same but are not consolidated awake")
        // The lineage is derived from the DAG, not stored on the memory.
        assertEquals(setOf("a", "b"), w.lineage.ancestorsOf("m").toSet())
        assertTrue(consolidated.metadata.keys.none { "lineage" in it.lowercase() })
        // The ancestors' banks hold nothing new.
        assertEquals(listOf("a1"), w.banks.store("a").read().nodes.map { it.id.value })
        assertEquals(listOf("b1"), w.banks.store("b").read().nodes.map { it.id.value })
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
        assertEquals("\n  I chose MySQL for the database.", hit.gistNotes(), "the other memory's own words and nothing about them")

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

    // ---- contrasts consolidated ------------------------------------------------------------------------

    @Test
    fun aConsolidatedContrastKeepsBothSides() = runBlocking<Unit> {
        val w = World()
        w.memory.registerWorkflow("wf", "P")
        w.write("wf", "c1" to "The billing port is 8080.", at = 1L)
        w.write("wf", "c2" to "The billing port is 9090.", at = 2L)
        val view = w.view("wf")
        assertTrue(
            view.commit(
                view.read().revision,
                MemoryStoreMutation(
                    edgesToAdd = listOf(MemoryEdge(MemoryEdgeId("sim"), MemoryNodeId("c1"), MemoryNodeId("c2"), MemoryRelationKind.SimilarTo, 0.95f, 5L)),
                    queueUpserts = listOf("c1", "c2").mapIndexed { index, id ->
                        MemoryQueueEntry(MemoryQueueId("q-$id"), index + 1L, MemoryEpisodeId("e-$id"), stage = MemoryConsolidationStage.Consolidation, createdAtEpochMillis = 1L)
                    },
                ),
            ),
        )
        val consolidator = MemoryConsolidator(view, noClerk)
        var passes = 0
        while (consolidator.processNext(10L) !is MemoryConsolidationResult.Idle) assertTrue(++passes < 80, "consolidation did not finish")

        val one = view.read().nodes.single { it.id.value.startsWith("consolidated:") }
        assertTrue("8080" in one.text && "9090" in one.text, one.text)
        assertEquals("wf", one.metadata[PRODUCED_BY_WORKFLOW])
        // What it was made from is kept, and still recalled.
        assertEquals(setOf("c1", "c2"), view.read().historyOf(one.id).map { it.id.value }.toSet())
        assertTrue(w.memory.recallFor("wf", "billing port").map { it.node.id.value }.containsAll(listOf("c1", "c2", one.id.value)))
    }

    @Test
    fun deepRemMergesWhatOverlapsAcrossALineageIntoTheRunsOwnBankOnly() = runBlocking<Unit> {
        val w = World()
        w.memory.registerWorkflow("root", "P")
        w.write("root", "c1" to "The billing port is 8080.", at = 1L)
        // Another project's run: heredity decides what is read together, not the project.
        w.memory.registerWorkflow("next", "Q", parents = listOf("root"))
        w.write("next", "c2" to "The billing port is 9090.", at = 2L)
        val view = w.view("next")
        assertTrue(
            view.commit(
                view.revision(),
                MemoryStoreMutation(
                    edgesToAdd = listOf(MemoryEdge(MemoryEdgeId("sim"), MemoryNodeId("c1"), MemoryNodeId("c2"), MemoryRelationKind.SimilarTo, 0.95f, 5L)),
                ),
            ),
        )
        val root = w.banks.store("root").read()
        assertEquals(1, w.memory.pendingSleepWork().lineagesToConsolidate, "only a run that reads other banks has any to look at")

        w.memory.drain()
        assertTrue(w.banks.store("next").read().nodes.none { it.id.value.startsWith("consolidated:") }, "not while the app is open")

        w.memory.setAppRunning(false)
        w.memory.drain()
        val own = w.banks.store("next").read()
        val one = own.nodes.single { it.id.value.startsWith("consolidated:") }
        assertTrue("8080" in one.text && "9090" in one.text, one.text)
        assertEquals("next", one.metadata[PRODUCED_BY_WORKFLOW])
        assertEquals(setOf("c1", "c2"), own.edges.filter { it.relation == MemoryRelationKind.ConsolidatedFrom }.map { it.to.value }.toSet())
        assertTrue(own.nodes.none { it.id.value == "c1" } && own.nodes.any { it.id.value == "c2" }, "nothing is copied and nothing is removed")
        val after = w.banks.store("root").read()
        assertEquals(root.nodes to root.edges, after.nodes to after.edges, "an ancestor's bank is not written")

        // With nothing new there is nothing left to do, and the same two are not merged again.
        w.memory.drain()
        assertEquals(0, w.memory.pendingSleepWork().lineagesToConsolidate)
        assertEquals(1, w.banks.store("next").read().nodes.count { it.id.value.startsWith("consolidated:") })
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

    @Test
    fun theSessionsAroundAMemoryAreThoseOfItsOwnBankAtItsTime() = runBlocking<Unit> {
        val w = World()
        w.memory.registerWorkflow("root", "P")
        w.write("root", "r1" to "The keystore lives in the vault.", "r2" to "The vault has two doors.", at = 1L)
        w.write("root", "late" to "The vault was painted.", at = 400L * 86_400_000L)
        w.memory.registerWorkflow("next", "P", parents = listOf("root"))
        w.write("next", "n1" to "The keystore password rotates monthly.", at = 1L)

        val inherited = w.memory.memories("next", 10).single { it.id.value == "r1" }
        assertEquals(listOf("e-r2"), w.memory.sessionsAround("next", inherited).map { it.id.value })
    }

    @Test
    fun theKeeperTurnsAWorkingAgentsOwnDialAndHoldsItBack() = runBlocking<Unit> {
        val w = World()
        val handle = ManagedSessionHandle(TaskRunId("agent-a"), AgentProviderId("p"), ProviderRunId("r"))
        assertTrue(w.memory.runningAttention().isEmpty())
        w.memory.observer.onSessionStarted(
            handle,
            AgentTaskRequest(
                TaskRunId("agent-a"), "Pick the database", "", emptyList(),
                orchestrationContext = AgentOrchestrationContext(workflowRunId = WorkflowRunId("wf"), projectId = ProjectId("P")),
            ),
        )
        assertEquals(listOf("Pick the database" to 0.5f), w.memory.runningAttention().map { it.objective to it.level })

        w.memory.setAttentionLevel("agent-a", 0.75f)
        assertEquals(0.75f, w.memory.runningAttention().single().level)
        w.memory.suppressAttention("agent-a", 0f)
        val held = w.memory.runningAttention().single()
        assertTrue(held.heldBack)
        assertEquals(0f to 0.75f, held.level to held.baseline)

        w.memory.observer.onSessionFinished(handle, com.hereliesaz.geministrator.workflow.ManagedSessionStatus.Completed)
        assertTrue(w.memory.runningAttention().isEmpty(), "an ended session has no dial")
    }

    private val noClerk = object : MemoryManagerAgent {
        override suspend fun process(packet: MemoryWorkPacket): MemoryMutationBatch = error("consolidation asks no clerk")
    }
}
