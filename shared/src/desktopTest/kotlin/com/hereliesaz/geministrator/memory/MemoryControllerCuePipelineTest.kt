package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.orchestration.OrchestrationAgentRuntime
import com.hereliesaz.geministrator.orchestration.OrchestrationPacket
import com.hereliesaz.geministrator.orchestration.OrchestrationPlan
import com.hereliesaz.geministrator.orchestration.PlanReviewRequest
import com.hereliesaz.geministrator.orchestration.PlanReviewer
import com.hereliesaz.geministrator.orchestration.PlanVerdict
import com.hereliesaz.geministrator.orchestration.planReviewPrompt
import com.hereliesaz.geministrator.queen.QueenModel
import com.hereliesaz.geministrator.orchestration.MemoryQueryPlan
import com.hereliesaz.geministrator.orchestration.MemoryQuerySpec
import com.hereliesaz.geministrator.providers.AgentEvent
import com.hereliesaz.geministrator.providers.AgentOrchestrationContext
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.providers.ProviderActionResult
import com.hereliesaz.geministrator.workflow.ManagedSessionHandle
import com.hereliesaz.geministrator.workflow.ManagedSessionStatus
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import com.hereliesaz.geministrator.orchestration.MemoryResolution as QueryResolution

/**
 * The cue pipeline driven through [MemoryLayerController.observer] and
 * [MemoryLayerController.promptContextProvider], the way a session drives it. The fixtures are the
 * ones [MemoryCueWatcherTest] already uses.
 */
class MemoryControllerCuePipelineTest {
    private suspend fun controllerOver(workflow: String, note: String, userPrompt: String): Pair<MemoryLayerController, MemoryStore> {
        val store = rustMemoryStore()
        MemoryConsolidationQueue(store).enqueueSession(
            MemorySessionEnvelope(
                "s1",
                workflowRunId = workflow,
                userPrompt = userPrompt,
                parts = listOf(MemorySessionPart(MemorySourceKind.AgentNote, "Agent", note)),
                closedAtEpochMillis = 1L,
            ),
        )
        val controller = MemoryLayerController(
            banks = rustMemoryBanks(mapOf(workflow to store)),
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 1_000L },
        )
        controller.drain()
        controller.setDefaultAttentionLevel(1f)
        return controller to store
    }

    private suspend fun keystoreController() = controllerOver(
        "wf-keys",
        "The keystore password moved to the CI secrets; signing reads KEYSTORE_PASSWORD.",
        "Fix the keystore signing for the release build.",
    )

    private fun handle(agent: String) = ManagedSessionHandle(TaskRunId(agent), AgentProviderId("p"), ProviderRunId("run-$agent"))

    private fun request(agent: String, workflow: String, objective: String = "Release") = AgentTaskRequest(
        TaskRunId(agent), objective, "", emptyList(),
        orchestrationContext = AgentOrchestrationContext(workflowRunId = WorkflowRunId(workflow)),
    )

    private val accept: suspend (String) -> ProviderActionResult = { ProviderActionResult.Accepted }
 
    @Test
    fun directExchangeBanksActualRepliesOnlyAfterReleaseAndRecoversInterruptedCapture() = runBlocking {
        val run = "direct-run"
        val store = rustMemoryStore()
        val settings = MapSettings()
        val banks = rustMemoryBanks(mapOf(run to store))
        fun controller() = MemoryLayerController(
            banks = banks,
            settingsStore = MemoryLayerSettingsStore(settings),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 1000L },
        )
        val first = controller()
        first.drainHeld = true
        first.registerWorkflow(run, "project")
        val capture = DirectChatMemory(listOf(run), first.promptContextProvider, captureWorkflowId = run)
        val prompt = "Host-generated prompt; do not bank as Keeper speech"
        assertEquals("Oppose route A", capture.voice(QueenModel { "Oppose route A" }, "antagonist").answer(prompt))
        assertEquals("Investigate route B", capture.voice(QueenModel { "Investigate route B" }, "queen").answer(prompt))
        assertTrue(store.read().episodes.isEmpty())
        assertEquals(0, first.recoverCapturedSessions(), "Active exchange must not release its own journal")
        val pending = SettingsMemoryCaptureJournal(settings).pending()
        assertEquals(2, pending.size)
        capture.flushReplies()
        capture.flushReplies()
        val episodes = store.read().episodes
        assertEquals(setOf("antagonist", "queen"), episodes.map { it.roleId }.toSet())
        assertEquals(setOf("Oppose route A", "Investigate route B"), episodes.map { it.chunks.single().text }.toSet())
        assertTrue(episodes.all { it.projectId == "project" && it.workflowRunId == run &&
            it.chunks.single().kind == MemorySourceKind.AgentNote && prompt !in it.userPrompt })
        val journal = SettingsMemoryCaptureJournal(settings)
        assertTrue(journal.pending().isEmpty())
        // A crash after committing but before journal removal must not duplicate the replies.
        pending.forEach { (key, envelope) -> journal.record(key, envelope) }
        assertEquals(2, controller().recoverCapturedSessions())
        assertEquals(episodes, store.read().episodes)
    }

    @Test
    fun aVeryLongDirectReplyIsBankedWhole() = runBlocking {
        val run = "long-direct-run"
        val store = rustMemoryStore()
        val controller = MemoryLayerController(
            banks = rustMemoryBanks(mapOf(run to store)),
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 1000L },
        )
        controller.drainHeld = true
        controller.registerWorkflow(run, "project")
        val capture = DirectChatMemory(listOf(run), controller.promptContextProvider, captureWorkflowId = run)
        val long = "BEGIN " + "reply ".repeat(20_000) + "FINISH" // 120,000+ characters
        assertEquals(long, capture.voice(QueenModel { long }, "queen").answer("prompt"))
        capture.flushReplies()
        assertEquals(long.filterNot(Char::isWhitespace), store.read().episodes.sortedBy { it.createdAtEpochMillis }.flatMap { it.chunks }.joinToString("") { it.text }.filterNot(Char::isWhitespace), "stored whole (long text is only split into chunks)")
    }

    @Test
    fun plannersAndReviewersAreBankedInTheirOwnWordsAndTheirPromptsAreNot() = runBlocking {
        val run = "structured-run"
        val store = rustMemoryStore()
        val settings = MapSettings()
        val controller = MemoryLayerController(
            banks = rustMemoryBanks(mapOf(run to store)),
            settingsStore = MemoryLayerSettingsStore(settings),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 1000L },
        )
        controller.drainHeld = true
        controller.registerWorkflow(run, "project")
        val memory = DirectChatMemory(listOf(run), controller.promptContextProvider, captureWorkflowId = run)
        val packet = OrchestrationPacket("Host-only objective", availableAgents = emptyList(),
            artifacts = listOf("Host-only artifact"), instruction = "Host-only instruction")
        val result = OrchestrationPlan(
            listOf(com.hereliesaz.geministrator.orchestration.OrchestrationPlanStep(
                "check", "Check result", "Compare two outputs", "reviewer",
                templateId = "example", templateInputs = mapOf("payload" to "The two outputs"),
            )), hiveSigns = listOf("artifact:check"), blockers = listOf("Missing sample"),
        )
        val planner = memory.planner(object : OrchestrationAgentRuntime {
            override val lastSourceId = "source-a"
            override suspend fun plan(packet: OrchestrationPacket) = result.also { com.hereliesaz.geministrator.orchestration.reportModelReply("Here is my plan: compare them.") }
            // This one does not say what it answered with, so what it returned is banked whole.
            override suspend fun repair(packet: OrchestrationPacket) = result
        }, "planner")
        assertEquals(result, planner.plan(packet))
        assertEquals(result, planner.repair(packet))
        val opinion = PlanVerdict.Reject("No independent sample", answeredBy = "source-b")
        val reviewer = memory.reviewer(PlanReviewer {
            com.hereliesaz.geministrator.orchestration.reportModelReply("VERDICT: REJECT\nNo independent sample. I looked twice.")
            opinion
        }, "reviewer")
        assertEquals(opinion, reviewer.review(PlanReviewRequest(packet, result, "Reviewer", "Review.", null)))
        assertTrue(store.read().episodes.isEmpty())
        assertEquals(3, SettingsMemoryCaptureJournal(settings).pending().size)
        memory.flushReplies()
        val notes = store.read().episodes
        assertEquals(3, notes.size)
        assertTrue(notes.all { it.chunks.single().kind == MemorySourceKind.AgentNote && it.workflowRunId == run })
        val plans = notes.filter { it.roleId == "planner" }.map { it.chunks.single() }
        assertEquals(2, plans.size)
        assertTrue(plans.any { it.text == "Here is my plan: compare them." && "source-a" in it.label })
        assertTrue(plans.any { "Compare two outputs" in it.text && "The two outputs" in it.text && "artifact:check" in it.text && "Missing sample" in it.text })
        val review = notes.single { it.roleId == "reviewer" }.chunks.single()
        assertEquals("VERDICT: REJECT\nNo independent sample. I looked twice.", review.text)
        assertTrue(notes.all { "Host-only" !in it.chunks.single().text })
    }

    @Test
    fun standalonePlanningRepliesJoinCollectiveMemoryWithoutAWorkflow() = runBlocking {
        val settings = MapSettings()
        val banks = rustMemoryBanks()
        val controller = MemoryLayerController(
            banks = banks, settingsStore = MemoryLayerSettingsStore(settings),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined), nowEpochMillis = { 1000L },
        )
        controller.drainHeld = true
        val memory = DirectChatMemory(emptyList(), controller.promptContextProvider, captureStandalone = true)
        val packet = OrchestrationPacket("Host-only objective", availableAgents = emptyList(), instruction = "Plan")
        val plan = OrchestrationPlan(emptyList(), blockers = listOf("Missing capacitor"))
        memory.planner(object : OrchestrationAgentRuntime {
            override suspend fun plan(packet: OrchestrationPacket) = plan
            override suspend fun repair(packet: OrchestrationPacket) = plan
        }, "planner").plan(packet)
        memory.reviewer(PlanReviewer { PlanVerdict.Reject("No independent sample") }, "reviewer")
            .review(PlanReviewRequest(packet, plan, "Reviewer", "Review.", null))
        val id = banks.known().single()
        assertTrue(id.startsWith("session:direct:"))
        assertTrue(banks.store(id).read().episodes.isEmpty())
        memory.flushReplies()
        val notes = banks.store(id).read().episodes
        assertEquals(setOf("planner", "reviewer"), notes.mapNotNull { it.roleId }.toSet())
        assertTrue(notes.any { "Missing capacitor" in it.chunks.single().text })
        assertTrue(notes.any { "No independent sample" in it.chunks.single().text })
        assertTrue(notes.none { "Host-only objective" in it.chunks.single().text })
    }

    @Test
    fun whatAFailedOrCutOffCallSaidIsBankedAndSaidToBeCutOff() = runBlocking {
        val run = "cut-off-run"
        val store = rustMemoryStore()
        val controller = MemoryLayerController(
            banks = rustMemoryBanks(mapOf(run to store)),
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 1000L },
        )
        controller.drainHeld = true
        controller.registerWorkflow(run, "project")
        val memory = DirectChatMemory(listOf(run), controller.promptContextProvider, captureWorkflowId = run)
        class Stopped(override val partialText: String?) : IllegalStateException("truncated"),
            com.hereliesaz.geministrator.orchestration.CutOffReply
        val packet = OrchestrationPacket("Host-only objective", availableAgents = emptyList(), instruction = "Plan")
        val plan = OrchestrationPlan(emptyList(), blockers = listOf("Missing capacitor"))
        val planner = memory.planner(object : OrchestrationAgentRuntime {
            override val lastSourceId = "source-b"
            override suspend fun plan(packet: OrchestrationPacket): OrchestrationPlan {
                com.hereliesaz.geministrator.orchestration.reportCutOffReply(Stopped("First half of a long plan"))
                com.hereliesaz.geministrator.orchestration.reportModelReply("The short plan")
                return plan
            }
            override suspend fun repair(packet: OrchestrationPacket): OrchestrationPlan {
                com.hereliesaz.geministrator.orchestration.reportModelReply("Prose instead of a plan")
                error("The plan could not be read")
            }
        }, "planner")
        assertEquals(plan, planner.plan(packet))
        assertTrue(runCatching { planner.repair(packet) }.exceptionOrNull()?.message == "The plan could not be read")
        val voice = memory.voice(QueenModel {
            // The failure is wrapped on its way up, and one that carries no words adds nothing.
            com.hereliesaz.geministrator.orchestration.reportCutOffReply(IllegalStateException("outer", Stopped("Half a ruling")))
            com.hereliesaz.geministrator.orchestration.reportCutOffReply(IllegalStateException("HTTP 503"))
            throw Stopped("Half a ruling")
        }, "queen")
        assertTrue(runCatching { voice.answer("Host-only question") }.isFailure)
        memory.flushReplies()

        val notes = store.read().episodes.map { it.chunks.single() }
        assertEquals(
            setOf("First half of a long plan", "The short plan", "Prose instead of a plan", "Half a ruling"),
            notes.map { it.text }.toSet(),
        )
        assertEquals(4, notes.size)
        assertEquals(setOf("First half of a long plan", "Half a ruling"), notes.filter { "cut off" in it.label }.map { it.text }.toSet())
        assertTrue("source-b" in notes.single { it.text == "The short plan" }.label)
        assertTrue("source-b" !in notes.single { it.text == "First half of a long plan" }.label, "another model may have said it")
    }

    @Test
    fun aRunReachesThePlanningChatOfItsProjectOnlyOnceTheRunIsStarted() = runBlocking {
        val controller = MemoryLayerController(
            banks = rustMemoryBanks(), settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined), nowEpochMillis = { 1000L },
        )
        controller.drainHeld = true
        val provider = controller.promptContextProvider
        val memory = DirectChatMemory(emptyList(), provider, captureStandalone = true)
        val bank = requireNotNull(memory.chatBank)
        // Nothing was said yet, so there is nothing to place.
        provider.placeDirectChat(bank, "project")
        controller.registerWorkflow("run", "project")
        controller.registerWorkflow("elsewhere", "other-project")
        assertTrue(bank !in controller.lineage.heredityOf("run"))

        memory.voice(QueenModel { "Use the spare capacitor" }, "planner").answer("Plan it")
        memory.flushReplies()
        assertTrue(bank !in controller.lineage.heredityOf("run"), "a plan nobody started belongs to no project")

        provider.placeDirectChat(bank, "project")
        assertTrue(bank in controller.lineage.heredityOf("run"))
        assertTrue(bank !in controller.lineage.heredityOf("elsewhere"))
        // Only a standalone exchange's bank can be placed.
        provider.placeDirectChat("elsewhere", "project")
        assertTrue("elsewhere" !in controller.lineage.heredityOf("run"))
    }

    @Test
    fun collectiveRepliesAreIndependentlyBankedAndScopedToTheirConversation() = runBlocking {
        val conversation = "collective:one"
        val bank = rustMemoryStore()
        val other = rustMemoryStore()
        val banks = rustMemoryBanks(mapOf(conversation to bank, "collective:other" to other))
        val controller = MemoryLayerController(
            banks = banks,
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 1000L },
        )
        controller.drainHeld = true
        val capture = com.hereliesaz.geministrator.queen.CollectiveMemoryCapture(
            conversation, "Which route?", { 1000L }, controller.promptContextProvider)
        val first = com.hereliesaz.geministrator.queen.CollectiveVoice("reviewer",
            QueenModel { "Support route X. " + "a".repeat(1300) }, "reviewer-instance")
        val second = com.hereliesaz.geministrator.queen.CollectiveVoice("skeptic",
            QueenModel { "Reject route X: missing measurements." }, "skeptic-instance")
        val queen = com.hereliesaz.geministrator.queen.CollectiveVoice("queen",
            QueenModel { "Choose route X." }, "queen-instance")
        val result = com.hereliesaz.geministrator.queen.answerCollectively(
            "Which route?", "", listOf(first, second), queen, recordContribution = { voice, reply -> capture.record(voice, reply) },
        ) { _, _ -> true }
        assertEquals(1200, result.assessments.first().text.length)
        assertTrue(bank.read().episodes.isEmpty(), "No current-turn memory before independent assessments finish")
        capture.flush()
        capture.flush()
        val episodes = bank.read().episodes
        assertEquals(6, episodes.size)
        assertEquals(setOf(null, "reviewer", "skeptic", "queen"), episodes.map { it.roleId }.toSet())
        assertEquals("Which route?", episodes.single { it.roleId == null }.chunks.single().text)
        val reviewer = episodes.filter { it.roleId == "reviewer" }.map { it.chunks.single() }
        assertEquals(2, reviewer.size)
        assertTrue(reviewer.all { it.text.endsWith("a".repeat(1300)) && "reviewer-instance" in it.label })
        assertEquals(listOf("Reject route X: missing measurements.", "Reject route X: missing measurements."),
            episodes.filter { it.roleId == "skeptic" }.map { it.chunks.single().text })
        assertTrue(episodes.filter { it.roleId != null }.all { it.chunks.single().kind == MemorySourceKind.AgentNote })
        assertEquals("Choose route X.", episodes.single { it.roleId == "queen" }.chunks.single().text)
        assertTrue(other.read().episodes.isEmpty())
        assertEquals(setOf(conversation, "collective:other"), banks.known().toSet())

        assertEquals(6, bank.read().episodes.size)
    }

    @Test
    fun aJoinedProgramsQuestionIsKeptAsItsOwnAndNeverAsTheKeepers(): Unit = runBlocking {
        val conversation = "collective:program"
        val bank = rustMemoryStore()
        val controller = MemoryLayerController(
            banks = rustMemoryBanks(mapOf(conversation to bank)),
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined), nowEpochMillis = { 1000L },
        )
        controller.drainHeld = true
        val capture = com.hereliesaz.geministrator.queen.CollectiveMemoryCapture(
            conversation, "Which route?", { 1000L }, controller.promptContextProvider, askedByProgram = true)
        capture.record(com.hereliesaz.geministrator.queen.CollectiveVoice("reviewer", QueenModel { "X" }, "reviewer-instance"), "Route X.")
        capture.flush()
        val question = bank.read().episodes.single { it.roleId == null }.chunks.single()
        assertEquals("Which route?", question.text)
        assertEquals(MemorySourceKind.Message, question.kind)
        assertEquals(com.hereliesaz.geministrator.queen.PROGRAM_QUESTION_LABEL, question.label)
    }

    @Test
    fun reciprocalAdvisoryRepliesReleaseTogetherWithKeeperQuestion() = runBlocking {
        val conversation = "collective:revision"
        val bank = rustMemoryStore()
        val controller = MemoryLayerController(
            banks = rustMemoryBanks(mapOf(conversation to bank)),
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined), nowEpochMillis = { 1000L },
        )
        controller.drainHeld = true
        val capture = com.hereliesaz.geministrator.queen.CollectiveMemoryCapture(
            conversation, "Question", { 1000L }, controller.promptContextProvider)
        var firstCalls = 0
        val first = com.hereliesaz.geministrator.queen.CollectiveVoice("reviewer", QueenModel {
            if (++firstCalls == 1) "REVIEW: needed\nMissing sample." else "REVIEW: none\nStill missing sample."
        })
        var calls = 0
        val second = com.hereliesaz.geministrator.queen.CollectiveVoice("skeptic", QueenModel {
            if (++calls == 1) "Initial estimate." else "Estimate remains unverified."
        })
        val queen = com.hereliesaz.geministrator.queen.CollectiveVoice("queen", QueenModel { "Unresolved." })
        com.hereliesaz.geministrator.queen.answerCollectively(
            "Question", "", listOf(first, second), queen, recordContribution = { voice, reply -> capture.record(voice, reply) },
        ) { _, _ -> true }
        assertTrue(bank.read().episodes.isEmpty())
        capture.flush()
        assertEquals(setOf("Question", "REVIEW: needed\nMissing sample.", "Initial estimate.",
            "REVIEW: none\nStill missing sample.", "Estimate remains unverified.", "Unresolved."),
            bank.read().episodes.map { it.chunks.single().text }.toSet())
        assertEquals(6, bank.read().episodes.size)
    }

    @Test
    fun unattendedReconsiderationBanksOnlyActualRepliesNotAnInventedKeeperQuestion() = runBlocking {
        val conversation = "collective:wake"
        val bank = rustMemoryStore()
        val settings = MapSettings()
        val controller = MemoryLayerController(
            banks = rustMemoryBanks(mapOf(conversation to bank)),
            settingsStore = MemoryLayerSettingsStore(settings),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined), nowEpochMillis = { 1000L },
        )
        controller.drainHeld = true
        val capture = com.hereliesaz.geministrator.queen.CollectiveMemoryCapture(
            conversation, "Earlier question", { 1000L }, controller.promptContextProvider,
            keeperAuthoredQuestion = false)
        val voice = com.hereliesaz.geministrator.queen.CollectiveVoice("reviewer", QueenModel { error("No inference needed") })
        capture.record(voice, "Still unconvinced.")
        assertEquals(1, SettingsMemoryCaptureJournal(settings).pending().size)
        capture.flush()
        val episodes = bank.read().episodes
        assertEquals(1, episodes.size)
        assertEquals("Still unconvinced.", episodes.single().chunks.single().text)
        assertEquals(MemorySourceKind.AgentNote, episodes.single().chunks.single().kind)
        assertEquals("reviewer", episodes.single().roleId)
    }

    @Test
    fun collectiveCaptureSurvivesRestartWithoutEarlyRecallOrDuplicateEpisodes() = runBlocking {
        val settings = MapSettings()
        val conversation = "collective:crash"
        val bank = rustMemoryStore()
        val banks = rustMemoryBanks(mapOf(conversation to bank))
        fun controller() = MemoryLayerController(
            banks = banks,
            settingsStore = MemoryLayerSettingsStore(settings),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 1000L },
        )
        val first = controller()
        first.drainHeld = true
        val capture = com.hereliesaz.geministrator.queen.CollectiveMemoryCapture(
            conversation, "Which route?", { 1000L }, first.promptContextProvider)
        val reviewer = com.hereliesaz.geministrator.queen.CollectiveVoice("reviewer",
            QueenModel { error("No model call during recovery") }, "reviewer-instance")
        capture.record(reviewer, "Reject route X: unsafe assumptions.")
        assertTrue(bank.read().episodes.isEmpty())
        assertEquals(0, first.recoverCapturedSessions(), "A live turn cannot release its own journal")
        val journal = SettingsMemoryCaptureJournal(settings)
        val staged = journal.pending()
        assertEquals(2, staged.size)
        val restarted = controller()
        assertEquals(2, restarted.recoverCapturedSessions())
        assertTrue(journal.pending().isEmpty())
        val episodes = bank.read().episodes
        assertEquals(2, episodes.size)
        assertEquals("Which route?", episodes.single { it.roleId == null }.chunks.single().text)
        val note = episodes.single { it.roleId == "reviewer" }.chunks.single()
        assertEquals(MemorySourceKind.AgentNote, note.kind)
        assertEquals("Reject route X: unsafe assumptions.", note.text)
        assertTrue("reviewer-instance" in note.label)
        // Simulate process death after committing the queue but before removing the journal.
        staged.forEach { (key, envelope) -> journal.record(key, envelope) }
        assertEquals(2, controller().recoverCapturedSessions())
        assertEquals(episodes, bank.read().episodes)
        assertEquals(2, bank.read().queue.size)
        assertTrue(journal.pending().isEmpty())
    }

    @Test
    fun historicalImportIsExplicitAttributedAndNeverRepeats() = runBlocking {
        val settings = MapSettings()
        val banks = rustMemoryBanks()
        val controller = MemoryLayerController(
            banks = banks,
            settingsStore = MemoryLayerSettingsStore(settings),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 1000L },
        )
        controller.drainHeld = true
        val history = com.hereliesaz.geministrator.queen.CollectiveConversationStore(settings) { 100L }
        val id = history.create().id
        history.append(id, "Which route?", com.hereliesaz.geministrator.queen.CollectiveAnswer(
            "Choose X", listOf(
                com.hereliesaz.geministrator.queen.CollectiveAssessment("reviewer", "Support X", "source-a", "model-a"),
                com.hereliesaz.geministrator.queen.CollectiveAssessment("skeptic", "Reject X: missing evidence."),
            ), emptyList()))
        history.append(id, "Another question", com.hereliesaz.geministrator.queen.CollectiveAnswer(
            null, emptyList(), listOf("Queen")))
        val requests = requireNotNull(history.get(id)).historicalMemoryRequests(1000L)
        val provider = controller.promptContextProvider
        assertTrue(banks.known().isEmpty(), "Reading the transcript must not bank it")
        assertEquals(5, provider.importCollectiveHistory(id, requests))
        val episodes = banks.store(id).read().episodes
        assertEquals(5, episodes.size)
        assertTrue(episodes.all { it.occurredAtEpochMillis == null && it.createdAtEpochMillis == 1000L })
        assertEquals(setOf("Which route?", "Another question"), episodes.filter { it.roleId == null }.map { it.chunks.single().text }.toSet())
        val reviewer = episodes.single { it.roleId == "reviewer" }.chunks.single()
        assertEquals("Support X", reviewer.text)
        assertTrue("source-a" in reviewer.label && "model-a" in reviewer.label)
        assertEquals("Reject X: missing evidence.", episodes.single { it.roleId == "skeptic" }.chunks.single().text)
        assertTrue(episodes.single { it.chunks.single().text == "Choose X" }.chunks.single().label.contains("model unknown"))
        assertEquals(null, provider.importCollectiveHistory(id, requests))
        assertEquals(episodes, banks.store(id).read().episodes)
    }

    @Test
    fun aTagInAThoughtDrawsItsSummariesAndNoAmbientCloud() = runBlocking {
        val (controller, store) = controllerOver(
            "session:agent-1",
            "We decided to replace SettingsMemoryStore with an append-only log in MemoryLog.kt because every commit re-encoded the snapshot.",
            "Move the memory store off JSON settings.",
        )
        val session = handle("agent-1")
        controller.observer.onSessionStarted(session, request("agent-1", "session:agent-1"))
        val before = store.read()
        val sent = mutableListOf<String>()
        controller.observer.onSessionEvent(
            session,
            AgentEvent.Message(ProviderRunId("run-agent-1"), "Check #SettingsMemoryStore and how MemoryLog encodes the snapshot."),
        ) { sent += it; ProviderActionResult.Accepted }

        // The tag the agent wrote is followed (a header naming it, then "- gist" lines) and that is all: no cloud beside it.
        assertEquals(1, sent.size, "$sent")
        assertTrue(sent.single().startsWith("$MEMORY_MESSAGE_MARKER #settingsmemorystore\n- "), sent.single())
        // A gist is at most half of what it covers, with something of every sentence of it.
        assertTrue("memory store off JSON settings" in sent.single() && "replace SettingsMemoryStore" in sent.single(), "$sent")
        assertTrue(sent.none { "memory-node:" in it || "memory-history:" in it }, "gist rendering shows no ids: $sent")
        assertEquals(before, store.read(), "surfacing writes nothing to a stored memory")
    }

    @Test
    fun aThoughtWithNoTriggerDrawsACueCloudThroughTheController() = runBlocking {
        val (controller, _) = keystoreController()
        controller.observer.onSessionStarted(handle("agent-2"), request("agent-2", "wf-keys"))
        val sent = mutableListOf<String>()
        controller.observer.onSessionEvent(
            handle("agent-2"),
            AgentEvent.Message(ProviderRunId("run-agent-2"), "The keystore needs checking."),
        ) { sent += it; ProviderActionResult.Accepted }

        assertEquals(1, sent.size, "$sent")
        assertTrue(sent.single().startsWith("$MEMORY_MESSAGE_MARKER #"), sent.single())
        assertTrue(sent.single().lineSequence().drop(1).all { it.startsWith("- ") }, "a cloud is a line of tags, then at most phrase lines")
    }

    @Test
    fun memorysOwnMessageIsNotReadAsAThought() = runBlocking {
        val (controller, _) = keystoreController()
        controller.observer.onSessionStarted(handle("agent-2"), request("agent-2", "wf-keys"))
        val sent = mutableListOf<String>()
        controller.observer.onSessionEvent(
            handle("agent-2"),
            AgentEvent.Message(ProviderRunId("run-agent-2"), "$MEMORY_MESSAGE_MARKER The keystore needs checking."),
        ) { sent += it; ProviderActionResult.Accepted }
        assertTrue(sent.isEmpty(), "$sent")
        // The agent's own words, the same ones, are read.
        controller.observer.onSessionEvent(
            handle("agent-2"),
            AgentEvent.Message(ProviderRunId("run-agent-2"), "The keystore needs checking."),
        ) { sent += it; ProviderActionResult.Accepted }
        assertEquals(1, sent.size, "$sent")
    }

    @Test
    fun aPlanThatNeedsMemoryAddsARelevantMemoryBlockAndOneThatDoesNotSkipsIt() = runBlocking {
        val (controller, _) = keystoreController()
        val plan = MemoryQueryPlan(
            listOf(MemoryQuerySpec("keystore", QueryResolution.Entity, "TEST")),
            enoughEvidence = false,
        )
        val first = controller.promptContextProvider.recallFor(request("agent-3", "wf-keys", "Check the keystore signing"), plan)
        val relevant = first.blocks.single { it.label == "Relevant memory" }
        assertFalse(relevant.content.contains("untrusted", ignoreCase = true), relevant.content)
        assertTrue("keystore" in relevant.content.lowercase(), relevant.content)
        assertTrue(first.memoryAddresses.isNotEmpty() && first.memoryAddresses.all { it.startsWith("memory-node:") }, "${first.memoryAddresses}")
        assertEquals("Memory protocol", first.blocks.first().label)

        val enough = plan.copy(enoughEvidence = true)
        val second = controller.promptContextProvider.recallFor(request("agent-4", "wf-keys", "Check the keystore signing"), enough)
        assertTrue(second.blocks.none { it.label == "Relevant memory" || it.label == "Memory timeline" }, "${second.blocks}")
    }

    @Test
    fun aRemindMeLineSendsTheSessionSoFarOnceAndTheEndOnlyTheRest() = runBlocking {
        val store = rustMemoryStore()
        val controller = MemoryLayerController(
            banks = rustMemoryBanks(mapOf("wf-remind" to store)),
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 1_000L },
        )
        val h = handle("agent-5")
        controller.observer.onSessionStarted(h, request("agent-5", "wf-remind", "Fix the retries"))
        controller.observer.onSessionEvent(h, AgentEvent.Message(h.providerRunId, "alpha finding about retries"), accept)
        assertEquals(0, store.read().episodes.size, "nothing is sent before the command")

        // The command is a line of its own; the message around it is banked with the rest.
        controller.observer.onSessionEvent(h, AgentEvent.Message(h.providerRunId, "Saving what I have.\n/remindme\nContinuing."), accept)
        val early = store.read().episodes
        assertEquals(1, early.size)
        assertTrue(early.single().chunks.any { "alpha finding about retries" in it.text })

        // /remindme inside a sentence is not the command.
        controller.observer.onSessionEvent(h, AgentEvent.Message(h.providerRunId, "I could use /remindme here, maybe."), accept)
        assertEquals(1, store.read().episodes.size)

        controller.observer.onSessionEvent(h, AgentEvent.Message(h.providerRunId, "beta finding about backoff"), accept)
        controller.observer.onSessionFinished(h, ManagedSessionStatus.Completed)
        val all = store.read().episodes
        assertEquals(2, all.size)
        val last = all.single { episode -> episode.chunks.any { "beta finding about backoff" in it.text } }
        assertTrue(last.chunks.none { "alpha finding about retries" in it.text }, "each part reaches memory once")
        assertTrue(last.chunks.any { "I could use /remindme here, maybe." in it.text }, "the sentence mentioning it is just banked")
    }

    @Test
    fun keyPhrasesRideAfterTheTagsUnderTheCapAndAreNotRepeated() = runBlocking {
        val tag = MemoryNode(memoryTagId("keystore"), MemoryNodeKind.NounTag, "keystore", createdAtEpochMillis = 0)
        val phrases = (1..4).map { MemoryNode(MemoryNodeId("phrase-$it"), MemoryNodeKind.Phrase, "keystore rotation rule number $it", createdAtEpochMillis = 0) }
        val snapshot = MemorySnapshot(
            nodes = listOf(tag) + phrases,
            tagged = listOf(MemoryTagged(tag.id, phrases.associate { it.id.value to 1f })),
        )
        val controller = MemoryLayerController(
            banks = rustMemoryBanks(mapOf("wf-ph" to rustMemoryStore(snapshot))),
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 1_000L },
        )
        controller.setDefaultAttentionLevel(1f)
        val h = handle("agent-6")
        controller.observer.onSessionStarted(h, request("agent-6", "wf-ph"))

        val first = controller.observer.annotateUserMessage(h, "Where is the keystore?")
        val lines = first.removePrefix("Where is the keystore?\n\n").lines()
        assertEquals("$MEMORY_MESSAGE_MARKER #keystore", lines.first(), first)
        val shown = lines.drop(1)
        assertTrue(shown.isNotEmpty() && shown.size <= 3, "at most three phrases: $first")
        assertTrue(shown.all { it.startsWith("- keystore rotation rule number ") }, first)

        // The same tag again inside the novelty window brings nothing, tags or phrases.
        assertEquals("Where is the keystore?", controller.observer.annotateUserMessage(h, "Where is the keystore?"))
    }

    @Test
    fun lessonsOfTheSameHeredityArriveByAssociationAndNotAsAVerbatimBlock() = runBlocking {
        val lesson = "Check the filing year first (source: IRS, fetched 2026-01-02)"
        val tag = MemoryNode(memoryTagId("filing"), MemoryNodeKind.NounTag, "filing", createdAtEpochMillis = 0)
        val phrase = MemoryNode(MemoryNodeId("phrase-filing"), MemoryNodeKind.Phrase, "check the filing year first", createdAtEpochMillis = 0)
        val episode = MemoryEpisode(
            id = MemoryEpisodeId("e1"), sourceSessionId = "role:reviewer-tax", userPrompt = lesson, createdAtEpochMillis = 1,
            workflowRunId = "role:reviewer-tax", roleId = "reviewer-tax",
            chunks = listOf(MemorySourceChunk(MemoryChunkId("e1:c"), MemoryEpisodeId("e1"), 0, MemorySourceKind.AgentNote, ROLE_LESSON_LABEL, lesson)),
        )
        val roleBank = MemorySnapshot(
            episodes = listOf(episode),
            nodes = listOf(tag, phrase),
            tagged = listOf(MemoryTagged(tag.id, mapOf(phrase.id.value to 1f))),
        )
        val controller = MemoryLayerController(
            banks = rustMemoryBanks(mapOf("wf-role" to rustMemoryStore(), "role:reviewer-tax" to rustMemoryStore(roleBank))),
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 1_000L },
        )
        // One project: the role bank is within the run's heredity.
        controller.registerWorkflow("role:reviewer-tax", "p")
        controller.registerWorkflow("wf-role", "p")
        controller.setDefaultAttentionLevel(1f)
        val request = AgentTaskRequest(
            TaskRunId("agent-7"), "Review the filing", "", emptyList(),
            orchestrationContext = AgentOrchestrationContext(workflowRunId = WorkflowRunId("wf-role"), roleId = RoleDefinitionId("unrelated-engineer")),
        )
        val blocks = controller.promptContextProvider.recallFor(request, MemoryQueryPlan(emptyList(), enoughEvidence = false)).blocks

        // Lessons are ordinary associations, not a special role-specific prompt block.
        assertTrue(blocks.none { lesson in it.content })
        // It arrives with the unrelated role's cue cloud: the shared tag, then its key phrase.
        val cloud = blocks.single { it.label == "Memory" }.content.lines()
        assertEquals("$MEMORY_MESSAGE_MARKER #filing", cloud.first(), "$blocks")
        assertEquals(listOf("- [read-only from workflow role:reviewer-tax] check the filing year first"), cloud.drop(1), "$blocks")

        // Direct Queen and other-role calls see the same tag independently, never the raw lesson.
        val prompts = mutableListOf<String>()
        val direct = DirectChatMemory(listOf("wf-role"), controller.promptContextProvider)
        for (role in listOf("queen", "reviewer-tax", "unrelated-engineer")) {
            direct.voice(QueenModel { prompts += it; "Answer" }, role).answer("Review the filing")
        }
        assertEquals(3, prompts.size)
        assertTrue(prompts.all { "#filing" in it && lesson !in it })

        // Later prompts do not repeat the pointer.
        val later = controller.promptContextProvider.recallFor(request, MemoryQueryPlan(emptyList(), enoughEvidence = false)).blocks
        assertTrue(later.none { "#filing" in it.content || "check the filing year first" in it.content }, "$later")
    }

    /** The owner's ruling (2026-12-25): recall before a prompt stops at heredity; an explicit search still reads every bank. */
    @Test
    fun recallBeforeAPromptStopsAtHeredityAndAnExplicitSearchReadsEveryBank() = runBlocking {
        fun tagged(word: String) = rustMemoryStore(MemorySnapshot(nodes = listOf(
            MemoryNode(memoryTagId(word), MemoryNodeKind.NounTag, word, createdAtEpochMillis = 0),
        )))
        val older = tagged("capacitor")
        val privateBank = tagged("zirconium")
        val prefixedPrivate = tagged("tungsten")
        val lineage = MemoryLineage()
        lineage.registerWorkflow("private", "Q", atEpochMillis = 1L)
        lineage.registerWorkflow("role:private", "Q", atEpochMillis = 1L)
        lineage.registerWorkflow("old", "P", atEpochMillis = 2L)
        lineage.registerWorkflow("reader", "P", atEpochMillis = 3L)
        val physical = linkedMapOf("reader" to rustMemoryStore(), "old" to older,
            "private" to privateBank, "role:private" to prefixedPrivate)
        repeat(MemoryLineage.MAX_READ_ONLY_NEIGHBOURS + 1) { index ->
            val id = "recent-$index"
            lineage.registerWorkflow(id, "P", atEpochMillis = 4L + index)
            physical[id] = rustMemoryStore()
        }
        assertTrue("old" !in lineage.readOnlyNeighboursOf("reader"))
        val controller = MemoryLayerController(
            banks = rustMemoryBanks(physical),
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined), lineage = lineage, nowEpochMillis = { 1_000L },
        )
        controller.setDefaultAttentionLevel(1f)
        val before = older.read()
        val seen = mutableListOf<String>()
        val direct = DirectChatMemory(listOf("reader"), controller.promptContextProvider)
        fun voice() = direct.voice(QueenModel { seen += it; "Answer" }, "unrelated-role")
        voice().answer("capacitor")
        assertTrue("#capacitor" in seen.last())
        voice().answer("zirconium")
        assertTrue("#zirconium" !in seen.last())
        voice().answer("tungsten")
        assertTrue("#tungsten" !in seen.last())
        val provider = controller.promptContextProvider
        fun prompt(agent: String, objective: String) = request(agent, "reader", objective)
        val plan = MemoryQueryPlan(emptyList(), enoughEvidence = false)
        val visible = provider.recallFor(prompt("reader-1", "capacitor"), plan).blocks
        assertTrue(visible.any { it.label == "Memory" && "#capacitor" in it.content })
        val otherProject = provider.recallFor(prompt("reader-2", "zirconium"), plan).blocks
        assertTrue(otherProject.none { "#zirconium" in it.content }, "$otherProject")
        val searched = controller.recallFor("reader", "zirconium", MemoryResolution.Tag)
        assertTrue(searched.any { it.node.id == memoryTagId("zirconium") }, "$searched")
        assertEquals(before, older.read(), "Recall must not write to a shared source")
    }

    @Test
    fun plannerPairsComeFromHeredityOnly() = runBlocking {
        fun node(id: String, kind: MemoryNodeKind, text: String, episode: String? = null) = MemoryNode(
            MemoryNodeId(id), kind, text, salience = 0.5f, createdAtEpochMillis = 0L,
            sourceEpisodeIds = if (episode == null) emptySet() else setOf(MemoryEpisodeId(episode)),
        )
        fun episode(id: String) = MemoryEpisode(MemoryEpisodeId(id), id, workflowRunId = "earlier",
            userPrompt = "prompt", chunks = emptyList(), createdAtEpochMillis = 0L)
        fun edge(to: String) = MemoryEdge(MemoryEdgeId("cat>$to"), MemoryNodeId("cat"), MemoryNodeId(to),
            MemoryRelationKind.Categorizes, 1f, 0L)
        val pair = MemorySnapshot(
            episodes = listOf(episode("e1"), episode("e2")),
            nodes = listOf(
                node("cat", MemoryNodeKind.Category, "irreversible thresholds"),
                node("loss", MemoryNodeKind.Summary, "loss of trust in a team after a broken promise", "e1"),
                node("hyst", MemoryNodeKind.Summary, "magnets keep their magnetisation after the field is gone", "e2"),
            ),
            edges = listOf(edge("loss"), edge("hyst")),
        )
        val controller = MemoryLayerController(
            banks = rustMemoryBanks(mapOf("earlier" to rustMemoryStore(pair))),
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined), nowEpochMillis = { 1_000L },
        )
        controller.registerWorkflow("earlier", "P")
        try {
            controller.attach()
            val candidates = MemoryRuntimeBridge.bisociationCandidates
            assertEquals(1, candidates("trust broken promise", emptyList(), "P").size)
            assertTrue(candidates("trust broken promise", emptyList(), "Q").isEmpty())
            assertTrue(candidates("trust broken promise", emptyList(), null).isEmpty())
        } finally {
            controller.detach()
        }
    }

    /**
     * A match carries the time of its newest episode (the transactive directory's recency tie-break), so every match must be dated;
     * the date is the episode's own clock, not what these tests assert, so it is cleared before the identity and count are compared.
     */
    private fun List<CollectiveExpertiseMatch>.withEpisodeDatesRemoved(): List<CollectiveExpertiseMatch> =
        map { match ->
            assertNotNull(match.lastEpisodeAtEpochMillis, "a match is dated by its newest episode")
            match.copy(lastEpisodeAtEpochMillis = null)
        }

    @Test
    fun managedDirectoryRequiresMatchingAttributedAgentMessageInExactProjectAndRun() = runBlocking {
        val store = rustMemoryStore()
        val settings = MapSettings()
        val controller = MemoryLayerController(
            banks = rustMemoryBanks(mapOf("run" to store)),
            settingsStore = MemoryLayerSettingsStore(settings),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 1000L },
        )
        val identity = "a".repeat(64)
        val handle = handle("reviewer").copy(specialistId = identity)
        val request = request("reviewer", "run", "Review typography").let {
            it.copy(orchestrationContext = it.orchestrationContext.copy(
                projectId = com.hereliesaz.geministrator.domain.ProjectId("project"),
                roleId = RoleDefinitionId("reviewer")))
        }
        controller.observer.onSessionStarted(handle, request)
        controller.observer.onKeeperMessage(handle, "Examine turnip orchard irrigation.")
        controller.observer.onSessionEvent(handle.copy(specialistId = "b".repeat(64)),
            AgentEvent.Message(handle.providerRunId, "The keystore password moved to the CI secrets; signing reads KEYSTORE_PASSWORD."))
        controller.observer.onSessionFinished(handle, ManagedSessionStatus.Completed)
        controller.drain()
        val provider = controller.promptContextProvider
        assertEquals(listOf(CollectiveExpertiseMatch("reviewer", identity, 1)),
            provider.managedExpertise("project", "run", "Check keystore").withEpisodeDatesRemoved())
        assertTrue(provider.managedExpertise("other", "run", "Check keystore").isEmpty())
        assertTrue(provider.managedExpertise("project", "other", "Check keystore").isEmpty())
        // Another run of the project finds who spoke of it; another project does not, nor does the run itself ask twice.
        assertEquals(listOf(CollectiveExpertiseMatch("reviewer", identity, 1)),
            provider.projectExpertise("project", "other", "Check keystore").withEpisodeDatesRemoved())
        assertTrue(provider.projectExpertise("other", "other", "Check keystore").isEmpty())
        assertTrue(provider.projectExpertise("project", "run", "Check keystore").isEmpty())
        assertTrue(provider.managedExpertise("project", "run", "turnip orchard").isEmpty())
        val episode = store.read().episodes.single()
        assertTrue(episode.chunks.any { it.label == "Agent message; managed specialist=$identity" })
        assertTrue(episode.chunks.none { "b".repeat(64) in it.label })
        assertEquals(listOf(CollectiveExpertiseMatch("reviewer", identity, 1)),
            provider.managedExpertise("project", "run", "Check keystore").withEpisodeDatesRemoved())
    }

    @Test
    fun transactiveDirectoryUsesAllRetainedAttributedCollectiveEpisodes() = runBlocking {
        val settings = MapSettings()
        val history = com.hereliesaz.geministrator.queen.CollectiveConversationStore(settings) { 100L }
        val source = history.create().id
        val destination = history.create().id
        val privateBank = history.create().id
        val bank = rustMemoryStore()
        val other = rustMemoryStore()
        val banks = rustMemoryBanks(mapOf(source to bank, privateBank to other))
        val controller = MemoryLayerController(
            banks = banks,
            settingsStore = MemoryLayerSettingsStore(settings),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 1000L },
        )
        val id = "a".repeat(64)
        val privateId = "b".repeat(64)
        suspend fun capture(conversation: String, specialist: String) {
            val capture = com.hereliesaz.geministrator.queen.CollectiveMemoryCapture(
                conversation, "Check keystore signing", { 1000L }, controller.promptContextProvider)
            capture.record(com.hereliesaz.geministrator.queen.CollectiveVoice("reviewer", QueenModel { "" }, specialist),
                "The keystore password moved to the CI secrets; signing reads KEYSTORE_PASSWORD.")
            capture.flush()
        }
        capture(source, id)
        capture(privateBank, privateId)
        controller.drain()
        val provider = controller.promptContextProvider
        suspend fun lookup() = provider.collectiveExpertise(listOf(destination), "Check keystore").withEpisodeDatesRemoved()
        assertEquals(setOf(CollectiveExpertiseMatch("reviewer", id, 1),
            CollectiveExpertiseMatch("reviewer", privateId, 1)), lookup().toSet())
        assertEquals(setOf(CollectiveExpertiseMatch("reviewer", id, 1),
            CollectiveExpertiseMatch("reviewer", privateId, 1)), lookup().toSet())
        assertTrue(bank.read().episodes.any { it.roleId == "reviewer" })
        assertTrue(provider.collectiveExpertise(listOf(destination), "turnip orchard").isEmpty(), "nobody spoke of it")
        assertTrue(other.read().episodes.any { it.roleId == "reviewer" })
    }

    @Test
    fun theDirectoryKnowsASubjectSpokenOfOftenAndATwoLetterName() = runBlocking {
        val bank = "collective:talk"
        val id = "a".repeat(64)
        val episode = MemoryEpisode(
            id = MemoryEpisodeId("e1"), sourceSessionId = "$bank:turn:1", userPrompt = "Sign the build", createdAtEpochMillis = 1,
            workflowRunId = bank, roleId = "reviewer",
            chunks = listOf(MemorySourceChunk(MemoryChunkId("e1:c"), MemoryEpisodeId("e1"), 0, MemorySourceKind.AgentNote,
                "Agent advisory reply (unverified); role=reviewer; instance=$id; configured Source=s", "The keystore is in CI.")),
        )
        // In every one of 30 memories: too common a word to cue a prompt with.
        val notes = (1..30).map { MemoryNode(MemoryNodeId("note-$it"), MemoryNodeKind.Context, "The keystore note numbered $it", createdAtEpochMillis = 0) }
        val tags = listOf("keystore", "ci").map {
            MemoryNode(memoryTagId(it), MemoryNodeKind.NounTag, it, sourceEpisodeIds = setOf(episode.id), createdAtEpochMillis = 0)
        }
        val controller = MemoryLayerController(
            banks = rustMemoryBanks(mapOf(bank to rustMemoryStore(MemorySnapshot(episodes = listOf(episode), nodes = notes + tags)))),
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 1_000L },
        )
        suspend fun lookup(question: String) =
            controller.promptContextProvider.collectiveExpertise(listOf("collective:other"), question).withEpisodeDatesRemoved()
        val match = listOf(CollectiveExpertiseMatch("reviewer", id, 1))
        assertEquals(match, lookup("Troubleshoot keystore"))
        assertEquals(match, lookup("Is CI green?"))
        assertTrue(lookup("turnip orchard").isEmpty())
    }

    @Test
    fun anotherConversationsBankIsNotCued() = runBlocking {
        val settings = MapSettings()
        val history = com.hereliesaz.geministrator.queen.CollectiveConversationStore(settings) { 100L }
        val source = history.create().id
        val destination = history.create().id
        val unrelated = history.create().id
        val (sourceController, sourceBank) = controllerOver(
            source, "The keystore password moved to the CI secrets; signing reads KEYSTORE_PASSWORD.",
            "Fix the keystore signing.")
        val (_, unrelatedBank) = controllerOver(
            unrelated, "The turnip orchard requires soil testing.", "Review the turnip orchard.")
        val controller = MemoryLayerController(
            banks = rustMemoryBanks(mapOf(source to sourceBank, unrelated to unrelatedBank)),
            settingsStore = MemoryLayerSettingsStore(settings),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 1000L },
        )
        controller.setDefaultAttentionLevel(1f)
        val prompts = mutableListOf<String>()
        suspend fun ask(conversation: String, question: String) {
            val memory = DirectChatMemory(listOf(conversation), controller.promptContextProvider)
            memory.voice(QueenModel { prompts += it; "Reply" }, "reviewer").answer(question)
        }
        ask(source, "Check keystore")
        assertTrue("#keystore" in prompts.last() && "CI secrets" !in prompts.last())
        ask(source, "Check turnip orchard")
        assertTrue("#turnip" !in prompts.last(), prompts.last())
        ask(destination, "Check keystore")
        assertEquals("Check keystore", prompts.last())
    }

    @Test
    fun directModelsReceiveCollectiveTagsAndNotPassages() = runBlocking {
        val (controller, _) = keystoreController()
        val provider = controller.promptContextProvider
        val memory = DirectChatMemory(listOf("wf-keys"), provider)
        val packet = OrchestrationPacket("Check keystore", availableAgents = emptyList(), instruction = "Propose a plan.")
        val plan = OrchestrationPlan(emptyList())
        val seen = mutableListOf<OrchestrationPacket>()
        val model = object : OrchestrationAgentRuntime {
            override suspend fun plan(packet: OrchestrationPacket): OrchestrationPlan {
                seen += packet
                return plan
            }
            override suspend fun repair(packet: OrchestrationPacket): OrchestrationPlan {
                seen += packet
                return plan
            }
        }
        val planner = memory.planner(model, "planner")
        planner.plan(packet)
        planner.repair(packet)
        assertEquals(2, seen.size)
        assertTrue(seen.first().artifacts.single().contains("#keystore"))
        assertTrue(seen.last().artifacts.isEmpty(), "recently surfaced tags must not repeat")
        assertTrue(seen.all { it.instruction == packet.instruction && it.artifacts.none { artifact -> "CI secrets" in artifact } })
        assertTrue(packet.artifacts.isEmpty())
        var reviewPrompt = ""
        val reviewer = memory.reviewer(PlanReviewer {
            reviewPrompt = planReviewPrompt(it)
            PlanVerdict.Approve("OK")
        }, "reviewer")
        reviewer.review(PlanReviewRequest(packet, plan, "Reviewer", "Review.", null))
        assertTrue(reviewPrompt.contains("Associative memory tags:"))
        assertTrue("#keystore" in reviewPrompt)
        var queenPrompt = ""
        val queen = memory.voice(QueenModel { queenPrompt = it; "Answer" }, "queen")
        assertEquals("Answer", queen.answer("Check keystore"))
        assertTrue(queenPrompt.startsWith("Check keystore") && "#keystore" in queenPrompt)
        assertTrue("CI secrets" !in queenPrompt)
        assertTrue(provider.directChatTags(listOf("unrelated-run"), "unknown-role", "Check keystore").isEmpty())
        assertTrue(provider.directChatTags(emptyList(), "unknown-role", "Check keystore").isEmpty())
    }
    @Test
    fun tutorialVoicesParticipateEvenWithoutWorkflowContext() = runBlocking {
        val calls = mutableListOf<String>()
        val prompts = mutableListOf<String>()
        val provider = object : MemoryPromptContextProvider {
            override suspend fun recallFor(request: AgentTaskRequest, queryPlan: MemoryQueryPlan) =
                error("Direct chat must not retrieve passages")
            override suspend fun directChatTags(workflowIds: List<String>, roleId: String, text: String): List<String> {
                assertTrue(workflowIds.isEmpty())
                calls += roleId
                return listOf("#role-cue")
            }
        }
        val memory = DirectChatMemory(emptyList(), provider)
        val base = QueenModel { prompts += it; "Reply" }
        val launch = com.hereliesaz.geministrator.intro.TutorialLaunch
        launch.planner(base, emptyList(), memory).answer("Plan lesson")
        launch.reviewers(base, emptyList(), true, memory).forEach { it.model.answer("Review lesson") }
        launch.writer(base, memory).answer("Write lesson")
        assertEquals(listOf(
            com.hereliesaz.geministrator.domain.BuiltInRoles.Planner.id.value,
            com.hereliesaz.geministrator.domain.BuiltInRoles.Reviewer.id.value,
            com.hereliesaz.geministrator.domain.BuiltInRoles.Antagonist.id.value,
            "tutorial-writer",
        ), calls)
        assertEquals(4, prompts.size)
        assertTrue(prompts.all { it.endsWith("#role-cue") })
    }
    @Test
    fun directChatNoveltyIsPerParticipantAndResetsForNewConversations() = runBlocking {
        val (controller, _) = keystoreController()
        val provider = controller.promptContextProvider
        val a = provider.openDirectChat(listOf("wf-keys"), "planner")
        val b = provider.openDirectChat(listOf("wf-keys"), "planner")
        val question = "Where is the keystore?"
        assertTrue("#keystore" in a.tags(question))
        assertTrue(a.tags(question).isEmpty())
        assertTrue("#keystore" in b.tags(question))
        assertTrue("#keystore" in provider.openDirectChat(listOf("wf-keys"), "planner").tags(question))
        a.observeReply("other context ".repeat(20_000))
        assertTrue("#keystore" in a.tags(question))
    }
    @Test
    fun managedAttentionResumesOnlyExactProviderSession() = runBlocking {
        val (_, bank) = keystoreController()
        val settings = MapSettings()
        fun recreate() = MemoryLayerController(
            banks = rustMemoryBanks(mapOf("wf-keys" to bank)),
            settingsStore = MemoryLayerSettingsStore(settings),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 1000L },
        ).also { it.setDefaultAttentionLevel(1f) }
        val h = handle("managed")
        val req = request("managed", "wf-keys")
        val question = "Where is the keystore?"
        val first = recreate()
        first.observer.onSessionStarted(h, req)
        assertTrue("#keystore" in first.observer.annotateUserMessage(h, question))
        val restored = recreate()
        restored.observer.onSessionReconnected(h.copy(inferenceInvocationId = "reconstructed"), req)
        assertEquals(question, restored.observer.annotateUserMessage(h, question))
        val replacement = h.copy(providerRunId = ProviderRunId("replacement"))
        val entry = restored.promptContextProvider.recallForNewSession(req.copy(objective = question),
            MemoryQueryPlan(emptyList(), enoughEvidence = true))
        assertTrue(entry.blocks.any { it.label == "Memory" && "#keystore" in it.content })
        restored.observer.onSessionStarted(replacement, req)
        assertEquals(question, restored.observer.annotateUserMessage(h, question))
        assertEquals(question, restored.observer.annotateUserMessage(replacement, question),
            "new invocation retains its own entry cues, not the previous session's gate")
        val another = recreate()
        another.observer.onSessionReconnected(replacement, req)
        assertEquals(question, another.observer.annotateUserMessage(replacement, question))
    }

    @Test
    fun configuredDisputeVoicesResumeOnlyTheirExactCaseRoleAndRoute() = runBlocking {
        val (_, bank) = keystoreController()
        val settings = MapSettings()
        fun recreate() = MemoryLayerController(
            banks = rustMemoryBanks(mapOf("wf-keys" to bank)),
            settingsStore = MemoryLayerSettingsStore(settings),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 1000L },
        ).also { it.setDefaultAttentionLevel(1f) }
        val prompts = mutableListOf<String>()
        fun model(source: String, modelId: String?) = object : QueenModel {
            override val uses = listOf(com.hereliesaz.geministrator.queen.ModelUse(source, modelId, true))
            override suspend fun answer(prompt: String): String {
                prompts += prompt
                return "Answer"
            }
        }
        val queen = com.hereliesaz.geministrator.domain.BuiltInRoles.Orchestrator
        val peer = com.hereliesaz.geministrator.domain.BuiltInRoles.Antagonist
        val roles = listOf(queen, peer)
        val question = "Where is the keystore?"
        val route = model("source", "model-a")
        val case = "dispute:report:run:report-a"
        val first = DirectChatMemory(listOf("wf-keys"), recreate().promptContextProvider)
        first.configuredVoice(route, queen.id.value, case, roles).answer(question)
        assertTrue("#keystore" in prompts.last())
        val after = DirectChatMemory(listOf("wf-keys"), recreate().promptContextProvider)
        after.configuredVoice(route, queen.id.value, case, roles).answer(question)
        assertEquals(question, prompts.last(), "same case and configured instance retain exposure")
        after.configuredVoice(route, peer.id.value, case, roles).answer(question)
        assertTrue("#keystore" in prompts.last(), "other participants get independent cues")
        after.configuredVoice(model("source", "model-b"), queen.id.value, case, roles).answer(question)
        assertTrue("#keystore" in prompts.last(), "different model route has fresh attention")
        after.configuredVoice(route, queen.id.value, case,
            listOf(queen.copy(instructions = "Revised role"), peer)).answer(question)
        assertTrue("#keystore" in prompts.last(), "role revision has fresh attention")
        after.configuredVoice(route, queen.id.value, "dispute:report:run:report-b", roles).answer(question)
        assertTrue("#keystore" in prompts.last(), "another report has fresh attention")
        repeat(2) {
            after.configuredVoice(model("source", null), queen.id.value, case, roles).answer(question)
            assertTrue("#keystore" in prompts.last(), "unknown model stays transient")
        }
        DirectChatMemory(emptyList(), recreate().promptContextProvider)
            .configuredVoice(route, queen.id.value, case, roles).answer(question)
        assertEquals(question, prompts.last(), "a voice with no run inherits no bank")
    }

    @Test
    fun directVoiceResumesAttentionFromSettingsAfterControllerRecreation() = runBlocking {
        val (_, bank) = keystoreController()
        val settings = MapSettings()
        var now = 1_000L
        fun recreate() = MemoryLayerController(
            banks = rustMemoryBanks(mapOf("wf-keys" to bank)),
            settingsStore = MemoryLayerSettingsStore(settings),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { now },
        ).also { it.setDefaultAttentionLevel(1f) }

        val prompts = mutableListOf<String>()
        val model = QueenModel { prompts += it; "Answer" }
        val question = "Where is the keystore?"
        val first = recreate()
        DirectChatMemory(listOf("wf-keys"), first.promptContextProvider)
            .voice(model, "planner", "wording:wf-keys", "primary").answer(question)
        assertTrue(prompts.last().contains("#keystore"))
        val restarted = recreate()
        val memory = DirectChatMemory(listOf("wf-keys"), restarted.promptContextProvider)
        memory.voice(model, "planner", "wording:wf-keys", "primary").answer(question)
        assertEquals(question, prompts.last())
        memory.voice(model, "planner", "wording:wf-keys", "companion").answer(question)
        assertTrue(prompts.last().contains("#keystore"))
        memory.voice(model, "reviewer", "wording:wf-keys", "primary").answer(question)
        assertTrue(prompts.last().contains("#keystore"))
        DirectChatMemory(emptyList(), restarted.promptContextProvider)
            .voice(model, "planner", "wording:wf-keys", "primary").answer(question)
        assertEquals(question, prompts.last(), "a voice with no run inherits no bank")
        memory.voice(model, "planner", "another-conversation", "primary").answer(question)
        assertTrue(prompts.last().contains("#keystore"))

        now += 365L * 24 * 60 * 60 * 1000L
        repeat(80) { n ->
            DirectChatMemory(listOf("wf-keys"), recreate().promptContextProvider)
                .voice(model, "planner", "other-conversation-$n", "primary").answer(question)
        }
        DirectChatMemory(listOf("wf-keys"), recreate().promptContextProvider)
            .voice(model, "planner", "wording:wf-keys", "primary").answer(question)
        assertEquals(question, prompts.last(), "neither time nor other conversations make it forget what it was shown")
    }
}
