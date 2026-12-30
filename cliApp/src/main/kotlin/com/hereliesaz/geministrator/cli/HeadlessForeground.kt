package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.LiveWorkflowPresentation
import com.hereliesaz.geministrator.domain.ContextProvenance
import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.domain.RepositorySource
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.domain.parseRepositoryRef
import com.hereliesaz.geministrator.goesOnUnattended
import com.hereliesaz.geministrator.launchOrchestratedWorkflow
import com.hereliesaz.geministrator.launchSavedWorkflow
import com.hereliesaz.geministrator.orchestration.PlanDecision
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** In-process keeper input. Never routed through HTTP, MCP or another agent's commands. */
fun interface KeeperConsole {
    fun readLine(prompt: String): String?
}

internal data class HeadlessRunOptions(
    val objective: String?,
    val hiveId: String?,
    val project: String,
    /** The repository the person named for this run; null leaves its project unlinked. */
    val repository: RepositoryRef? = null,
)

/** Parse only known options, refusing duplicates and partial invocations before opening the store. */
internal object HeadlessRunArguments {
    fun parse(args: List<String>): HeadlessRunOptions {
        val flags = mutableMapOf<String, String>()
        var index = 0
        while (index < args.size) {
            val name = args[index++]
            if (name !in setOf("--objective", "--hive", "--project", "--repository")) {
                throw IllegalArgumentException("Unknown run argument: $name")
            }
            val value = args.getOrNull(index++)?.takeUnless { it.startsWith("--") || it.isBlank() }
                ?: throw IllegalArgumentException("$name requires a value")
            require(flags.put(name, value) == null) { "$name was given twice" }
        }
        val objective = flags["--objective"]
        val hive = flags["--hive"]
        require(objective != null || hive != null) { "Use --objective or --hive" }
        return HeadlessRunOptions(objective, hive, flags["--project"] ?: "Headless", flags["--repository"]?.let(::repository))
    }

    /** A folder on this computer (`.`, `./x`, `~/x` or a full path), a github.com or gitlab.com address, or `owner/name` on GitHub. */
    internal fun repository(named: String): RepositoryRef {
        val text = named.trim()
        val home = System.getProperty("user.home").orEmpty()
        val folder = when {
            text == "~" || text.startsWith("~/") -> File(home + text.drop(1))
            text == "." || text == ".." || text.startsWith("./") || text.startsWith("../") || File(text).isAbsolute -> File(text)
            else -> null
        }
        if (folder != null) {
            val path = folder.canonicalFile
            require(File(path, ".git").exists()) { "$path is not the top folder of a Git repository" }
            return parseRepositoryRef(RepositorySource.Local, path.path)
        }
        val source = if (Regex("^(?:[a-z]+://(?:[^/@]*@)?|git@)gitlab\\.com[/:]", RegexOption.IGNORE_CASE).containsMatchIn(text)) RepositorySource.GitLab else RepositorySource.GitHub
        return parseRepositoryRef(source, text)
    }
}

/**
 * Foreground The Aive orchestration loop. The same persisted runs are resumed after interruption.
 * The orchestrator runs on background coroutines; this loop only displays truth and handles
 * explicit keeper decisions from an attached local terminal.
 */
internal class HeadlessForeground(
    private val engine: HeadlessEngine,
    private val console: KeeperConsole?,
    private val output: Appendable,
) {
    suspend fun launch(options: HeadlessRunOptions) {
        val objective = options.objective?.trim()
        val provenance = ContextProvenance.ExternalContent
        if (options.hiveId != null) {
            val definition = engine.runtime.persistence.definitions.get(WorkflowDefinitionId(options.hiveId))
                ?: error("No hive ${options.hiveId}")
            engine.runtime.launchSavedWorkflow(
                definition = definition,
                projectName = options.project,
                repository = options.repository,
                objective = objective ?: definition.description ?: definition.name,
                objectiveProvenance = provenance,
                planner = engine.planner,
                planReviewer = engine.reviewer,
                confirmPlan = { decision -> confirmPlan(decision) },
            )
        } else {
            val planner = engine.planner ?: error(
                "No planning provider. Set OPENAI_API_KEY, GEMINI_API_KEY, ANTHROPIC_API_KEY, or another supported provider key.",
            )
            require(!objective.isNullOrBlank()) { "--objective must not be blank" }
            engine.runtime.launchOrchestratedWorkflow(
                projectName = options.project,
                repository = options.repository,
                objective = objective,
                orchestrationRuntime = planner,
                planReviewer = engine.reviewer,
                confirmPlan = { decision -> confirmPlan(decision) },
                objectiveProvenance = provenance,
            )
        }
    }

    /** Human approval remains an in-process owner decision, never a new control-API route. */
    private fun confirmPlan(decision: PlanDecision): Boolean {
        output.append("Plan for: ${decision.objective}\n")
        decision.outcome.plan.steps.forEach { step ->
            output.append("  ${step.id}  ${step.name} (${step.roleId})\n")
            output.append("    ${step.objective}\n")
        }
        if (decision.outcome.problem != null) output.append("Reviewer warning: ${decision.outcome.problem}\n")
        if (decision.outcome.objections.isNotEmpty()) {
            decision.outcome.objections.forEach { output.append("Reviewer objection: $it\n") }
        }
        return console?.readLine("Type LAUNCH to accept this plan: ") == "LAUNCH"
    }

    /**
     * Follows every live swarm, each line of output naming its run, until none goes on. Exit 0 only after all of them completed, 1 when
     * one failed or was cancelled, 4 when what is left waits for a person and is not decided here. No pending task is ever automatically
     * approved.
     */
    suspend fun follow(): Int {
        val said = mutableMapOf<WorkflowRunId, String>()
        val statuses = linkedMapOf<WorkflowRunId, WorkflowRunStatus>()
        // The approvals this terminal was already asked about and left pending.
        val asked = mutableSetOf<String>()
        var stuckLooks = 0
        while (true) {
            val swarms = engine.runtime.liveSwarms.value
            check(swarms.isNotEmpty() || statuses.isNotEmpty()) { "No active run; The Aive runtime state is ${engine.runtime.state.value}" }
            // A run in the background that has ended is let go; its end is in the store.
            val live = swarms.mapTo(mutableSetOf()) { it.run.id }
            val gone = statuses.filter { (id, status) -> id !in live && !status.ended() }.keys.mapNotNull { engine.runtime.persistence.runs.get(it) }
            for (run in swarms.map { it.run } + gone) {
                statuses[run.id] = run.status
                val snapshot = "${run.status}:" + run.taskRuns.values.joinToString(";") { "${it.taskDefinitionId.value}=${it.status}" }
                if (said.put(run.id, snapshot) != snapshot) say(run)
            }
            val waiting = swarms.filterNot { it.run.status.ended() }.flatMap { swarm ->
                swarm.run.taskRuns.values.filter { it.status == TaskRunStatus.AwaitingApproval }.map { swarm to it }
            }
            asked.retainAll(waiting.mapTo(mutableSetOf()) { (swarm, task) -> approvalKey(swarm.run, task) })
            val next = waiting.firstOrNull { (swarm, task) -> approvalKey(swarm.run, task) !in asked }
            if (next != null) {
                val (swarm, task) = next
                asked += approvalKey(swarm.run, task)
                if (console == null) {
                    output.append("Human approval required for ${task.taskDefinitionId.value} in ${swarm.run.id.value}. Stop any daemon, then run 'aive resume' in a terminal.\n")
                } else {
                    decide(swarm, task, console)
                }
                // The others may have moved while the person read.
                continue
            }
            val unfinished = swarms.map { it.run }.filterNot { it.status.ended() }
            // The queen's review of an ended swarm is waited for; its call has its own time limit.
            if (unfinished.isEmpty() && statuses.values.all { it.ended() } && !engine.runtime.reviewsPending()) {
                return if (statuses.values.all { it == WorkflowRunStatus.Completed }) 0 else 1
            }
            // Looked at more than once: a decision just made takes a pass to show.
            stuckLooks = if (unfinished.none { it.goesOnUnattended() } && !engine.runtime.reviewsPending()) stuckLooks + 1 else 0
            if (stuckLooks >= STUCK_LOOKS) {
                unfinished.forEach { output.append("${it.id.value}: ${it.status}, waits for a person.\n") }
                return 4
            }
            delay(LOOK_MILLIS)
        }
    }

    private fun say(run: WorkflowRun) {
        output.append("${run.id.value}: ${run.status}\n")
        run.taskRuns.values.forEach { task ->
            output.append("  ${task.taskDefinitionId.value}: ${task.status}")
            task.progressMessage?.let { output.append(" - $it") }
            output.append('\n')
        }
    }

    private suspend fun decide(swarm: LiveWorkflowPresentation, task: TaskRun, keeper: KeeperConsole) {
        try {
            if (!ask(swarm, task, keeper)) output.append("Approval left pending. Resume from a terminal to decide.\n")
        } catch (refused: IllegalArgumentException) {
            output.append("${refused.message ?: "Invalid decision"}\n")
        } catch (refused: IllegalStateException) {
            // A cancellation is one of these on the JVM and must go on.
            if (refused is CancellationException) throw refused
            output.append("${refused.message ?: "Decision refused"}\n")
        }
    }

    /** Shows what [task] of [swarm] is about and approves it, in that run, only on the exact words. */
    private suspend fun ask(swarm: LiveWorkflowPresentation, task: TaskRun, keeper: KeeperConsole): Boolean {
        val id = task.taskDefinitionId
        val definition = swarm.definition.tasks.firstOrNull { it.id == id }
        output.append("Awaiting human decision in ${swarm.run.id.value} (${swarm.run.objective}), task ${id.value}: ${definition?.name ?: id.value}\n")
        definition?.let { output.append("Objective: ${it.objective}\n") }
        task.providerPlan?.let { output.append("Proposed plan: $it\n") }
        val accepted = keeper.readLine("Type APPROVE ${id.value} to allow this task, or press Enter to leave it pending: ") == "APPROVE ${id.value}"
        if (accepted) engine.runtime.approveTask(id, swarm.run.id)
        return accepted
    }

    /**
     * The daemon's keeper console can inspect and decide a task while the runtime cycles. [named] is a task ID, or a run ID and a task ID;
     * the run must be named when the task waits in more than one.
     */
    suspend fun approve(named: String, keeper: KeeperConsole): Boolean {
        val swarms = engine.runtime.liveSwarms.value
        val inRun = swarms.firstOrNull { named.startsWith("${it.run.id.value} ") }
        val taskId = TaskDefinitionId(if (inRun == null) named else named.removePrefix(inRun.run.id.value).trim())
        val holding = (if (inRun == null) swarms else listOf(inRun)).mapNotNull { swarm -> swarm.run.taskRuns[taskId]?.let { swarm to it } }
        check(holding.isNotEmpty()) { "No task ${taskId.value} in a live run" }
        val waiting = holding.filter { (_, task) -> task.status == TaskRunStatus.AwaitingApproval }
        require(waiting.isNotEmpty()) { "Task ${taskId.value} is not awaiting approval" }
        require(waiting.size == 1) {
            "Task ${taskId.value} waits in several runs. Name one: " + waiting.joinToString(", ") { (swarm, _) -> "approve ${swarm.run.id.value} ${taskId.value}" }
        }
        val (swarm, task) = waiting.single()
        return ask(swarm, task, keeper)
    }

    private fun approvalKey(run: WorkflowRun, task: TaskRun) = "${run.id.value}:${task.taskDefinitionId.value}:${task.attempt}"

    private fun WorkflowRunStatus.ended() =
        this == WorkflowRunStatus.Completed || this == WorkflowRunStatus.Failed || this == WorkflowRunStatus.Cancelled

    private companion object {
        const val LOOK_MILLIS = 600L
        const val STUCK_LOOKS = 5
    }
}
