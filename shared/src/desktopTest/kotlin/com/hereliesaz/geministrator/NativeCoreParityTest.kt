package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.BlockingReason
import com.hereliesaz.geministrator.domain.RetryReason
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.events.ChainTip
import com.hereliesaz.geministrator.events.EventChain
import com.hereliesaz.geministrator.workflow.ROLE_BUDGET_SPENT
import com.hereliesaz.geministrator.workflow.TaskRunTransitions
import com.hereliesaz.geministrator.workflow.WorkflowRunFactory
import com.hereliesaz.geministrator.workflow.isEffectfulStep
import com.hereliesaz.geministrator.workflow.nativeStatus
import com.hereliesaz.geministrator.workflow.WorkflowGraphValidator
import com.hereliesaz.geministrator.memory.webGraphNatively
import com.hereliesaz.geministrator.memory.webHiveNatively
import com.hereliesaz.geministrator.memory.webNoteFilesNatively
import com.hereliesaz.geministrator.memory.webNoteNatively
import com.hereliesaz.geministrator.memory.webSearchNatively
import com.hereliesaz.geministrator.memory.webTitlesNatively
import com.hereliesaz.geministrator.memory.WebTitle
import com.hereliesaz.geministrator.memory.webLayoutNatively
import com.hereliesaz.geministrator.memory.procedural.formSlottedSequencesNatively
import com.hereliesaz.geministrator.memory.MemoryLanguage
import com.hereliesaz.geministrator.memory.MemoryEdge
import com.hereliesaz.geministrator.memory.MemoryEdgeId
import com.hereliesaz.geministrator.memory.MemoryEpisode
import com.hereliesaz.geministrator.memory.MemoryEpisodeId
import com.hereliesaz.geministrator.memory.MemoryNode
import com.hereliesaz.geministrator.memory.MemoryNodeId
import com.hereliesaz.geministrator.memory.MemoryNodeKind
import com.hereliesaz.geministrator.memory.MemoryQueueId
import com.hereliesaz.geministrator.memory.MemoryRelationKind
import com.hereliesaz.geministrator.memory.MemoryStoreMutation
import com.hereliesaz.geministrator.memory.desktopMemoryBank
import com.hereliesaz.geministrator.memory.procedural.FormedHabit
import com.hereliesaz.geministrator.memory.procedural.HabitFormation
import com.hereliesaz.geministrator.memory.procedural.HabitFormationSettings
import com.hereliesaz.geministrator.memory.procedural.ProcedureArtifact
import com.hereliesaz.geministrator.memory.procedural.HabitSettings
import com.hereliesaz.geministrator.memory.procedural.ProcedureDeliberationOutcome
import com.hereliesaz.geministrator.memory.procedural.ProcedureFlagSource
import com.hereliesaz.geministrator.memory.procedural.ProcedureTraceDeliberation
import com.hereliesaz.geministrator.memory.procedural.ProcedureTraceFlag
import com.hereliesaz.geministrator.memory.procedural.ProcedureTraceSlot
import com.hereliesaz.geministrator.memory.procedural.ProcedureTraceVerification
import com.hereliesaz.geministrator.memory.procedural.describeHabitsNatively
import com.hereliesaz.geministrator.memory.procedural.formHabitsNatively
import com.hereliesaz.geministrator.memory.procedural.formSequencesNatively
import com.hereliesaz.geministrator.memory.procedural.habitOfferTextNatively
import com.hereliesaz.geministrator.memory.procedural.HabitReplayPlanner
import com.hereliesaz.geministrator.memory.procedural.HabitStepReplay
import com.hereliesaz.geministrator.memory.procedural.NativeLedgerOp
import com.hereliesaz.geministrator.memory.procedural.ProcedureSideEffect
import com.hereliesaz.geministrator.memory.procedural.ReplayContextItem
import com.hereliesaz.geministrator.memory.procedural.ReplayDecision
import com.hereliesaz.geministrator.memory.procedural.ReplayGeneralization
import com.hereliesaz.geministrator.memory.procedural.ReplayInputs
import com.hereliesaz.geministrator.memory.procedural.ReplayPermissions
import com.hereliesaz.geministrator.memory.procedural.ReplayQuery
import com.hereliesaz.geministrator.memory.procedural.ReplaySourceRun
import com.hereliesaz.geministrator.memory.procedural.openReplayLedgerNatively
import com.hereliesaz.geministrator.memory.procedural.eligibleHabitRefsNatively
import com.hereliesaz.geministrator.memory.procedural.habitRefsRecallNatively
import com.hereliesaz.geministrator.memory.procedural.generalizeReplayNatively
import com.hereliesaz.geministrator.memory.procedural.habitCatalogueNatively
import com.hereliesaz.geministrator.memory.procedural.habitInvokeRefsNatively
import com.hereliesaz.geministrator.memory.procedural.ActionBody
import com.hereliesaz.geministrator.memory.procedural.actionBodyOfNatively
import com.hereliesaz.geministrator.memory.procedural.actionBodyParseNatively
import com.hereliesaz.geministrator.memory.procedural.eventCueMatchesNatively
import com.hereliesaz.geministrator.memory.procedural.eventCueTextNatively
import com.hereliesaz.geministrator.memory.procedural.eventCueWordsNatively
import com.hereliesaz.geministrator.memory.procedural.eventWordsNatively
import com.hereliesaz.geministrator.memory.procedural.foldActionsNatively
import com.hereliesaz.geministrator.memory.procedural.parseHabitDecisionsNatively
import com.hereliesaz.geministrator.providers.ActionGate
import com.hereliesaz.geministrator.providers.ActionRecord
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.hereliesaz.geministrator.memory.procedural.HabitReplayLedger
import com.hereliesaz.geministrator.memory.procedural.InMemoryProcedureStore
import com.hereliesaz.geministrator.memory.procedural.ProcedureDefinition
import com.hereliesaz.geministrator.memory.procedural.ProcedureKind
import com.hereliesaz.geministrator.memory.procedural.ProcedureMutation
import com.hereliesaz.geministrator.memory.procedural.ProcedureParameter
import com.hereliesaz.geministrator.memory.procedural.ProcedureParameterType
import com.hereliesaz.geministrator.memory.procedural.ProcedureReference
import com.hereliesaz.geministrator.memory.procedural.ProcedureStep
import com.hereliesaz.geministrator.memory.procedural.ProcedureTrace
import com.hereliesaz.geministrator.memory.procedural.ProcedureTraceOutcome
import com.hereliesaz.geministrator.memory.procedural.ProcedureTracePhase
import com.hereliesaz.geministrator.memory.procedural.openNativeProcedureStore
import com.hereliesaz.geministrator.workflow.ProviderFailover
import com.hereliesaz.geministrator.memory.MemoryConsolidationStage
import com.hereliesaz.geministrator.memory.MemoryMicroAgentRole
import com.hereliesaz.geministrator.memory.MemoryMutationBatch
import com.hereliesaz.geministrator.memory.MemoryWorkItem
import com.hereliesaz.geministrator.memory.MemoryWorkPacket
import com.hereliesaz.geministrator.memory.ProgrammaticMemoryClerks
import com.hereliesaz.geministrator.memory.consolidateClerkNatively
import com.hereliesaz.geministrator.memory.consolidateContrastNatively
import kotlinx.coroutines.runBlocking
import kotlin.random.Random
import com.hereliesaz.geministrator.memory.procedural.ReplayLedgerState
import com.hereliesaz.geministrator.memory.procedural.ReplayRejectionReason
import com.hereliesaz.geministrator.memory.procedural.ReplayStatus
import com.hereliesaz.geministrator.memory.procedural.SlottedActionBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The native core from Kotlin's side: it loads with the expected ABI, its rules answer the cases here through rust/crates/aive-ffi,
 * and where Kotlin code is still live beside a Rust rule (the task transition table, the event chain's links, the in-memory
 * procedure store) the two agree.
 */
class NativeCoreParityTest {
    private fun id(v: String) = RoleDefinitionId(v)
    private fun step(
        time: Long, a: String, b: String, role: String, delta: Int, kind: EchoStepKind, source: String? = null,
    ) = EchoStep(time, a, b, id(role), delta, kind, source?.let(::id))

    @Test
    fun theNativeCoreLoadsAndReportsTheExpectedAbi() {
        NativeCore.require()
        assertEquals(NativeCore.EXPECTED_ABI_VERSION, uniffi.aive_ffi.abiVersion())
    }

    @Test
    fun noStepsLeavesBalancesAlone() {
        assertEquals(mapOf(id("a") to 7, id("b") to 0), applyEchoSteps(mapOf(id("a") to 7, id("b") to 0), emptyList()))
        assertEquals(emptyMap(), applyEchoSteps(emptyMap(), emptyList()))
    }

    @Test
    fun aSelfReadRaisesEchoAndAnUnseenRoleStartsAtZero() {
        // EchoEffectsTest / CreatureNeedsTest: own-role reads give +60 (0.6 of a point).
        val out = applyEchoSteps(mapOf(id("engineer") to 1_000), listOf(step(2, "build", "plan", "engineer", 60, EchoStepKind.Read, "engineer")))
        assertEquals(1_060, out.getValue(id("engineer")))
        assertEquals(60, applyEchoSteps(emptyMap(), listOf(step(2, "build", "plan", "qa", 60, EchoStepKind.Read, "qa"))).getValue(id("qa")))
    }

    @Test
    fun balancesClampAtBothEnds() {
        assertEquals(10_000, applyEchoSteps(mapOf(id("r") to 9_990), listOf(step(1, "a", "b", "r", 60, EchoStepKind.Read))).getValue(id("r")))
        assertEquals(0, applyEchoSteps(mapOf(id("r") to 100), listOf(step(1, "a", "b", "r", -360, EchoStepKind.Read))).getValue(id("r")))
    }

    @Test
    fun aFeveredCreatureIgnoresCriticismButNotAReadOrALaterSlip() {
        val fevered = mapOf(id("r") to 6_000)
        assertEquals(6_000, applyEchoSteps(fevered, listOf(step(1, "a", "b", "r", -900, EchoStepKind.Criticism))).getValue(id("r")))
        assertEquals(5_100, applyEchoSteps(mapOf(id("r") to 5_999), listOf(step(1, "a", "b", "r", -899, EchoStepKind.Criticism))).getValue(id("r")))
        assertEquals(4_000, applyEchoSteps(fevered, listOf(step(1, "a", "b", "r", -2_000, EchoStepKind.Read))).getValue(id("r")))
        // Criticism that arrives after a read has taken it below fevered does count.
        val twice = applyEchoSteps(fevered, listOf(
            step(1, "a", "b", "r", -100, EchoStepKind.Read), step(2, "a", "b", "r", -900, EchoStepKind.Criticism),
        ))
        assertEquals(5_000, twice.getValue(id("r")))
    }

    @Test
    fun aSepticProducerInfectsItsReaderOnlyOnAReadOfAnotherRole() {
        val start = mapOf(id("septic") to 8_500, id("reader") to 100, id("healthy") to 8_499, id("r2") to 100)
        val out = applyEchoSteps(start, listOf(
            step(1, "t", "s", "reader", 40, EchoStepKind.Read, "septic"),
            step(2, "t", "s", "r2", 40, EchoStepKind.Read, "healthy"),
            step(3, "t", "s", "septic", 60, EchoStepKind.Read, "septic"),
            step(4, "t", "s", "reader", 40, EchoStepKind.Memory, "septic"),
        ))
        assertEquals(100 + 40 + 300 + 40, out.getValue(id("reader")))
        assertEquals(140, out.getValue(id("r2")))
        assertEquals(8_560, out.getValue(id("septic")))
    }

    @Test
    fun stepsApplyInTimeThenKeyThenKindOrderWhateverOrderTheyArriveIn() {
        val steps = listOf(
            step(5, "b", "x", "r", -4_000, EchoStepKind.Read),
            step(5, "a", "y", "r", -900, EchoStepKind.Criticism),
            step(5, "a", "x", "r", -300, EchoStepKind.Memory),
            step(5, "a", "x", "r", -200, EchoStepKind.Read),
            step(1, "z", "z", "r", 30, EchoStepKind.Read),
        )
        val start = mapOf(id("r") to 6_100)
        val forward = applyEchoSteps(start, steps)
        assertEquals(730, forward.getValue(id("r")))
        assertEquals(forward, applyEchoSteps(start, steps.reversed()))
        assertEquals(forward, applyEchoSteps(start, steps.shuffled(Random(7))))
    }

    @Test
    fun idsOrderByUtf16LikeKotlinNotByCodePoint() {
        val wide = "\uFF5E"
        val emoji = "\uD83D\uDE00"
        val steps = listOf(
            step(1, wide, "b", "r", -2_000, EchoStepKind.Read),
            step(1, emoji, "b", "r", -900, EchoStepKind.Criticism),
        )
        // Kotlin orders the emoji (0xD83D...) before U+FF5E, so the criticism is ignored while fevered: 6500 - 2000.
        assertEquals(4_500, applyEchoSteps(mapOf(id("r") to 6_500), steps).getValue(id("r")))
    }

    @Test
    fun negativeAndHugeTimesOrderAsSignedLongs() {
        val steps = listOf(
            step(Long.MAX_VALUE, "a", "b", "r", -2_000, EchoStepKind.Read),
            step(Long.MIN_VALUE, "a", "b", "r", -900, EchoStepKind.Criticism),
            step(0, "a", "b", "r", 10, EchoStepKind.Read),
        )
        // The criticism comes first, while fevered, so it is ignored; then +10, then -2000.
        assertEquals(4_510, applyEchoSteps(mapOf(id("r") to 6_500), steps).getValue(id("r")))
    }

    @Test
    fun aMissingNativeCoreIsNamedForTheKeeper() {
        val message = NativeCoreUnavailable("the library 'aive_ffi' did not load (no such file)").message.orEmpty()
        assertEquals(ErrorKind.NativeCore, classifyError(message))
        assertFailsWith<NativeCoreUnavailable> { throw NativeCoreUnavailable("x") }
        // It is the app's own library, not a provider's failure: no failover, no cooldown, no Source switched off.
        assertEquals(false, ProviderFailover.shouldFailOver(ErrorKind.NativeCore))
        assertEquals(false, ProviderFailover.isConclusive(ErrorKind.NativeCore))
        assertEquals(0L, ProviderFailover.cooldownMillis(ErrorKind.NativeCore, "retry in 90 seconds", 1.0))
    }

    private fun definitionOf(tasks: List<TaskDefinition>) = WorkflowDefinition(WorkflowDefinitionId("wf"), "wf", tasks = tasks)

    @Test
    fun aCycleAndItsMessageSurviveTheCrossing() {
        val a = TaskDefinition(TaskDefinitionId("a"), "a", "a", RoleDefinitionId("r"), dependsOn = setOf(TaskDefinitionId("b")))
        val b = TaskDefinition(TaskDefinitionId("b"), "b", "b", RoleDefinitionId("r"), dependsOn = setOf(TaskDefinitionId("a")))
        val errors = WorkflowGraphValidator.validate(definitionOf(listOf(a, b)))
        assertEquals(listOf(com.hereliesaz.geministrator.workflow.WorkflowValidationError.Cycle(setOf(TaskDefinitionId("a"), TaskDefinitionId("b")))), errors)
    }

    @Test
    fun theTaskTransitionTableAgreesWithKotlinForEveryPair() {
        var allowed = 0
        for (from in TaskRunStatus.entries) for (to in TaskRunStatus.entries) {
            val kotlin = TaskRunTransitions.canTransition(from, to)
            assertEquals(kotlin, uniffi.aive_ffi.taskTransitionAllowed(nativeStatus(from), nativeStatus(to)), "Rust and Kotlin disagree on $from -> $to")
            if (kotlin) allowed++
        }
        assertTrue(allowed in 20..100, "only $allowed transitions are allowed")
    }

    @Test
    fun anOpenedRunMachineSnapshotsAsKotlinDoesAndAnIdleTickAsksNothing() {
        var withReasons = 0
        for (seed in 1..400) {
            val rng = Random(seed)
            val n = 1 + rng.nextInt(7)
            val tasks = (0 until n).map { i ->
                TaskDefinition(id = TaskDefinitionId("t$i"), name = "task $i", objective = "do $i", roleId = RoleDefinitionId("role"))
            }
            val undecided = tasks.map { it.id }.filter { rng.nextInt(8) == 0 }.toSet()
            val taskRuns = tasks.associate { task ->
                val reason = if (rng.nextInt(3) == 0) BlockingReason(code = ROLE_BUDGET_SPENT, message = "reason ${task.id.value} given") else null
                if (reason != null) withReasons++
                task.id to TaskRun(
                    id = TaskRunId("r${task.id.value}-$seed"), taskDefinitionId = task.id, status = TaskRunStatus.entries[rng.nextInt(TaskRunStatus.entries.size)],
                    attempt = 1 + rng.nextInt(4), assignedRoleId = null, blockingReason = reason,
                )
            }
            val run = WorkflowRun(
                id = WorkflowRunId("run"), projectId = ProjectId("p"), workflowDefinitionId = WorkflowDefinitionId("wf"), objective = "o",
                status = WorkflowRunStatus.entries[rng.nextInt(WorkflowRunStatus.entries.size)], taskRuns = taskRuns, createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
            )
            val before = com.hereliesaz.geministrator.workflow.RunMachineCrossings.count
            val machine = com.hereliesaz.geministrator.workflow.openRunMachine(definitionOf(tasks), run, undecided)
            machine.use {
                assertEquals(com.hereliesaz.geministrator.workflow.runSnapshot(run, undecided), it.snapshot(), "Rust and Kotlin snapshot seed $seed differently")
                // The first tick settles the run (releases what is Blocked, asks for what is Ready, derives the status);
                // a second at the same time is the idle one.
                it.step(listOf(com.hereliesaz.geministrator.workflow.RunInput.Tick(5_000L + seed)))
                val answer = it.step(listOf(com.hereliesaz.geministrator.workflow.RunInput.Tick(5_000L + seed)))
                assertTrue(!answer.persist && answer.changes.isEmpty() && answer.entries.isEmpty() && answer.effects.isEmpty() && answer.runStatus == null, "an idle tick answered something for seed $seed")
            }
            assertEquals(4L, com.hereliesaz.geministrator.workflow.RunMachineCrossings.count - before, "open, snapshot and two steps are four crossings")
        }
        assertTrue(withReasons > 100, "only $withReasons tasks had a blocking reason")
    }

    /** A run machine kept between passes and told only what changed answers what one opened fresh over the same run does. */
    @Test
    fun aKeptRunMachineAnswersAsAFreshOneAfterTheRunChangedOutsideIt() {
        var answered = 0
        for (seed in 1..300) {
            val rng = Random(seed)
            val tasks = (0 until 2 + rng.nextInt(6)).map { i ->
                TaskDefinition(
                    id = TaskDefinitionId("t$i"), name = "task $i", objective = "do $i", roleId = RoleDefinitionId("role"),
                    dependsOn = (0 until i).filter { rng.nextInt(3) == 0 }.map { TaskDefinitionId("t$it") }.toSet(),
                )
            }
            val definition = definitionOf(tasks)
            fun taskRun(id: TaskDefinitionId) = TaskRun(
                id = TaskRunId("r${id.value}-$seed"), taskDefinitionId = id, status = TaskRunStatus.entries[rng.nextInt(TaskRunStatus.entries.size)],
                attempt = 1 + rng.nextInt(3), assignedRoleId = null,
            )
            var run = WorkflowRun(
                id = WorkflowRunId("run"), projectId = ProjectId("p"), workflowDefinitionId = WorkflowDefinitionId("wf"), objective = "o",
                status = WorkflowRunStatus.Running, taskRuns = tasks.associate { it.id to taskRun(it.id) }, createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
            )
            val machines = com.hereliesaz.geministrator.workflow.RunMachines()
            repeat(6) { round ->
                val undecided = tasks.map { it.id }.filter { rng.nextInt(8) == 0 }.toSet()
                val opening = com.hereliesaz.geministrator.workflow.RunOpening(definition, run, undecidedFailures = undecided)
                val tick = listOf(com.hereliesaz.geministrator.workflow.RunInput.Tick(5_000L + round))
                val fresh = com.hereliesaz.geministrator.workflow.openRunMachine(opening).use { it.step(tick) to it.snapshot() }
                val before = com.hereliesaz.geministrator.workflow.RunMachineCrossings.count
                val kept = machines.open(opening).use { machine ->
                    val answer = machine.step(tick)
                    assertEquals(
                        if (round == 0) 2L else 1L, com.hereliesaz.geministrator.workflow.RunMachineCrossings.count - before,
                        "a pass over a kept machine is one crossing (seed $seed round $round)",
                    )
                    answer to machine.snapshot()
                }
                assertEquals(fresh, kept, "a kept machine and a fresh one disagree for seed $seed round $round")
                if (kept.first.persist) answered++
                // Something other than the machine writes some of the tasks.
                run = run.copy(taskRuns = run.taskRuns.mapValues { (id, now) -> if (rng.nextInt(3) == 0) taskRun(id) else now })
            }
        }
        assertTrue(answered > 200, "only $answered steps changed anything")
    }

    @Test
    fun aFailureIsRoutedByItsCodeThenByWhatTheTaskWasDoing() {
        fun route(code: String?, was: TaskRunStatus?, timedOut: Int = 0, optional: Boolean = false) = com.hereliesaz.geministrator.workflow.failureRoute(
            TaskRun(
                id = TaskRunId("r"), taskDefinitionId = TaskDefinitionId("t"), status = TaskRunStatus.Failed, assignedRoleId = null,
                blockingReason = code?.let { BlockingReason(it, "why") }, timedOutAttempts = timedOut,
            ),
            was, optional,
        )
        fun policy(reason: RetryReason) = com.hereliesaz.geministrator.workflow.FailureRoute.Policy(reason)
        val noSecondTry = com.hereliesaz.geministrator.workflow.FailureRoute.NoSecondTry
        val outputRejected = com.hereliesaz.geministrator.workflow.FailureRoute.OutputRejected

        assertEquals(policy(RetryReason.VerificationFailed), route(null, TaskRunStatus.Verifying))
        assertEquals(policy(RetryReason.PlanRejected), route(null, TaskRunStatus.Planning))
        assertEquals(policy(RetryReason.ProviderFailure), route(null, TaskRunStatus.Running))
        assertEquals(policy(RetryReason.ProviderFailure), route(null, null))
        assertEquals(noSecondTry, route(com.hereliesaz.geministrator.workflow.STEP_ALLOWANCE_EXCEEDED, TaskRunStatus.Running))
        assertEquals(noSecondTry, route(com.hereliesaz.geministrator.distributed.RELAY_LEASE_LOST, TaskRunStatus.Running))
        assertEquals(outputRejected, route(com.hereliesaz.geministrator.workflow.TASK_OUTPUT_REJECTED, TaskRunStatus.Planning))
        assertEquals(com.hereliesaz.geministrator.workflow.FailureRoute.TimedOut, route(null, TaskRunStatus.Running, timedOut = 2))
        assertEquals(policy(RetryReason.ProviderFailure), route(null, TaskRunStatus.Running, timedOut = 2, optional = true))
    }

    @Test
    fun aRunMachineReconcilesASessionWithKotlinsBlockingCodesAndTokenArithmetic() {
        val w = com.hereliesaz.geministrator.workflow.ManagedSessionStatus.Running
        val a = TaskDefinitionId("a")
        fun open(vararg tokens: Long) = run {
            val task = TaskDefinition(id = a, name = "a", objective = "a", roleId = RoleDefinitionId("role"))
            val taskRun = TaskRun(id = TaskRunId("ra"), taskDefinitionId = a, status = TaskRunStatus.Running, assignedRoleId = RoleDefinitionId("role"))
            val run = WorkflowRun(
                id = WorkflowRunId("run"), projectId = ProjectId("p"), workflowDefinitionId = WorkflowDefinitionId("wf"), objective = "o",
                status = WorkflowRunStatus.Running, taskRuns = mapOf(a to taskRun), createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
            )
            com.hereliesaz.geministrator.workflow.openRunMachine(definitionOf(listOf(task)), run, roleBudgets = mapOf("role" to tokens[0]))
        }
        fun report(verdict: com.hereliesaz.geministrator.workflow.RunVerdict, usage: Long?, status: com.hereliesaz.geministrator.workflow.ManagedSessionStatus = w) =
            com.hereliesaz.geministrator.workflow.RunInput.Reconcile(a, status, verdict, "words", usage, emptyList())
        // The codes a verdict maps to are Kotlin's own constants.
        for ((verdict, code) in listOf(
            com.hereliesaz.geministrator.workflow.RunVerdict.GateTurnedBack to com.hereliesaz.geministrator.workflow.GATE_VERDICT_BLOCKED,
            com.hereliesaz.geministrator.workflow.RunVerdict.ContractViolated to com.hereliesaz.geministrator.workflow.OUTPUT_CONTRACT_VIOLATION,
            com.hereliesaz.geministrator.workflow.RunVerdict.Rejected to com.hereliesaz.geministrator.workflow.TASK_OUTPUT_REJECTED,
        )) {
            open(1_000_000L).use { machine ->
                val answer = machine.step(listOf(report(verdict, null, com.hereliesaz.geministrator.workflow.ManagedSessionStatus.Completed)))
                assertEquals(TaskRunStatus.Failed, answer.changes.single().status)
                assertEquals(code, answer.changes.single().code)
                assertEquals("words", answer.changes.single().message)
            }
        }
        // A role that has spent its budget has its session cancelled and the task parked as a fresh attempt.
        open(100L).use { machine ->
            val answer = machine.step(listOf(report(com.hereliesaz.geministrator.workflow.RunVerdict.Pass, 150L)))
            assertEquals(com.hereliesaz.geministrator.workflow.RunEffect.CancelSession(a, 1, com.hereliesaz.geministrator.workflow.RunStopCause.RoleBudget), answer.effects.single())
            val change = answer.changes.single()
            assertEquals(TaskRunStatus.Blocked, change.status)
            assertEquals(com.hereliesaz.geministrator.workflow.ROLE_BUDGET_SPENT, change.code)
            assertEquals(2, change.attempt)
            assertEquals(1, change.heldAttempts)
            assertEquals(150L, change.tokens)
        }
    }

    @Test
    fun aRunMachineAppliesKeeperDecisionsAsTheEngineDoes() {
        // resolveEscalation never touches the gateway; any call into it is a failure.
        val unusedGateway = java.lang.reflect.Proxy.newProxyInstance(
            com.hereliesaz.geministrator.workflow.ManagedSessionGateway::class.java.classLoader,
            arrayOf(com.hereliesaz.geministrator.workflow.ManagedSessionGateway::class.java),
        ) { _, method, _ -> error("the gateway was called: ${method.name}") } as com.hereliesaz.geministrator.workflow.ManagedSessionGateway
        var applied = 0
        for (seed in 1..300) {
            val rng = Random(seed)
            val a = TaskDefinitionId("a")
            val statuses = TaskRunStatus.entries
            val status = statuses[rng.nextInt(statuses.size)]
            val task = TaskDefinition(id = a, name = "a", objective = "a", roleId = RoleDefinitionId("role"))
            val run = WorkflowRun(
                id = WorkflowRunId("run"), projectId = ProjectId("p"), workflowDefinitionId = WorkflowDefinitionId("wf"), objective = "o",
                status = WorkflowRunStatus.Running, createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
                taskRuns = mapOf(a to TaskRun(id = TaskRunId("ra"), taskDefinitionId = a, status = status, assignedRoleId = null, timedOutAttempts = rng.nextInt(3), attempt = 1 + rng.nextInt(3))),
            )
            val definition = definitionOf(listOf(task))
            // resolveEscalation(approved = true): Kotlin's engine and the machine reach the same task state, or both refuse.
            val kotlin = runCatching {
                kotlinx.coroutines.runBlocking {
                    com.hereliesaz.geministrator.workflow.WorkflowEngine(unusedGateway, emptyList())
                        .resolveEscalation(run, a, approved = true, nowEpochMillis = 5L)
                }
            }
            val machine = com.hereliesaz.geministrator.workflow.openRunMachine(definition, run)
            val rust = runCatching { machine.use { it.step(listOf(com.hereliesaz.geministrator.workflow.RunInput.Keeper(com.hereliesaz.geministrator.workflow.RunCommand.ResolveEscalation(a, true)))); it.snapshot() } }
            if (kotlin.isFailure) {
                assertTrue(rust.isFailure, "Kotlin refused a retry from $status and Rust did not (seed $seed)")
            } else {
                applied++
                assertEquals(com.hereliesaz.geministrator.workflow.runSnapshot(kotlin.getOrThrow()).substringAfter(' '), rust.getOrThrow().substringAfter(' '), "retry from $status, seed $seed")
            }
        }
        assertTrue(applied in 5..299, "only $applied retries were legal")
    }

    @Test
    fun aRunMachineLiftsASpendStopAsKotlinsLiftDoes() {
        var lifted = 0
        for (seed in 1..300) {
            val rng = Random(seed)
            val ids = (0 until 2 + rng.nextInt(4)).map { TaskDefinitionId("t$it") }
            val tasks = ids.map { TaskDefinition(id = it, name = it.value, objective = it.value, roleId = RoleDefinitionId("role")) }
            // A parked task goes back to the state it was stopped in; a Blocked one would be settled by the machine as well.
            val statuses = listOf(TaskRunStatus.Ready, TaskRunStatus.Running, TaskRunStatus.Completed, TaskRunStatus.AwaitingApproval)
            val taskRuns = ids.associateWith { id ->
                TaskRun(id = TaskRunId("r${id.value}"), taskDefinitionId = id, status = statuses[rng.nextInt(statuses.size)], assignedRoleId = null)
            }
            val run = WorkflowRun(
                id = WorkflowRunId("run"), projectId = ProjectId("p"), workflowDefinitionId = WorkflowDefinitionId("wf"), objective = "o",
                status = WorkflowRunStatus.Running, createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L, taskRuns = taskRuns,
            )
            val cancelled = ids.filter { taskRuns.getValue(it).status == TaskRunStatus.Running && rng.nextBoolean() }.toSet()
            val stopped = com.hereliesaz.geministrator.workflow.pauseRunForSpendCap(run, com.hereliesaz.geministrator.workflow.SpendCapTrip(com.hereliesaz.geministrator.domain.SpendCapKind.RunCost, 1.0, 2.0), cancelled, 5L)
            val expected = com.hereliesaz.geministrator.workflow.liftSpendPause(stopped, 9L)
            val restores = stopped.spendPause!!.taskSnapshots.map {
                com.hereliesaz.geministrator.workflow.RunRestoreTask(it.taskDefinitionId, it.status, it.blockingReason?.code.orEmpty(), it.blockingReason?.message.orEmpty(), it.resumeAsRetry)
            }
            com.hereliesaz.geministrator.workflow.openRunMachine(definitionOf(tasks), stopped, spendStopped = true).use { machine ->
                // The command with no pass: Kotlin's lift neither starts clocks nor dispatches, which the passes would.
                machine.step(listOf(com.hereliesaz.geministrator.workflow.RunInput.Keeper(com.hereliesaz.geministrator.workflow.RunCommand.LiftSpend(restores))), 0)
                assertEquals(com.hereliesaz.geministrator.workflow.runSnapshot(expected).substringAfter(' '), machine.snapshot().substringAfter(' '), "seed $seed")
            }
            lifted++
        }
        assertEquals(300, lifted)
    }

    @Test
    fun aRunMachineRewindsTheChosenTasksAsTheCoordinatorDoes() {
        val a = TaskDefinitionId("a")
        val b = TaskDefinitionId("b")
        val c = TaskDefinitionId("c")
        val role = RoleDefinitionId("role")
        val tasks = listOf(
            TaskDefinition(id = a, name = "a", objective = "a", roleId = role),
            TaskDefinition(id = b, name = "b", objective = "b", roleId = role, dependsOn = setOf(a)),
            TaskDefinition(id = c, name = "c", objective = "c", roleId = role, dependsOn = setOf(b)),
        )
        val definition = definitionOf(tasks)
        for (seed in 1..200) {
            val rng = Random(seed)
            fun status(options: List<TaskRunStatus>) = options[rng.nextInt(options.size)]
            val taskRuns = mapOf(
                a to TaskRun(id = TaskRunId("ra"), taskDefinitionId = a, status = TaskRunStatus.Completed, assignedRoleId = role, attempt = 1 + rng.nextInt(2)),
                b to TaskRun(id = TaskRunId("rb"), taskDefinitionId = b, status = status(listOf(TaskRunStatus.Running, TaskRunStatus.Failed, TaskRunStatus.Completed, TaskRunStatus.Escalated)), assignedRoleId = role, attempt = 1 + rng.nextInt(3)),
                c to TaskRun(id = TaskRunId("rc"), taskDefinitionId = c, status = status(listOf(TaskRunStatus.Blocked, TaskRunStatus.Created, TaskRunStatus.Cancelled)), assignedRoleId = role, attempt = 1),
            )
            val run = WorkflowRun(
                id = WorkflowRunId("run"), projectId = ProjectId("p"), workflowDefinitionId = WorkflowDefinitionId("wf"), objective = "o",
                status = WorkflowRunStatus.Running, createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L, taskRuns = taskRuns,
            )
            // The coordinator's rewind, without its sessions and gates.
            val rewound = com.hereliesaz.geministrator.workflow.TaskRerunPlanner.rerunSet(definition, setOf(b)).filter { run.taskRuns[it]?.status != TaskRunStatus.Created }.toSet()
            val fresh = WorkflowRunFactory.create(
                definition = definition, workflowRunId = run.id, projectId = run.projectId, objective = run.objective, nowEpochMillis = 5L,
                taskRunIdFactory = { id -> TaskRunId("${run.id.value}-${id.value}-r${(run.taskRuns[id]?.attempt ?: 0) + 1}") },
            )
            val reset = rewound.associateWith { id ->
                val prior = run.taskRuns.getValue(id)
                fresh.taskRuns.getValue(id).copy(attempt = prior.attempt + 1, usage = prior.usage)
            }
            val expected = WorkflowRunFactory.refreshReadiness(
                definition, run.copy(taskRuns = run.taskRuns + reset, status = WorkflowRunStatus.Running), 5L,
            )
            val inputs = rewound.map { id ->
                val f = fresh.taskRuns.getValue(id)
                com.hereliesaz.geministrator.workflow.RunFreshTask(id, f.status, f.blockingReason?.code.orEmpty(), f.blockingReason?.message.orEmpty(), f.assignedRoleId?.value.orEmpty(), 0L)
            }
            com.hereliesaz.geministrator.workflow.openRunMachine(definition, run).use { machine ->
                machine.step(listOf(com.hereliesaz.geministrator.workflow.RunInput.Tick(5L), com.hereliesaz.geministrator.workflow.RunInput.Keeper(com.hereliesaz.geministrator.workflow.RunCommand.Rewind(inputs))))
                assertEquals(com.hereliesaz.geministrator.workflow.runSnapshot(expected).substringAfter(' '), machine.snapshot().substringAfter(' '), "seed $seed")
            }
        }
    }

    @Test
    fun aRunMachineAsksAboutAsManyReadyTasksAsTheConcurrencyPolicyHasSlotsFor() {
        var asked = 0
        for (seed in 1..300) {
            val rng = Random(seed)
            val limit = 1 + rng.nextInt(4)
            val n = 2 + rng.nextInt(6)
            val tasks = (0 until n).map { i ->
                TaskDefinition(
                    id = TaskDefinitionId("t$i"), name = "task $i", objective = "do $i", roleId = RoleDefinitionId("role"),
                    executor = if (rng.nextInt(5) == 0) TaskExecutor.HumanApproval() else TaskExecutor.RoleAgent(RoleDefinitionId("role")),
                )
            }
            val taskRuns = tasks.associate { task ->
                val status = listOf(TaskRunStatus.Ready, TaskRunStatus.Ready, TaskRunStatus.Running, TaskRunStatus.Completed)[rng.nextInt(4)]
                task.id to TaskRun(id = TaskRunId("r${task.id.value}"), taskDefinitionId = task.id, status = status, assignedRoleId = RoleDefinitionId("role"))
            }
            val run = WorkflowRun(
                id = WorkflowRunId("run"), projectId = ProjectId("p"), workflowDefinitionId = WorkflowDefinitionId("wf"), objective = "o",
                status = WorkflowRunStatus.Running, taskRuns = taskRuns, createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
            )
            val definition = definitionOf(tasks).copy(concurrencyPolicy = com.hereliesaz.geministrator.domain.ConcurrencyPolicy(maxConcurrentTasks = limit))
            val active = taskRuns.values.count { it.status == TaskRunStatus.Running }
            com.hereliesaz.geministrator.workflow.openRunMachine(definition, run).use { machine ->
                val answer = machine.step(listOf(com.hereliesaz.geministrator.workflow.RunInput.Tick(1_000L)))
                val prepares = answer.effects.count { it is com.hereliesaz.geministrator.workflow.RunEffect.Prepare }
                assertTrue(prepares <= maxOf(0, limit - active), "asked about $prepares tasks with $limit slots and $active active (seed $seed)")
                asked += prepares
                // A human-approval task waits for a person at once, as dispatchReadyTasks does.
                for (change in answer.changes) {
                    if (change.status == TaskRunStatus.AwaitingApproval) {
                        assertTrue(tasks.first { it.id == change.taskId }.executor is TaskExecutor.HumanApproval, "seed $seed")
                    }
                }
            }
            val paused = com.hereliesaz.geministrator.workflow.openRunMachine(definition, run, paused = true)
            paused.use { assertTrue(it.step(listOf(com.hereliesaz.geministrator.workflow.RunInput.Tick(1_000L))).effects.none { e -> e is com.hereliesaz.geministrator.workflow.RunEffect.Prepare }, "a paused hive asked about a task (seed $seed)") }
        }
        assertTrue(asked > 100, "only $asked tasks were asked about")
    }

    @Test
    fun aRunMachineAsksAboutTheNextReadyTaskWhenItRefusesOneAtPrepared() {
        val role = RoleDefinitionId("role")
        val ids = listOf("a", "b", "c").map(::TaskDefinitionId)
        val tasks = ids.map { TaskDefinition(id = it, name = it.value, objective = "do", roleId = role, executor = TaskExecutor.RoleAgent(role)) }
        val run = WorkflowRun(
            id = WorkflowRunId("run"), projectId = ProjectId("p"), workflowDefinitionId = WorkflowDefinitionId("wf"), objective = "o",
            status = WorkflowRunStatus.Running, createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
            taskRuns = ids.associateWith { TaskRun(id = TaskRunId("r${it.value}"), taskDefinitionId = it, status = TaskRunStatus.Ready, assignedRoleId = role) },
        )
        val definition = definitionOf(tasks).copy(
            concurrencyPolicy = com.hereliesaz.geministrator.domain.ConcurrencyPolicy(
                maxConcurrentTasks = 2,
                perProviderLimits = mapOf(com.hereliesaz.geministrator.domain.AgentProviderId("one") to 1),
            ),
        )
        com.hereliesaz.geministrator.workflow.openRunMachine(definition, run).use { machine ->
            fun prepared(id: TaskDefinitionId) = com.hereliesaz.geministrator.workflow.RunInput.Prepared(id, "one", 1L, false)
            val first = machine.step(listOf(com.hereliesaz.geministrator.workflow.RunInput.Tick(1L)))
            assertEquals(listOf("a", "b"), first.effects.filterIsInstance<com.hereliesaz.geministrator.workflow.RunEffect.Prepare>().map { it.taskId.value })
            // b is refused by the provider's limit: the slot goes to c, not to b again.
            val second = machine.step(listOf(prepared(ids[0]), prepared(ids[1])))
            assertEquals(listOf("c"), second.effects.filterIsInstance<com.hereliesaz.geministrator.workflow.RunEffect.Prepare>().map { it.taskId.value })
            val third = machine.step(listOf(prepared(ids[2])))
            assertTrue(third.effects.none { it is com.hereliesaz.geministrator.workflow.RunEffect.Prepare })
        }
    }

    @Test
    fun aRunMachineEscalatesAnEffectfulStepWhoseOutcomeIsUnknownInsteadOfDispatchingItAgain() {
        val a = TaskDefinitionId("a")
        val task = TaskDefinition(id = a, name = "deploy", objective = "deploy", roleId = null, executor = TaskExecutor.Deployment("prod"))
        val run = WorkflowRun(
            id = WorkflowRunId("run"), projectId = ProjectId("p"), workflowDefinitionId = WorkflowDefinitionId("wf"), objective = "o",
            status = WorkflowRunStatus.Running, createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
            taskRuns = mapOf(a to TaskRun(id = TaskRunId("ra"), taskDefinitionId = a, status = TaskRunStatus.Running, assignedRoleId = null)),
        )
        val definition = definitionOf(listOf(task))
        com.hereliesaz.geministrator.workflow.openRunMachine(definition, run, unavailableExecutors = setOf(a)).use { machine ->
            val answer = machine.step(listOf(com.hereliesaz.geministrator.workflow.RunInput.Tick(1L)))
            if (task.isEffectfulStep()) {
                assertEquals(TaskRunStatus.Escalated, answer.changes.single().status)
                assertEquals(WorkflowRunFactory.OUTCOME_UNCERTAIN, answer.changes.single().code)
            } else {
                assertEquals(TaskRunStatus.Blocked, answer.changes.single().status)
                assertEquals(WorkflowRunFactory.EXECUTOR_INTEGRATION_UNAVAILABLE, answer.changes.single().code)
            }
        }
    }

    @Test
    fun aRunMachineStepsATaskClockAndDecidesItsDeadlineAsKotlinsReducerDoes() {
        var hardStops = 0
        var softs = 0
        for (seed in 1..300) {
            val rng = Random(seed)
            val a = TaskDefinitionId("a")
            val minutes = 1 + rng.nextInt(10)
            val task = TaskDefinition(id = a, name = "a", objective = "a", roleId = RoleDefinitionId("role"), timeLimit = com.hereliesaz.geministrator.domain.TimeLimit.Minutes(minutes))
            val taskRun = TaskRun(id = TaskRunId("ra"), taskDefinitionId = a, status = TaskRunStatus.Running, assignedRoleId = null, attempt = 1)
            val run = WorkflowRun(
                id = WorkflowRunId("run"), projectId = ProjectId("p"), workflowDefinitionId = WorkflowDefinitionId("wf"), objective = "o",
                status = WorkflowRunStatus.Running, taskRuns = mapOf(a to taskRun), createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
            )
            val definition = definitionOf(listOf(task))
            // Kotlin's reducer, stepped once a minute from the same start, is the oracle for when the machine stops the creature.
            var kotlinRun = run
            val machine = com.hereliesaz.geministrator.workflow.openRunMachine(definition, run)
            machine.use {
                var now = 10_000L
                var stoppedAt: Long? = null
                var machineStoppedAt: Long? = null
                for (minute in 0..(3 * minutes + 6)) {
                    now = 10_000L + minute * 60_000L
                    val reduction = com.hereliesaz.geministrator.workflow.DeadlineReducer.reduce(
                        definition, kotlinRun, now, progressAt = { null },
                        autoFor = { _, _ -> com.hereliesaz.geministrator.workflow.Allowance.None },
                    )
                    kotlinRun = reduction.run
                    if (reduction.softened.isNotEmpty()) softs++
                    if (reduction.hardStops.isNotEmpty() && stoppedAt == null) stoppedAt = now
                    val answer = it.step(listOf(com.hereliesaz.geministrator.workflow.RunInput.Tick(now)))
                    if (answer.changes.any { c -> c.status == TaskRunStatus.Failed } && machineStoppedAt == null) machineStoppedAt = now
                }
                assertEquals(stoppedAt, machineStoppedAt, "the creature was stopped at different times (seed $seed, $minutes minutes)")
                if (stoppedAt != null) hardStops++
            }
        }
        assertTrue(hardStops > 100 && softs > 100, "hard stops $hardStops, soft marks $softs")
    }

    @Test
    fun theNativeChainFoldAgreesWithTheLinksTheStoreAppends() {
        var longest = 0
        for (seed in 1..400) {
            val rng = Random(seed)
            val payloads = List(if (seed < 10) seed % 4 else rng.nextInt(0, 9)) {
                buildString {
                    repeat(if (rng.nextInt(6) == 0) 0 else if (rng.nextInt(5) == 0) rng.nextInt(40, 240) else rng.nextInt(1, 41)) {
                        val codePoint = when (rng.nextInt(5)) {
                            0 -> rng.nextInt(0x20, 0x7f)
                            1 -> "{}[]\":,\n"[rng.nextInt(8)].code
                            2 -> rng.nextInt(0xA0, 0x20A0)
                            3 -> rng.nextInt(0x4E00, 0x9E00)
                            else -> rng.nextInt(0x1F300, 0x1F600) // a surrogate pair
                        }
                        appendCodePoint(codePoint)
                    }
                }
            }
            // The store links each event in Kotlin as it is written (`EventChain.next`) and checks the whole chain with the native fold.
            val appended = ChainTip(payloads.size, payloads.fold(EventChain.GENESIS) { tip, payload -> EventChain.next(tip, payload) })
            assertEquals(appended, EventChain.fold(payloads), "Rust and Kotlin disagree for seed $seed")
            longest = maxOf(longest, payloads.maxOfOrNull { it.length } ?: 0)
        }
        assertTrue(longest > 128, "no payload spanned more than two SHA-256 blocks ($longest chars)")
    }

    // ---------------------------------------------------------------------------------------------------------------------------------
    // The native procedure store and one call per workflow observer event.
    // ---------------------------------------------------------------------------------------------------------------------------------

    private fun procedureReceipt(workflow: String, run: String, at: Long) = ProcedureTrace(
        workflowId = workflow, projectId = "project", taskRunId = "tr-$run", taskDefinitionId = "build", attempt = 1,
        phase = ProcedureTracePhase.Reconcile, executorKind = "GitHubAction", outcome = ProcedureTraceOutcome.Completed,
        recordedAtEpochMillis = at, operation = "github-action:ci.yml",
    )

    private fun procedureDefinition(workflow: String, version: Int) = ProcedureDefinition(
        ref = ProcedureReference(workflow, "android.verify-build", version),
        kind = ProcedureKind.Reflex,
        summary = "Verify an Android build",
        contentDigest = "sha256:" + "a".repeat(64),
        sourceEpisodeIds = setOf(MemoryEpisodeId("episode-1")),
        parameters = listOf(ProcedureParameter("module", ProcedureParameterType.Identifier)),
        steps = listOf(ProcedureStep("build", "TestRunner", "gradle-test", ProcedureSideEffect.ReadOnly, mapOf("module" to "module"))),
        verificationChecks = listOf("test-exit-zero"),
        createdAtEpochMillis = 42,
    )

    /** Folded by the native store, a habit is what every receipt makes it, and Kotlin reads the folded receipt back whole. */
    @Test
    fun aFoldedBankFormsTheHabitEveryReceiptForms() = runBlocking {
        NativeCore.require()
        val file = java.io.File.createTempFile("aive-native-folds", ".db").apply { delete(); deleteOnExit() }
        val native = assertNotNull(openNativeProcedureStore("root", file.absolutePath))
        val receipts = (1..40).map { procedureReceipt("root", "$it", it * 10L) }
        receipts.forEach { assertTrue(native.addMissing(ProcedureMutation(tracesToAdd = listOf(it)))) }
        val held = native.tracesFor("github-action:ci.yml")
        assertTrue(held.size < receipts.size)
        assertEquals(receipts.size, held.sumOf { it.uses })
        assertEquals(formHabitsNatively(receipts), formHabitsNatively(held))
        receipts.forEach { assertFalse(native.addMissing(ProcedureMutation(tracesToAdd = listOf(it))), "a folded run was counted again") }
    }

    /**
     * The Rust-owned procedure bank in a file of its own, against [InMemoryProcedureStore] (the oracle: the SQL store runs the same
     * invariants): the same commits give the same snapshots, the same refusals are refused, and a revision conflict is `false`.
     */
    @Test
    fun theNativeProcedureStoreKeepsWhatTheKotlinStoreKeeps() = runBlocking {
        NativeCore.require()
        val file = java.io.File.createTempFile("aive-native-procedures", ".db").apply { delete(); deleteOnExit() }
        val native = assertNotNull(openNativeProcedureStore("root", file.absolutePath))
        val oracle = InMemoryProcedureStore("root")
        val definition = procedureDefinition("root", 1)
        val first = ProcedureMutation(definitionsToAdd = listOf(definition), tracesToAdd = listOf(procedureReceipt("root", "a", 10)))
        val second = ProcedureMutation(tracesToAdd = listOf(procedureReceipt("root", "b", 20)))
        assertTrue(oracle.commit(0, first))
        assertTrue(native.commit(0, first))
        assertEquals(false, native.commit(0, second), "a stale revision is a conflict, not an error")
        assertTrue(oracle.commit(1, second))
        assertTrue(native.commit(1, second))
        assertEquals(oracle.read(), native.read())
        assertEquals(oracle.traceOperations(), native.traceOperations())
        assertEquals(oracle.tracesFor("github-action:ci.yml"), native.tracesFor("github-action:ci.yml"))
        assertTrue(native.tracesFor("nothing").isEmpty())
        // What the oracle refuses, the native store refuses, and neither changes.
        val refused = listOf(
            ProcedureMutation(definitionsToAdd = listOf(procedureDefinition("other", 1))),
            ProcedureMutation(definitionsToAdd = listOf(definition)),
            ProcedureMutation(tracesToAdd = listOf(procedureReceipt("root", "a", 10))),
            ProcedureMutation(),
        )
        for (bad in refused) {
            assertFailsWith<IllegalArgumentException> { oracle.commit(2, bad) }
            assertFailsWith<IllegalArgumentException> { native.commit(2, bad) }
        }
        assertEquals(oracle.read(), native.read())
        // What it holds is skipped and the rest added, with no revision to name; a source is found by its digest.
        val source = ProcedureArtifact.fromSource("root", "echo done")
        val more = ProcedureMutation(tracesToAdd = listOf(procedureReceipt("root", "b", 20), procedureReceipt("root", "c", 30)), artifactsToAdd = listOf(source))
        for (store in listOf(oracle, native)) {
            assertTrue(store.addMissing(more))
            assertFalse(store.addMissing(more), "nothing was left to add")
            assertFailsWith<IllegalArgumentException> { store.addMissing(ProcedureMutation(tracesToAdd = listOf(procedureReceipt("other", "a", 1)))) }
            assertEquals(source, store.artifact(source.digest))
            assertEquals(null, store.artifact("sha256:" + "0".repeat(64)))
        }
        assertEquals(oracle.read(), native.read())
        // A file: reopened, it is what was committed.
        assertEquals(oracle.read(), assertNotNull(openNativeProcedureStore("root", file.absolutePath)).read())
    }

    /** Two batches add the same records: the same sections, memories and links (order aside), floats within 1e-6. */
    private fun assertBatchesAgree(label: String, kotlin: MemoryMutationBatch, rust: MemoryMutationBatch) {
        assertEquals(kotlin.sectionsToAdd.sortedBy { it.id.value }, rust.sectionsToAdd.sortedBy { it.id.value }, "$label: sections")
        val kn = kotlin.nodesToAdd.sortedBy { it.id.value }
        val rn = rust.nodesToAdd.sortedBy { it.id.value }
        assertEquals(kn.map { it.copy(salience = 0f, confidence = 0f) }, rn.map { it.copy(salience = 0f, confidence = 0f) }, "$label: memories")
        kn.zip(rn).forEach { (k, r) ->
            assertEquals(k.salience, r.salience, 1e-6f, "$label: salience of ${k.id.value}")
            assertEquals(k.confidence, r.confidence, 1e-6f, "$label: confidence of ${k.id.value}")
        }
        val ke = kotlin.edgesToAdd.sortedBy { it.id.value }
        val re = rust.edgesToAdd.sortedBy { it.id.value }
        assertEquals(ke.map { it.copy(weight = 0f) }, re.map { it.copy(weight = 0f) }, "$label: links")
        ke.zip(re).forEach { (k, r) -> assertEquals(k.weight, r.weight, 1e-6f, "$label: weight of ${k.id.value}") }
    }

    private fun workItem(id: String, kind: String, text: String, extra: Map<String, String> = emptyMap()) = MemoryWorkItem(
        id = id,
        kind = kind,
        text = text,
        metadata = mapOf("salience" to "0.5", "confidence" to "1.0", "sourceEpisodeIds" to "e1", "sourceSectionIds" to "") + extra,
    )

    private fun workPacket(stage: MemoryConsolidationStage, items: List<MemoryWorkItem>) = MemoryWorkPacket(
        queueId = MemoryQueueId("q"),
        episodeId = MemoryEpisodeId("e1"),
        stage = stage,
        packetKey = "k",
        items = items,
        instruction = "",
    )

    /**
     * The deterministic clerks over the same packets: [consolidateClerkNatively] against `ProgrammaticMemoryClerks`. The taggers and the
     * salience filter are left out: Kotlin's read the language resources when they load and Rust's run without them.
     */
    @Test
    fun theNativeClerksWriteWhatTheKotlinClerksWrite() = runBlocking {
        NativeCore.require()
        MemoryLanguage.load()
        val now = 9L
        val texts = listOf(
            "Gradle builds are slow because the daemon restarts on every change to the build script. Keeper preferences are stored per project.",
            "The Gradle daemon keeps compiled classes warm so a second build is faster. Compile times fall when the build cache is shared.",
        )
        val cases = listOf(
            MemoryMicroAgentRole.Sectioner to workPacket(
                MemoryConsolidationStage.Sectioning,
                texts.mapIndexed { i, t -> workItem("e1:chunk:$i", "source:Message", t, mapOf("ordinal" to "$i", "label" to "user")) },
            ),
            MemoryMicroAgentRole.PhraseSynthesizer to workPacket(
                MemoryConsolidationStage.Phrases,
                texts.mapIndexed { i, t -> workItem("ctx-$i", "node:Context", t) },
            ),
            MemoryMicroAgentRole.SummarySynthesizer to workPacket(
                MemoryConsolidationStage.Summaries,
                texts.mapIndexed { i, t -> workItem("ctx-$i", "node:Context", t) },
            ),
            MemoryMicroAgentRole.CategoryClassifier to workPacket(
                MemoryConsolidationStage.Categories,
                texts.mapIndexed { i, t -> workItem("sum-$i", "node:Summary", t) },
            ),
        )
        var written = 0
        for ((role, packet) in cases) {
            val kotlin = ProgrammaticMemoryClerks.forRole(role) { now }.process(packet)
            val rust = assertNotNull(consolidateClerkNatively(role, packet, now))
            assertBatchesAgree("clerk $role", kotlin, rust)
            written += kotlin.size
        }
        assertTrue(written >= 6, "the clerks wrote only $written records between them")
    }

    private fun contrastBank(file: java.io.File) = runBlocking {
        val store = desktopMemoryBank(file)
        val episodes = listOf(
            MemoryEpisode(MemoryEpisodeId("e1"), "s", projectId = "p", userPrompt = "p", chunks = emptyList(), createdAtEpochMillis = 100),
            MemoryEpisode(MemoryEpisodeId("e2"), "s", projectId = "p", userPrompt = "p", chunks = emptyList(), createdAtEpochMillis = 200),
        )
        fun context(id: String, text: String, episode: String, at: Long) = MemoryNode(
            id = MemoryNodeId(id), kind = MemoryNodeKind.Context, text = text, sourceEpisodeIds = setOf(MemoryEpisodeId(episode)), createdAtEpochMillis = at,
        )
        val remarks = listOf("alpha", "bravo", "charlie", "delta", "echo", "foxtrot", "golf", "hotel", "india")
        val nodes = listOf(
            context("c1", "The service port is 8080 on the staging server.", "e1", 10),
            context("c2", "The service port is 9090 on the staging server.", "e2", 11),
        ) + remarks.mapIndexed { i, r ->
            context("c${i + 3}", "Nightly builds run on the shared runner after midnight, remark $r.", if (i % 2 == 0) "e1" else "e2", 20L + i)
        }
        fun similar(id: String, a: String, b: String, at: Long) = MemoryEdge(MemoryEdgeId(id), MemoryNodeId(a), MemoryNodeId(b), MemoryRelationKind.SimilarTo, 0.9f, at)
        val edges = (3..10).map { similar("s$it", "c$it", "c${it + 1}", 30L + it) } + similar("s3-5", "c3", "c5", 50)
        assertTrue(store.commit(0, MemoryStoreMutation(episodesToAdd = episodes, nodesToAdd = nodes, edgesToAdd = edges)))
        store
    }

    /** The contrast step over a bank file Kotlin wrote (the Java golden `jvm_contrast_parity.rs` froze the Kotlin step it replaced). */
    @Test
    fun theNativeContrastPassReadsABankKotlinWrote() = runBlocking {
        NativeCore.require()
        val file = java.io.File.createTempFile("aive-native-consolidate", ".db").apply { delete(); deleteOnExit() }
        val store = contrastBank(file)
        val path = file.absolutePath

        // Contrast and variants: Rust's alone (the Java golden `jvm_variant_parity.rs` froze the Kotlin step it replaced).
        val rustContrast = assertNotNull(consolidateContrastNatively(path, MemoryEpisodeId("e2"), 500))
        assertTrue(rustContrast.nodesToAdd.isNotEmpty(), "the two ports should contrast")
        assertFailsWith<NativeCoreUnavailable> { consolidateContrastNatively(java.io.File(file.parentFile, "no-such-bank.db").absolutePath, MemoryEpisodeId("e1"), 1) }
        store.close()
    }

    // ---------------------------------------------------------------------------------------------------------------------------------
    // Slice 6, second step: habit formation, sequences and the offer.
    // ---------------------------------------------------------------------------------------------------------------------------------

    private fun habitReceipt(
        run: String,
        at: Long,
        operation: String = "github-action:ci.yml",
        phase: ProcedureTracePhase = ProcedureTracePhase.Reconcile,
        outcome: ProcedureTraceOutcome = ProcedureTraceOutcome.Completed,
        verification: ProcedureTraceVerification = ProcedureTraceVerification.Unknown,
        executorKind: String = "GitHubAction",
        slots: List<ProcedureTraceSlot> = emptyList(),
        environment: String? = null,
        taskRun: String = "tr-$run",
    ) = ProcedureTrace(
        workflowId = run, projectId = "project", taskRunId = taskRun, taskDefinitionId = "build", attempt = 1,
        phase = phase, executorKind = executorKind, outcome = outcome, recordedAtEpochMillis = at, operation = operation,
        slots = slots, verification = verification, environment = environment,
    )

    private fun judgement(run: String, at: Long, verdict: ProcedureTraceVerification, executorKind: String = "GitHubAction") =
        habitReceipt(run, at, phase = ProcedureTracePhase.Verification, verification = verdict, executorKind = executorKind)

    /**
     * A history that exercises most of what formation counts: slots that vary, a failure, a flag of each writer, a reviewer approving
     * and then turning a use back (a decline), the keeper declining the approval task, more uses after it, a deliberation, an
     * override, and a second repository.
     */
    private fun habitHistory(): List<ProcedureTrace> {
        val ci = "github-action:ci.yml"
        val traces = mutableListOf<ProcedureTrace>()
        for ((i, branch) in listOf("main", "main", "dev", "main", "release").withIndex()) {
            val run = "r$i"
            traces += habitReceipt(
                run, 10L * (i + 1),
                outcome = if (i == 2) ProcedureTraceOutcome.Failed else ProcedureTraceOutcome.Completed,
                slots = listOf(ProcedureTraceSlot("branch", ProcedureParameterType.Identifier, branch)),
                environment = if (i == 4) "acme/other" else "acme/app",
            )
        }
        traces += judgement("r0", 100, ProcedureTraceVerification.Verified)
        traces += judgement("r1", 101, ProcedureTraceVerification.Verified)
        traces += judgement("r3", 102, ProcedureTraceVerification.Rejected)
        traces += judgement("gate", 103, ProcedureTraceVerification.Rejected, executorKind = HabitFormation.KEEPER_DECLINE_KIND)
        traces += habitReceipt("r5", 110, slots = listOf(ProcedureTraceSlot("branch", ProcedureParameterType.Identifier, "main")))
        traces += judgement("r5", 111, ProcedureTraceVerification.Verified)
        for (source in ProcedureFlagSource.entries) {
            traces += ProcedureTrace(
                workflowId = "flag-${source.name}", projectId = "project", taskRunId = "flag-tr-${source.name}", taskDefinitionId = "habit-flag", attempt = 0,
                phase = ProcedureTracePhase.Flag, executorKind = "Flag", outcome = ProcedureTraceOutcome.Running, recordedAtEpochMillis = 120L + source.ordinal,
                operation = ci, flag = ProcedureTraceFlag(source, "keeper", "Watch the ${source.name} branch"),
            )
        }
        traces += ProcedureTrace(
            workflowId = "w-d", projectId = "project", taskRunId = "deliberation", taskDefinitionId = "habit-deliberation", attempt = 0,
            phase = ProcedureTracePhase.Deliberation, executorKind = "Deliberation", outcome = ProcedureTraceOutcome.Running, recordedAtEpochMillis = 130,
            operation = "github-action:deploy.yml",
            deliberation = ProcedureTraceDeliberation(
                ProcedureDeliberationOutcome.Overrides, "keeper", "It deploys to the wrong stage.", "Use the staged deploy", ci,
            ),
        )
        for ((i, run) in listOf("d0", "d1", "d2").withIndex()) {
            traces += habitReceipt(run, 140L + i, operation = "github-action:deploy.yml")
        }
        // Two steps done in the same order in three runs: a sequence.
        for ((i, run) in listOf("s0", "s1", "s2").withIndex()) {
            traces += habitReceipt(run, 200L + 10 * i, operation = "github-action:lint.yml", taskRun = "$run-a")
            traces += habitReceipt(run, 201L + 10 * i, operation = "github-action:package.yml", taskRun = "$run-b")
        }
        return traces
    }

    /** Rust forms habits and sequences from the receipts, at the default thresholds and at others (the Java goldens pin the exact values). */
    @Test
    fun theNativeFormationFormsHabitsAndSequences() {
        NativeCore.require()
        val traces = habitHistory()
        for (settings in listOf(HabitSettings(), HabitSettings(offerAtUses = 2), HabitSettings(1))) {
            val habits = assertNotNull(formHabitsNatively(traces, settings))
            assertTrue(habits.size >= 3, "the history should form several habits, got ${habits.size}")
            assertTrue(assertNotNull(formSequencesNatively(traces, settings)).isNotEmpty(), "sequences at $settings")
        }
        assertEquals(emptyList(), assertNotNull(formHabitsNatively(emptyList())))
        assertFailsWith<IllegalArgumentException> { HabitSettings(0) }
    }

    /**
     * A decline restarts the count and never disqualifies for good: after a reviewer turns a use back, the earlier approvals are history,
     * the verified count is zero, and approvals after it count again. The counts are Rust's.
     */
    @Test
    fun aDeclineRestartsTheCountNatively() {
        NativeCore.require()
        val ci = "github-action:ci.yml"
        val traces = mutableListOf<ProcedureTrace>()
        for (i in 1..3) traces += habitReceipt("u$i", 10L * i)
        traces += judgement("u1", 40, ProcedureTraceVerification.Verified)
        traces += judgement("u2", 41, ProcedureTraceVerification.Verified)
        fun check(label: String): FormedHabit {
            return assertNotNull(formHabitsNatively(traces), label).single { it.operation == ci }
        }
        assertEquals(2, check("approved").verifiedUses)
        traces += judgement("u3", 50, ProcedureTraceVerification.Rejected)
        val declined = check("declined")
        assertEquals(0, declined.verifiedUses)
        assertEquals(2, declined.verifiedUsesBeforeDecline)
        assertEquals(50L, declined.lastDeclineAtEpochMillis)
        assertTrue(declined.offered, "a decline never disqualifies for good")
        traces += habitReceipt("u4", 60)
        traces += judgement("u4", 61, ProcedureTraceVerification.Verified)
        assertEquals(1, check("approved again").verifiedUses)
        // The keeper declining the habit's approval task is a decline too.
        traces += judgement("gate", 70, ProcedureTraceVerification.Rejected, executorKind = HabitFormation.KEEPER_DECLINE_KIND)
        val keeper = check("keeper declined")
        assertEquals(0, keeper.verifiedUses)
        assertEquals(1, keeper.keeperDeclines)
    }

    /** The offer text and each habit's description come from Rust, for tasks that match, do not match, and match a sequence. */
    @Test
    fun theNativeOfferWritesTheOfferAndTheDescriptions() {
        NativeCore.require()
        val traces = habitHistory()
        val now = 10_000L
        var offered = 0
        for (objective in listOf("run the ci checks", "deploy to production", "lint and package it", "paint a fence", "")) {
            if (assertNotNull(habitOfferTextNatively(traces, objective, now)).text != null) offered++
        }
        assertTrue(offered >= 2, "only $offered objectives were offered anything")
        for (unrelated in listOf("paint a fence", "")) assertEquals(null, assertNotNull(habitOfferTextNatively(traces, unrelated, now)).text)
        assertEquals(assertNotNull(formHabitsNatively(traces)).size, assertNotNull(describeHabitsNatively(traces, now)).size)
        // A bad threshold is what Kotlin's HabitSettings refuses: an invalid argument, not an unavailable core.
        assertFailsWith<IllegalArgumentException> { HabitSettings(0) }
    }

    // ---------------------------------------------------------------------------------------------------------------------------------
    // Slice 6, third step: replay templates, the ledger's edits, the planner and ledger-driven eligibility.
    // ---------------------------------------------------------------------------------------------------------------------------------

    private fun replayRun(n: Int, issue: String, at: Long = 1000L + n) = ReplaySourceRun(
        workflowRunId = "w$n", taskRunId = "t$n", attempt = 1, roleId = "writer",
        inputs = ReplayInputs(
            objective = "Summarize ticket $issue for the weekly report",
            context = listOf(ReplayContextItem("ticket", "id: $issue")),
        ),
        artifactKind = "text",
        output = "Weekly report entry.\nTicket $issue was triaged by the on-call engineer, the fix was reviewed, and the customer was told on the " +
            "same day what had changed and what to watch for next week.\nThanks for reading.",
        promptTokens = 100, outputTokens = 60, atEpochMillis = at,
    )

    private val replayTickets = listOf(1 to "AB-1", 2 to "CD-22", 3 to "EF-333")

    /** Rust makes a template from the runs of one class and refuses too few or too little in common. */
    @Test
    fun theNativeGeneralizerMakesATemplateOrRefuses() {
        NativeCore.require()
        val runs = replayTickets.map { (n, issue) -> replayRun(n, issue) }
        assertTrue(generalizeReplayNatively(runs, 3, 0.4) is ReplayGeneralization.Made, "the runs should make a template")
        assertEquals(ReplayRejectionReason.TooFewRuns, assertIs<ReplayGeneralization.Rejected>(generalizeReplayNatively(runs.take(2), 3, 0.4)).reason)
        // The three outputs differ only in the ticket id, so about 97% of each is common: the bar has to be above that.
        assertEquals(ReplayRejectionReason.SkeletonTooSmall, assertIs<ReplayGeneralization.Rejected>(generalizeReplayNatively(runs, 3, 0.99)).reason)
    }

    /**
     * The edits of the native ledger call at every step: sources and the habit they make, a decline restarting the count, revoke and
     * reinstate, a rollback (refused), bounds that only narrow, a replay and a miss recorded, and the keeper's continued-use approval and its
     * revocation.
     */
    @Test
    fun theNativeLedgerEditsTheLedger() {
        NativeCore.require()
        val ledger = openReplayLedgerNatively(null)
        fun step(label: String, op: NativeLedgerOp, accepts: Boolean = true): ReplayLedgerState {
            assertEquals(accepts, ledger.apply(op, HabitFormationSettings()), "accepted: $label")
            return ledger.state()
        }
        for ((n, issue) in replayTickets) step("source $n", NativeLedgerOp.RecordSource(replayRun(n, issue)))
        var state = ledger.state()
        val id = state.habits.single().id
        step("source 1 again", NativeLedgerOp.RecordSource(replayRun(1, "AB-1")), accepts = false)
        assertEquals(1, step("replay", NativeLedgerOp.RecordReplay(id, 50)).replays)
        step("miss", NativeLedgerOp.RecordMiss("proc:$id@1"))
        state = step("decline", NativeLedgerOp.Decline(id, "turned back", 5_000))
        assertEquals(1, state.habits.single().declines)
        assertEquals(ReplayStatus.Revoked, step("revoke", NativeLedgerOp.Revoke(id)).habits.single().status)
        assertEquals(ReplayStatus.Active, step("reinstate", NativeLedgerOp.Reinstate(id)).habits.single().status)
        step("rollback to nothing", NativeLedgerOp.Rollback(id, 7, 6_000), accepts = false)
        val narrow = ReplayPermissions(ProcedureSideEffect.Reversible, emptySet())
        val wide = ReplayPermissions(ProcedureSideEffect.Privileged, emptySet())
        step("bound", NativeLedgerOp.Bound(id, narrow))
        step("bound wider", NativeLedgerOp.Bound(id, wide), accepts = false)
        assertTrue(step("approve", NativeLedgerOp.ApproveContinuedUse("github-action:ci.yml")).continuedUseApproved("github-action:ci.yml"))
        step("bound operation", NativeLedgerOp.BoundOperation("github-action:ci.yml", narrow))
        step("bound operation wider", NativeLedgerOp.BoundOperation("github-action:ci.yml", wide), accepts = false)
        assertFalse(step("revoke approval", NativeLedgerOp.RevokeContinuedUse("github-action:ci.yml")).continuedUseApproved("github-action:ci.yml"))
    }

    /** The native planner decides: replay, learning off, a named provider, a text turned back and not yet re-earned, another output kind. */
    @Test
    fun theNativePlannerDecides() {
        NativeCore.require()
        val ledger = HabitReplayLedger()
        for ((n, issue) in replayTickets) ledger.recordSource(replayRun(n, issue))
        val id = ledger.state.value.habits.single().id
        val inputs = replayRun(9, "GH-4444").inputs
        fun query(constrained: Boolean = false, kinds: Set<String> = setOf("text")) = ReplayQuery("writer", inputs, kinds, constrained)
        fun decide(query: ReplayQuery, allowed: Boolean = true): ReplayDecision = HabitReplayPlanner(ledger) { allowed }.decide(query)
        assertTrue(decide(query()) is ReplayDecision.Replay)
        assertTrue(decide(query(), allowed = false) is ReplayDecision.NotApplicable)
        assertTrue(decide(query(constrained = true)) is ReplayDecision.NotApplicable)
        assertTrue(decide(query(kinds = setOf("image"))) is ReplayDecision.NotApplicable)
        assertTrue(decide(ReplayQuery("other", inputs, emptySet(), false)) is ReplayDecision.NotApplicable)
        ledger.decline(id, "turned back", 5_000)
        assertTrue(decide(query()) is ReplayDecision.NotApplicable)
        for (n in 10..12) ledger.recordSource(replayRun(n, "ZZ-$n", at = 6_000L + n))
        assertTrue(decide(query()) is ReplayDecision.Replay)
        ledger.revoke(id)
        assertTrue(decide(query()) is ReplayDecision.NotApplicable)
    }

    /** Eligibility and the catalogue read the formed habits and the ledger; a decline restarts the count. */
    @Test
    fun theNativeEligibilityAndCatalogueReadTheLedger() {
        NativeCore.require()
        val traces = mutableListOf<ProcedureTrace>()
        for ((i, run) in listOf("a", "b", "c").withIndex()) {
            traces += habitReceipt(run, 10L + i)
            traces += judgement(run, 20L + i, ProcedureTraceVerification.Verified)
        }
        val saved = HabitReplayLedger()
        for ((n, issue) in replayTickets) saved.recordSource(replayRun(n, issue))
        fun compare(label: String): List<String> {
            val state = saved.state.value
            val want = formHabitsNatively(traces).filter { HabitStepReplay.eligible(it, state) }.map { it.ref }
            assertEquals(want, eligibleHabitRefsNatively(traces, state), "eligible: $label")
            assertNotNull(habitCatalogueNatively(traces, state), "catalogue: $label")
            return want
        }
        assertEquals(1, compare("approved").size)
        saved.boundOperation("github-action:ci.yml", ReplayPermissions(ProcedureSideEffect.Reversible, emptySet()))
        assertEquals(0, compare("bounded").size)
        traces += judgement("c", 50, ProcedureTraceVerification.Rejected)
        assertEquals(0, compare("declined").size, "a decline restarts the count")
        val commands = "hello\n/habit proc:github-action:ci.yml@2\n  /habit proc:x@1  \nnot /habit proc:y@1\n/habit proc:github-action:ci.yml@2"
        assertEquals(listOf("proc:github-action:ci.yml@2", "proc:x@1"), habitInvokeRefsNatively(commands))
    }

    // ---------------------------------------------------------------------------------------------------------------------------------
    // Slice 6, fourth step: decisions and the macro maker's pure pieces.
    // ---------------------------------------------------------------------------------------------------------------------------------

    /** The HABIT-DECISION lines read: every outcome, however many there are, and the lines that do not parse. */
    @Test
    fun theNativeDecisionParserReadsTheDecisionLines() {
        NativeCore.require()
        val texts = listOf(
            "Done.\nHABIT-DECISION: github-action:ci.yml | stands | The runner image changed.\n" +
                "* habit decision: github-action:ci.yml | overrides | It deploys wrong. | Use v2. | github-action:ci-v2.yml\n" +
                "HABIT-DECISION: github-action:ci.yml | supersedes | It needs the integration job first.\n" +
                "HABIT-DECISION: github-action:ci.yml | stands | x | extra\n" +
                "HABIT-DECISION: not an op | stands | x\n" +
                "HABIT-DECISION: github-action:ci.yml | overrides | only a reason\n" +
                "HABIT-DECISION: github-action:ci.yml | stands | fourth",
            "no decisions here",
            "habit_decision : github-action:ci.yml | STAND | mixed case",
            "HABIT-DECISION: github-action:ci.yml | overrides | r | instead | bad name",
            "",
        )
        assertEquals(listOf(3, 0, 1, 0, 0), texts.map { parseHabitDecisionsNatively(it).size })
        assertEquals(
            listOf(ProcedureDeliberationOutcome.Stands, ProcedureDeliberationOutcome.Overrides, ProcedureDeliberationOutcome.Stands),
            parseHabitDecisionsNatively(texts.first()).map { it.outcome },
        )
    }

    private fun action(operation: String, args: JsonObject, gate: ActionGate = ActionGate.None, effectHint: Boolean = false) =
        ActionRecord(operation, args, "ok", false, gate, effectHint, 1, 2)

    private fun issueArgs(title: String, count: Long) = buildJsonObject {
        put("title", title)
        put("repo", "acme/app")
        put("count", count)
    }

    /** A body's canonical text, sidecar address, approval flag and description read back as they were written, and the calls that must not become one are refused. */
    @Test
    fun theNativeBodyReadsBackAsItWasWritten() = runBlocking {
        NativeCore.require()
        val calls = listOf(
            action("mcp:github/create_issue", issueArgs("Fix login", 3)),
            action("mcp:github/create_issue", issueArgs("Fix login", 3), ActionGate.McpConsentEach),
            action("mcp:github/delete_repo", issueArgs("x", 1), ActionGate.None, effectHint = true),
        )
        for (call in calls) {
            val native = assertNotNull(actionBodyOfNatively(call))
            val body = assertNotNull(ActionBody.parse(native.source))
            assertEquals(body.source(), native.source)
            assertEquals(body.address(), native.address)
            assertEquals(body.gated, native.gated)
            assertEquals(body.sensitive(), native.sensitive)
            assertEquals(native.source, assertNotNull(actionBodyParseNatively(body.source())).source)
        }
        // The same call is the same address whatever the order its arguments came in.
        val reordered = buildJsonObject { put("count", 3L); put("repo", "acme/app"); put("title", "Fix login") }
        assertEquals(actionBodyOfNatively(calls[0])?.address, actionBodyOfNatively(action("mcp:github/create_issue", reordered))?.address)
        // What must not become a body: a CLI agent's own call, the script sandbox.
        val refused = listOf(
            action("cli:claude/Bash", issueArgs("x", 1)),
            action("mcp:aive-script-sandbox/run_script", issueArgs("x", 1)),
        )
        for (call in refused) {
            assertEquals(null, actionBodyOfNatively(call))
        }
        assertEquals(null, ActionBody.parse("{}"))
        assertEquals(null, actionBodyParseNatively("{}"))
    }

    /** Calls of one frame fold into slots and are filled from an event, in every case the rule distinguishes. */
    @Test
    fun theNativeFoldFillsTheCallAnEventNames() {
        NativeCore.require()
        val bodies = listOf(
            ActionBody("mcp:github/create_issue", issueArgs("Fix login", 3), ActionGate.None, false),
            ActionBody("mcp:github/create_issue", issueArgs("Fix login", 7), ActionGate.McpConsentRun, true),
        )
        val folded = foldActionsNatively(bodies, "please fix login on acme/app for 12 users")
        assertTrue(folded.foldable)
        assertEquals("mcp:github/create_issue", folded.operation)
        assertEquals(ActionGate.McpConsentRun, folded.gate)
        assertTrue(folded.effectHint)
        assertEquals(listOf(SlottedActionBody.Slot("count", SlottedActionBody.Kind.Number)), folded.slots)
        assertEquals(JsonPrimitive(12L), assertNotNull(folded.filled).args["count"])
        for (event in listOf("paint a fence 12", "fix login 12 or 13", "fix login with no number")) {
            assertEquals(null, foldActionsNatively(bodies, event).filled, "filled from: $event")
        }
        // One call, a different frame, and a fold that is not replayable are not folds.
        assertEquals(false, foldActionsNatively(bodies.take(1), "x").foldable)
        val other = ActionBody("mcp:github/create_issue", buildJsonObject { put("repo", "acme/app") }, ActionGate.None, false)
        assertEquals(false, foldActionsNatively(listOf(bodies[0], other), "x").foldable)
    }

    /** The cues that recall a body from an event: words, cue words, the match, and the cue text of a serialised event. */
    @Test
    fun theNativeCuesReadAnEvent() {
        NativeCore.require()
        assertEquals(setOf("fix", "the", "login", "bug"), eventWordsNatively("Fix the Login bug, fix it!"))
        assertEquals(emptySet(), eventWordsNatively(""))
        val args = issueArgs("Fix login", 3)
        val cue = eventCueWordsNatively(args)
        assertEquals(setOf("fix", "login", "acme", "app"), cue)
        assertTrue(eventCueMatchesNatively("we should fix the login page on acme/app", cue))
        assertFalse(eventCueMatchesNatively("fix it", cue))
        assertFalse(eventCueMatchesNatively("anything", emptySet()))
        val element = buildJsonObject { put("text", JsonPrimitive("hello there")); put("n", 1L) }
        assertEquals("chat message\nhello there", eventCueTextNatively("ChatMessage", element))
        assertEquals("", eventCueTextNatively(null, buildJsonObject { put("n", 1L) }))
    }

    // ---------------------------------------------------------------------------------------------------------------------------------
    // The Memory Web and its layout, Codex calls and slotted sequences (assoc_web.rs, habits_macros.rs, habits_formation.rs).
    // ---------------------------------------------------------------------------------------------------------------------------------

    /** A bank file of three episodes (two projects) whose memories share code identifiers, categories, actions and a source episode. */
    private fun associationBank(file: java.io.File) = runBlocking {
        val store = desktopMemoryBank(file)
        val episodes = listOf(
            MemoryEpisode(MemoryEpisodeId("e1"), "session-a", projectId = "p", userPrompt = "Fix the web layout", chunks = emptyList(), createdAtEpochMillis = 1_000),
            MemoryEpisode(MemoryEpisodeId("e2"), "session-a", projectId = "p", userPrompt = "Bound the associators", chunks = emptyList(), createdAtEpochMillis = 1_000 + 20 * 60_000L),
            MemoryEpisode(MemoryEpisodeId("e3"), "session-b", projectId = "q", userPrompt = "Release notes", chunks = emptyList(), createdAtEpochMillis = 90_000_000),
        )
        fun node(id: String, kind: MemoryNodeKind, text: String, episode: String, at: Long) = MemoryNode(
            id = MemoryNodeId(id), kind = kind, text = text, sourceEpisodeIds = setOf(MemoryEpisodeId(episode)), createdAtEpochMillis = at,
        )
        val nodes = listOf(
            node("c1", MemoryNodeKind.Context, "Edit MemoryWeb.kt so the layout stays bounded; run ./gradlew test afterwards.", "e1", 10),
            node("c2", MemoryNodeKind.Context, "MemoryWeb.kt was edited again; the layout now keeps only the largest nodes.", "e2", 20),
            node("c3", MemoryNodeKind.Context, "Release 1.4.2 of the app fixes issue #4821 in MemoryWebLayout.kt.", "e3", 30),
            node("c4", MemoryNodeKind.Context, "We deployed the build to staging and the build failed on the runner.", "e1", 40),
            node("c5", MemoryNodeKind.Context, "The deploy to staging passed after the runner was restarted.", "e2", 50),
            node("t1", MemoryNodeKind.NounTag, "layout", "e1", 60),
            node("t2", MemoryNodeKind.NounTag, "layout", "e2", 61),
            node("k1", MemoryNodeKind.Category, "build", "e1", 70),
            node("k2", MemoryNodeKind.Category, "build", "e3", 71),
        )
        val edges = listOf(
            MemoryEdge(MemoryEdgeId("s45"), MemoryNodeId("c4"), MemoryNodeId("c5"), MemoryRelationKind.SimilarTo, 0.9f, 80),
            MemoryEdge(MemoryEdgeId("r1"), MemoryNodeId("c1"), MemoryNodeId("c2"), MemoryRelationKind.Recalled, 0.5f, 81),
        )
        assertTrue(store.commit(0, MemoryStoreMutation(episodesToAdd = episodes, nodesToAdd = nodes, edgesToAdd = edges)))
        store
    }

    /** The Memory Web Rust builds over the bank's file: whole, bounded (what the world draws) and noted (the hive's one crossing, the export's files), each consistent with the others; its layout is placed by Rust. Equality with Kotlin's web (removed) is the frozen Java golden `jvm_web_parity.rs`. */
    @Test
    fun theNativeMemoryWebIsWholeBoundedAndNoted() = runBlocking {
        NativeCore.require()
        val file = java.io.File.createTempFile("aive-native-web", ".db").apply { delete(); deleteOnExit() }
        val store = associationBank(file)
        val path = file.absolutePath
        val none = emptyList<com.hereliesaz.geministrator.memory.procedural.FormedHabit>()

        val whole = webGraphNatively(listOf(path), none, emptyList(), emptyList(), null)
        assertTrue(whole.nodes.size > 10, "the bank should make a web of its own")
        // Under the limit nothing is cut: what the world draws is the whole graph.
        val hive = webHiveNatively(listOf(path), none, emptyList(), emptyList(), SPATIAL_MEMORY_NODE_LIMIT, emptyList())
        assertEquals(whole, hive.spatial)
        assertEquals(whole.nodes.size, hive.size)
        assertTrue(hive.episodes.isEmpty() && hive.made.isEmpty(), "no task was named")
        assertEquals(whole, webGraphNatively(listOf(path), none, emptyList(), emptyList(), SPATIAL_MEMORY_NODE_LIMIT))

        // Top-K: the largest K nodes and the edges among them. A limited web's titles are unique among its own nodes only, so ids and links are compared.
        val k = 6
        val small = webHiveNatively(listOf(path), none, emptyList(), emptyList(), k, emptyList())
        assertEquals(whole.nodes.size, small.size)
        assertEquals(k, small.spatial.nodes.size)
        val keptIds = small.spatial.nodes.map { it.id }.toSet()
        val smallest = small.spatial.nodes.minOf { it.size }
        assertTrue(whole.nodes.filter { it.id !in keptIds }.all { it.size <= smallest }, "a larger node was left out")
        assertEquals(whole.edges.filter { it.from in keptIds && it.to in keptIds }, small.spatial.edges)
        val limited = webGraphNatively(listOf(path), none, emptyList(), emptyList(), k)
        assertEquals(small.spatial.nodes.map { it.id to it.size }, limited.nodes.map { it.id to it.size })
        assertEquals(small.spatial.edges, limited.edges)

        // Notes: one for every node of the whole graph, links strongest first, every link mirrored by a backlink on the other note.
        val notes = whole.nodes.associate { it.id to assertNotNull(webNoteNatively(listOf(path), none, emptyList(), emptyList(), it.id)) }
        assertEquals(whole.nodes, whole.nodes.map { notes.getValue(it.id).node })
        assertEquals(null, webNoteNatively(listOf(path), none, emptyList(), emptyList(), "node:none"))
        notes.values.forEach { note ->
            assertEquals(note.outgoing.sortedByDescending { it.weight }.map { it.target }, note.outgoing.map { it.target })
            note.outgoing.forEach { link -> assertTrue(notes.getValue(link.target).backlinks.any { it.target == note.node.id }, "${note.node.id} -> ${link.target}") }
        }
        assertTrue(notes.values.any { it.outgoing.isNotEmpty() }, "the bank's links should reach the notes")
        val first = whole.nodes.first()
        assertEquals(listOf(WebTitle(first.id, first.title)), webTitlesNatively(listOf(path), none, emptyList(), emptyList(), listOf(first.id, "node:none")))
        assertTrue(webSearchNatively(listOf(path), none, emptyList(), emptyList(), first.title.uppercase()).any { it.id == first.id })

        // The export's files: one per node, named by its title, each the markdown of that note.
        val files = webNoteFilesNatively(listOf(path), none, emptyList(), emptyList())
        assertEquals(whole.nodes.map { it.title }, files.map { it.title })
        files.zip(whole.nodes).forEach { (note, node) -> assertTrue(note.markdown.startsWith("---\nid: ${node.id}\n"), note.title) }

        // The layout of the whole graph and the limited one, at the app's iteration counts and a short one: every node placed, and the same layout twice.
        // (Bit equality with the Kotlin force layout is the frozen Java golden `jvm_web_parity.rs`; the Kotlin layout is gone.)
        for (graph in listOf(whole, small.spatial, limited)) {
            for (iterations in listOf(5, spatialLayoutIterations(graph.nodes.size))) {
                val rust = webLayoutNatively(graph, iterations)
                assertEquals(graph.nodes.map { it.id }.toSet(), rust.positions.keys, "positions after $iterations")
                assertEquals(rust.positions, webLayoutNatively(graph, iterations).positions)
            }
        }
        val moved = webLayoutNatively(whole, 6)
        assertTrue(moved.positions != webLayoutNatively(whole, 7).positions, "a different iteration count should move the nodes")
        assertEquals(emptyMap(), webLayoutNatively(com.hereliesaz.geministrator.memory.WebGraph(emptyList(), emptyList()), 10).positions)
        val missing = java.io.File(file.parentFile, "no-such-bank.db").absolutePath
        assertFailsWith<NativeCoreUnavailable> { webGraphNatively(listOf(missing), none, emptyList(), emptyList(), null) }
        assertFailsWith<NativeCoreUnavailable> { webHiveNatively(listOf(missing), none, emptyList(), emptyList(), k, emptyList()) }
        assertFailsWith<NativeCoreUnavailable> { webNoteFilesNatively(listOf(missing), none, emptyList(), emptyList()) }
        store.close()
    }

    /** A finished Codex call is an action with its exact input and answer; anything else is progress only, and the reader's flag is what turns it on. */
    @Test
    fun aCodexCallIsReadAsAnActionAndNothingElseIs() {
        NativeCore.require()
        val shell = """{"type":"item.completed","item":{"type":"command_execution","command":"ls -la","aggregated_output":"a.kt","exit_code":0,"status":"completed"}}"""
        val reader = com.hereliesaz.geministrator.providers.cli.CliOutputReader(com.hereliesaz.geministrator.providers.cli.CliOutputFormat.CodexJsonl, nativeCodexActions = true)
        val events = reader.read(shell)
        val action = events.filterIsInstance<com.hereliesaz.geministrator.providers.cli.CliEvent.Action>().single()
        assertEquals("shell", action.tool)
        assertEquals(buildJsonObject { put("command", JsonPrimitive("ls -la")) }, action.input)
        assertEquals("a.kt", action.result)
        assertEquals(false, action.isError)
        assertTrue(events.any { it is com.hereliesaz.geministrator.providers.cli.CliEvent.Progress }, "the progress line is still reported")
        val failed = reader.read(shell.replace("\"exit_code\":0", "\"exit_code\":2")).filterIsInstance<com.hereliesaz.geministrator.providers.cli.CliEvent.Action>().single()
        assertEquals(true, failed.isError)
        val mcp = """{"type":"item.completed","item":{"type":"mcp_tool_call","server":"github","tool":"create_issue","arguments":{"title":"x"},"result":{"content":[{"type":"text","text":"made #7"}]},"status":"completed"}}"""
        val call = assertNotNull(com.hereliesaz.geministrator.providers.cli.codexCallOfLineNatively(mcp))
        assertEquals("github__create_issue", call.tool)
        assertEquals("made #7", call.result)
        assertEquals(null, com.hereliesaz.geministrator.providers.cli.codexCallOfLineNatively(shell.replace("item.completed", "item.started")))
        assertEquals(null, com.hereliesaz.geministrator.providers.cli.codexCallOfLineNatively("not json"))
        // Off (the reader's default), Codex's calls are progress only.
        val off = com.hereliesaz.geministrator.providers.cli.CliOutputReader(com.hereliesaz.geministrator.providers.cli.CliOutputFormat.CodexJsonl)
        assertEquals(0, off.read(shell).count { it is com.hereliesaz.geministrator.providers.cli.CliEvent.Action })
    }

    /** Calls of one frame in one order across runs form a slotted sequence the plain rule cannot see; an unknown frame forms none. No Kotlin rule exists, so this pins the shape. */
    @Test
    fun theNativeFormationFormsSlottedSequencesFromFrames() {
        NativeCore.require()
        val traces = mutableListOf<ProcedureTrace>()
        val frames = mutableMapOf<String, String>()
        for ((i, run) in listOf("m0", "m1", "m2").withIndex()) {
            // Operation names a receipt accepts (ProcedureTrace.OPERATION).
            val find = "mcp:search/find-$i"
            val open = "mcp:issues/open-$i"
            traces += habitReceipt(run, 300L + 10 * i, operation = find, taskRun = "$run-a")
            traces += habitReceipt(run, 301L + 10 * i, operation = open, taskRun = "$run-b")
            frames[find] = "find"
            frames[open] = "open"
        }
        val slotted = formSlottedSequencesNatively(traces, frames)
        assertEquals(1, slotted.size)
        assertEquals(listOf("find", "open"), slotted.single().frames)
        assertEquals(3, slotted.single().runs)
        assertEquals(emptyList(), formSequencesNatively(traces), "no exact call repeated, so the plain rule forms nothing")
        assertEquals(emptyList(), formSlottedSequencesNatively(traces, emptyMap()))
        assertEquals(emptyList(), formSlottedSequencesNatively(traces.take(2), frames))
    }

    private fun recallBody(args: JsonObject, gate: ActionGate = ActionGate.None) =
        ActionBody(operation = "mcp:srv/close_issue", args = args, gate = gate, effectHint = false)

    private suspend fun recallReceipts(body: ActionBody, uses: Int, from: Long) = (0 until uses).map { u ->
        com.hereliesaz.geministrator.memory.procedural.ActionHabits.receipt(
            "wf", "p", "call-$from-$u", body.address(), failed = false, atEpochMillis = from + u, gated = body.gated, sensitive = body.sensitive(),
        )
    }

    /** The recall answers for an exact call (eligible by the ledger, every cue word said) and fills a fold from the event. */
    @Test
    fun theNativeRecallAnswersForExactCallsAndFolds(): Unit = kotlinx.coroutines.runBlocking {
        NativeCore.require()
        val exact = recallBody(buildJsonObject { put("query", "flaky test") })
        val traces = recallReceipts(exact, 3, 10)
        val eligible = eligibleHabitRefsNatively(traces, ReplayLedgerState())
        val said = "CI says the flaky test is back"
        assertTrue(eventCueMatchesNatively(said, eventCueWordsNatively(exact.args)))
        val found = habitRefsRecallNatively("wf", traces, listOf(exact), ReplayLedgerState(), said, said)
        assertEquals(eligible, found.refs, "an exact call: the eligible habit whose cue words the event says")
        assertEquals(emptyList(), found.filled)
        assertEquals(emptyList(), habitRefsRecallNatively("wf", traces, listOf(exact), ReplayLedgerState(), "a different failure", "a different failure").refs)
        assertEquals(emptyList(), habitRefsRecallNatively("wf", traces.take(2), listOf(exact), ReplayLedgerState(), said, said).refs, "two uses are not a habit")

        val a = recallBody(buildJsonObject { put("issue", 101); put("repo", "acme/app") })
        val b = recallBody(buildJsonObject { put("issue", 202); put("repo", "acme/app") })
        val event = "close issue 303 in acme/app"
        val want = checkNotNull(foldActionsNatively(listOf(a, b), event).filled)
        val folded = habitRefsRecallNatively("wf", recallReceipts(a, 3, 10) + recallReceipts(b, 3, 100), listOf(a, b), ReplayLedgerState(), "close issue 303", event)
        assertEquals(listOf(want), folded.filled, "the call the event fills is the fold's")
        assertTrue(folded.refs.any { it.contains(want.address()) })
    }
}
