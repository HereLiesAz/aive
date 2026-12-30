package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.BlockingReason
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.domain.TaskCondition
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.TestDesignPolicy
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.NativeCore
import com.hereliesaz.geministrator.providers.ProviderActionResult
import com.hereliesaz.geministrator.providers.ProviderArtifact
import kotlinx.coroutines.runBlocking
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/*
 * The oracle driver of docs/RUST-ENGINE-RUNLOOP.md, section 7 (the first driver) and default 41 (b): one script, two runs. The
 * Kotlin side runs the engine's own `reconcile` (then the deadline pass, as `WorkflowRuntimeCoordinator.cycleLocked` does) against a
 * scripted gateway; the machine side is fed the facts [RunFacts.kt] gathers from the same state, through a real native machine. After
 * every step the two snapshots are compared field by field and the first difference is reported with the script, step, task and field.
 *
 * What it covers: sessions reporting (status, usage, artifacts), the settling that follows, failures left undecided and then decided,
 * the clock a working creature starts, and the run's status. A run that ended is not cycled again, as
 * `WorkflowRuntimeCoordinator` does not cycle one, so a script stops there. What it leaves out, on purpose: dispatch (Kotlin's `dispatchReadyTasks`
 * builds requests and creates sessions; the machine only asks), the failure policy (`handleFailure`, run by the coordinator after the
 * reconcile), and the wording of a blocking message the machine clears for Kotlin to write (default 23), which is not compared.
 */

/** What one scripted session answers at one step. */
internal data class OracleSession(
    val status: ManagedSessionStatus,
    val inputTokens: Long? = null,
    val outputTokens: Long? = null,
    val artifacts: Int = 0,
)

/** One step of a script: the time, and what each live session answers. A session not listed answers Running. */
internal data class OracleStep(val now: Long, val sessions: Map<String, OracleSession>)

internal data class OracleScript(val name: String, val definition: WorkflowDefinition, val steps: List<OracleStep>)

/** The first difference between the oracle's snapshot and the machine's. */
internal data class OracleDivergence(val script: String, val step: Int, val task: String, val field: String, val kotlin: String, val machine: String) {
    override fun toString(): String = "$script step $step task $task field $field: Kotlin $kotlin, machine $machine"
}

private val engineer = BuiltInRoles.ImplementationEngineer
private val projectOf = Project(ProjectId("project"), "Project", createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L)
private val snapshotFields = listOf(
    "status", "attempt", "code", "message", "undecided", "tokens", "held", "timedOut", "provider", "providerRun",
    "retryNotBefore", "estimate", "externalRun", "clock", "artifacts",
)

/** The codes whose sentence Kotlin writes after the machine sets the code and clears the message (default 23). */
private val kotlinWordedCodes = setOf(
    WorkflowRunFactory.WAITING_FOR_DEPENDENCIES, WorkflowRunFactory.UPSTREAM_FAILED, WorkflowRunFactory.CONDITION_NOT_MET,
    OPTIONAL_STEP_SKIPPED, ROLE_BUDGET_SPENT,
)

/** A task as a script writes it: it depends on [after], and runs only [on] failure or any outcome of one of them when [condition] says so. */
internal fun oracleTask(id: String, after: Set<String> = emptySet(), condition: TaskCondition = TaskCondition.Always) = TaskDefinition(
    id = TaskDefinitionId(id), name = id, objective = id, roleId = engineer.id, executor = TaskExecutor.RoleAgent(engineer.id),
    dependsOn = after.mapTo(mutableSetOf()) { TaskDefinitionId(it) }, condition = condition,
)

internal fun oracleDefinition(tasks: List<TaskDefinition>) =
    WorkflowDefinition(id = WorkflowDefinitionId("oracle"), name = "Oracle", tasks = tasks, testDesignPolicy = TestDesignPolicy.None)

/** A run whose tasks with nothing to wait for are Running, each with its session, and whose others wait. */
internal fun oracleRun(definition: WorkflowDefinition): WorkflowRun = WorkflowRun(
    id = WorkflowRunId("oracle-run"),
    projectId = projectOf.id,
    workflowDefinitionId = definition.id,
    objective = "Oracle",
    status = WorkflowRunStatus.Running,
    taskRuns = definition.tasks.associate { task ->
        val roots = task.dependsOn.isEmpty()
        task.id to TaskRun(
            id = TaskRunId("tr-${task.id.value}"),
            taskDefinitionId = task.id,
            status = if (roots) TaskRunStatus.Running else TaskRunStatus.Blocked,
            assignedRoleId = engineer.id,
            assignedProviderId = if (roots) AgentProviderId("provider") else null,
            providerRunId = if (roots) ProviderRunId("run-${task.id.value}") else null,
            executor = task.executor,
            blockingReason = if (roots) null else BlockingReason(WorkflowRunFactory.WAITING_FOR_DEPENDENCIES, "Waiting for dependencies."),
        )
    },
    createdAtEpochMillis = 1L,
    updatedAtEpochMillis = 1L,
)

private class ScriptedGateway : ManagedSessionGateway {
    var answers: Map<String, OracleSession> = emptyMap()
    private fun answer(handle: ManagedSessionHandle): OracleSession =
        answers[handle.providerRunId.value.removePrefix("run-")] ?: OracleSession(ManagedSessionStatus.Running)

    override suspend fun resolveProvider(selection: ProviderSelectionRequest) = AgentProviderId("provider")
    override suspend fun createSession(request: ManagedSessionRequest): ManagedSessionHandle = error("the oracle does not dispatch")
    override suspend fun status(handle: ManagedSessionHandle) = answer(handle).status
    override suspend fun usageReport(handle: ManagedSessionHandle): ManagedSessionUsage? =
        answer(handle).takeIf { it.inputTokens != null || it.outputTokens != null }
            ?.let { ManagedSessionUsage(inputTokens = it.inputTokens, outputTokens = it.outputTokens) }
    override suspend fun message(handle: ManagedSessionHandle, message: String) = ProviderActionResult.Accepted
    override suspend fun approvePlan(handle: ManagedSessionHandle) = ProviderActionResult.Accepted
    override suspend fun artifacts(handle: ManagedSessionHandle): List<ProviderArtifact> =
        List(answer(handle).artifacts) { ProviderArtifact(kind = ArtifactKind.Research, label = "result $it", textContent = "${handle.providerRunId.value} $it") }
}

private val endedStatuses = setOf(WorkflowRunStatus.Completed, WorkflowRunStatus.Failed, WorkflowRunStatus.Cancelled)

private val activeStatuses = setOf(TaskRunStatus.Planning, TaskRunStatus.AwaitingApproval, TaskRunStatus.Running, TaskRunStatus.Verifying)

/** Compares two snapshots; null when they agree, once the words Kotlin writes are set aside. */
internal fun oracleCompare(script: String, step: Int, kotlin: String, machine: String): OracleDivergence? {
    val k = kotlin.split(' ')
    val m = machine.split(' ')
    if (k.first() != m.first()) return OracleDivergence(script, step, "-", "run", k.first(), m.first())
    if (k.size != m.size) return OracleDivergence(script, step, "-", "tasks", k.size.toString(), m.size.toString())
    for (index in 1 until k.size) {
        val kf = k[index].split(':')
        val mf = m[index].split(':')
        if (kf[0] != mf[0]) return OracleDivergence(script, step, kf[0], "id", kf[0], mf[0])
        for (field in 1 until minOf(kf.size, mf.size)) {
            if (snapshotFields[field - 1] == "message" && kf[3] in kotlinWordedCodes) continue
            // The creature clock is the machine's alone (its own tests in `aive_core::workflow::run`): the engine keeps none.
            if (snapshotFields[field - 1] == "clock") continue
            if (kf[field] != mf[field]) return OracleDivergence(script, step, kf[0], snapshotFields[field - 1], kf[field], mf[field])
        }
    }
    return null
}

/**
 * Replays [script] through the engine's reconcile and through a native machine; the first divergence, or null. [skipReport] drops
 * one task's report from the machine's inputs (used to prove the driver sees a difference when there is one).
 */
internal fun replayOracle(
    script: OracleScript,
    skipReport: String? = null,
    onStep: (OracleStep) -> Unit = {},
): OracleDivergence? = runBlocking {
    val gateway = ScriptedGateway()
    val engine = WorkflowEngine(gateway, BuiltInRoles.all)
    val definition = script.definition
    var kotlinRun = oracleRun(definition)
    val budgets = runBudgetsOf(runBudgetInputs(engine, definition, kotlinRun))
    val unavailable = runUnavailableExecutors(
        runAvailabilityInputs(projectOf, definition, kotlinRun, TaskExecutorIntegrationRegistry.Empty) { false },
    )
    val machine = openRunMachine(definition, kotlinRun, roleBudgets = budgets, unavailableExecutors = unavailable)
    machine.use {
        oracleCompare(script.name, 0, runSnapshot(kotlinRun), it.snapshot())?.let { first -> return@runBlocking first }
        var undecided = emptySet<TaskDefinitionId>()
        for ((index, step) in script.steps.withIndex()) {
            if (kotlinRun.status in endedStatuses) break
            onStep(step)
            gateway.answers = step.sessions
            val before = kotlinRun
            val handles = before.taskRuns
                .filter { (_, taskRun) -> taskRun.status in activeStatuses && taskRun.providerRunId != null }
                .mapValues { (_, taskRun) -> ManagedSessionHandle(taskRun.id, taskRun.assignedProviderId!!, taskRun.providerRunId!!) }
            val idFactory = { taskRun: TaskRun, _: ProviderArtifact, artifactIndex: Int -> ArtifactId("${taskRun.taskDefinitionId.value}-art-$artifactIndex") }

            // The machine: the facts of the state the cycle starts from, then the clock.
            val inputs = mutableListOf<RunInput>()
            undecided.sortedBy { id -> id.value }.forEach { id -> inputs += RunInput.Decided(id) }
            inputs += runFlagsInput(before)
            inputs += runBudgetInputs(engine, definition, before)
            inputs += runClockInputs(definition, before, progressAt = { null }, allowance = { _, _ -> Allowance.None })
            for ((id, handle) in handles.entries.sortedBy { (id, _) -> id.value }) {
                if (id.value == skipReport) continue
                engine.observeSession(definition, before, id, handle, step.now, idFactory)?.let { seen -> inputs += seen.toInput() }
            }
            inputs += RunInput.Tick(step.now)
            it.step(inputs)

            // The oracle: the engine's reconcile; what failed this pass has no decision yet. No script gives an allowance, so no deadline fires.
            kotlinRun = engine.reconcile(definition, before, handles, step.now, idFactory)
            undecided = kotlinRun.taskRuns
                .filter { (id, taskRun) -> taskRun.status == TaskRunStatus.Failed && before.taskRuns[id]?.status != TaskRunStatus.Failed }
                .keys
            oracleCompare(script.name, index + 1, runSnapshot(kotlinRun, undecided), it.snapshot())?.let { first -> return@runBlocking first }
        }
        null
    }
}

private fun session(status: ManagedSessionStatus, tokens: Long? = null, artifacts: Int = 0) =
    OracleSession(status, inputTokens = tokens, outputTokens = tokens?.let { it / 2 }, artifacts = artifacts)

/** The same scripts every run: shapes the corpus of docs/RUST-ENGINE-RUNLOOP.md section 7 names, small enough to read. */
internal fun oracleScripts(): List<OracleScript> {
    val done = ManagedSessionStatus.Completed
    val failed = ManagedSessionStatus.Failed
    val running = ManagedSessionStatus.Running
    val chain = oracleDefinition(listOf(oracleTask("a"), oracleTask("b", setOf("a")), oracleTask("c", setOf("b"))))
    val join = oracleDefinition(
        listOf(oracleTask("r1"), oracleTask("r2"), oracleTask("r3"), oracleTask("j", setOf("r1", "r2", "r3"))),
    )
    val handler = oracleDefinition(
        listOf(
            oracleTask("a"), oracleTask("b", setOf("a")),
            oracleTask("onFail", setOf("a"), TaskCondition.OnFailure(TaskDefinitionId("a"))),
            oracleTask("any", setOf("a"), TaskCondition.OnAnyOutcome(TaskDefinitionId("a"))),
        ),
    )
    // A step waiting on the keeper keeps the run live past a failure, so the cycle that follows the decision happens.
    val heldHandler = oracleDefinition(handler.tasks + oracleTask("held"))
    val waiting = ManagedSessionStatus.AwaitingApproval
    return listOf(
        OracleScript("chain", chain, listOf(
            OracleStep(1_000, mapOf("a" to session(running, 100))),
            OracleStep(61_000, mapOf("a" to session(done, 40, artifacts = 2))),
            OracleStep(121_000, emptyMap()),
        )),
        OracleScript("join", join, listOf(
            OracleStep(1_000, mapOf("r1" to session(done, 10, 1), "r2" to session(running))),
            OracleStep(2_000, mapOf("r2" to session(done, 20), "r3" to session(ManagedSessionStatus.Unknown))),
            OracleStep(3_000, mapOf("r3" to session(done, artifacts = 1))),
        )),
        OracleScript("failure releases the handler only once decided", heldHandler, listOf(
            OracleStep(1_000, mapOf("a" to session(failed, 5), "held" to session(waiting))),
            OracleStep(2_000, mapOf("held" to session(waiting))),
        )),
        OracleScript("success skips the handler", handler, listOf(
            OracleStep(1_000, mapOf("a" to session(done, 5, 1))),
            OracleStep(2_000, emptyMap()),
        )),
        OracleScript("a run whose only task fails", oracleDefinition(listOf(oracleTask("only"))), listOf(
            OracleStep(1_000, mapOf("only" to session(failed))),
            OracleStep(2_000, emptyMap()),
        )),
        OracleScript("a run whose every task completes", oracleDefinition(listOf(oracleTask("x"), oracleTask("y"))), listOf(
            OracleStep(1_000, mapOf("x" to session(done, 1), "y" to session(done, 2))),
        )),
    )
}

/** Seeded random scripts: a DAG of up to seven tasks, conditions on a dependency, and a random answer per live session per step. */
internal fun randomOracleScript(seed: Int): OracleScript {
    val rng = Random(seed)
    val n = rng.nextInt(2, 8)
    val ids = List(n) { "t$it" }
    val tasks = ids.mapIndexed { index, id ->
        val after = if (index == 0) emptySet() else ids.take(index).filter { rng.nextInt(3) == 0 }.toSet()
        val dependency = after.firstOrNull()
        val condition = when {
            dependency == null || rng.nextInt(4) != 0 -> TaskCondition.Always
            rng.nextBoolean() -> TaskCondition.OnFailure(TaskDefinitionId(dependency))
            else -> TaskCondition.OnAnyOutcome(TaskDefinitionId(dependency))
        }
        oracleTask(id, after, condition)
    }
    val statuses = listOf(
        ManagedSessionStatus.Running, ManagedSessionStatus.Running, ManagedSessionStatus.Completed, ManagedSessionStatus.Completed,
        ManagedSessionStatus.Failed, ManagedSessionStatus.Unknown,
    )
    val steps = List(6) { step ->
        OracleStep(
            now = 1_000L + step * 45_000L,
            sessions = ids.associateWith {
                session(statuses[rng.nextInt(statuses.size)], tokens = if (rng.nextBoolean()) rng.nextLong(1, 500) else null, artifacts = rng.nextInt(0, 3))
            },
        )
    }
    return OracleScript("random $seed", oracleDefinition(tasks), steps)
}

class RunOracleTest {
    @Test
    fun theNamedScriptsRunTheSameThroughKotlinsReconcileAndTheMachine() {
        NativeCore.require()
        val scripts = oracleScripts()
        assertTrue(scripts.size >= 6)
        for (script in scripts) assertNull(replayOracle(script), script.name)
    }

    @Test
    fun randomScriptsRunTheSameThroughKotlinsReconcileAndTheMachine() {
        NativeCore.require()
        var failures = 0
        var completions = 0
        for (seed in 1..300) {
            val script = randomOracleScript(seed)
            val divergence = replayOracle(script) { step ->
                if (step.sessions.values.any { it.status == ManagedSessionStatus.Failed }) failures++
                if (step.sessions.values.any { it.status == ManagedSessionStatus.Completed }) completions++
            }
            assertNull(divergence, "seed $seed")
        }
        assertTrue(failures > 100 && completions > 100, "the corpus must exercise failures ($failures) and completions ($completions)")
    }

    @Test
    fun theDriverSeesADifferenceWhenTheMachineIsNotToldWhatASessionReported() {
        NativeCore.require()
        val chain = oracleScripts().first { it.name == "chain" }
        val found = replayOracle(chain, skipReport = "a")
        assertNotNull(found)
        assertEquals("a", found.task)
        assertTrue(found.step in 1..2, found.toString())
    }
}
