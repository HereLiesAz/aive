package com.hereliesaz.geministrator.chat

import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.TaskCondition
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.RetryPolicy
import com.hereliesaz.geministrator.domain.releasedDependencies
import com.hereliesaz.geministrator.workflow.TaskExecutorContext
import com.hereliesaz.geministrator.workflow.isEffectfulStep
import com.hereliesaz.geministrator.workflow.TaskExecutorExecution
import com.hereliesaz.geministrator.workflow.TaskExecutorIntegration

/** The external service id of the "Post to my chat" step. */
const val CHAT_POST_SERVICE: String = "chat-post"

/**
 * "Post to my chat" (docs/Chat-Bots.md): a creature that sends a bounded, scrubbed text, taken from the steps it waits for,
 * to the keeper's paired chat and to no other. It is made as two creatures: a human-approval gate ("Allow posting to my
 * chat?", the keeper's consent for this run, asked in the app like any outward step) and the post itself, which waits for it.
 * The graph validator refuses a post with no unconditional approval before it, and the executor refuses to send unless
 * that approval was granted in this run.
 */
object ChatPostStep {
    /** The most text one post carries; the platform's own limit applies after it. */
    const val MAX_CHARS: Int = 3_000
    private const val READ_LIMIT = 20_000

    fun approvalTask(id: TaskDefinitionId) = TaskDefinition(
        id = id,
        name = "Allow posting to my chat?",
        objective = "A person decides whether the next step may send text from this run to the paired chat. Say no and nothing is sent.",
        roleId = null,
        executor = TaskExecutor.HumanApproval("Post to my chat?"),
    )

    fun postTask(id: TaskDefinitionId, approvalId: TaskDefinitionId) = TaskDefinition(
        id = id,
        name = "Post to my chat",
        objective = "Send the text of the steps this one waits for to the paired chat. Wire the step that writes the text to this one.",
        roleId = null,
        dependsOn = setOf(approvalId),
        retryPolicy = RetryPolicy(maxAttempts = 1),
        executor = TaskExecutor.ExternalService(service = CHAT_POST_SERVICE, operation = "post"),
    )

    /** The operation of the one post that needs no approval of its own: a read-only habit's result, replayed with no model call. */
    const val REPLAY_OPERATION: String = "post-replay"

    /** The post that sends what the habit step [habitStepId] read, with no approval task ahead of it (see [isReadReplayPost]). */
    fun replayPostTask(id: TaskDefinitionId, habitStepId: TaskDefinitionId) = TaskDefinition(
        id = id,
        name = "Post to my chat",
        objective = "Send the text the replayed habit read to the paired chat. It only reads, so it asks no one.",
        roleId = null,
        dependsOn = setOf(habitStepId),
        retryPolicy = RetryPolicy(maxAttempts = 1),
        executor = TaskExecutor.ExternalService(service = CHAT_POST_SERVICE, operation = REPLAY_OPERATION),
    )

    /**
     * The one narrow exemption from the approval a post otherwise needs: the post is of the [REPLAY_OPERATION], it waits directly
     * for at least one habit step, and everything it waits for, directly or through others, is a habit step of an agent's own
     * call (an `mcp-action` task whose id the habit launch made) that declares no effect, or an approval. A post that follows any
     * other step (an agent's words, a tool, a repository operation), or a habit step that declares an effect, is not exempt.
     */
    internal fun isReadReplayPost(definition: WorkflowDefinition, task: TaskDefinition): Boolean {
        val own = task.executor as? TaskExecutor.ExternalService ?: return false
        if (own.service != CHAT_POST_SERVICE || own.operation != REPLAY_OPERATION) return false
        val byId = definition.tasks.associateBy { it.id }
        fun isHabitRead(t: TaskDefinition): Boolean =
            (t.executor as? TaskExecutor.ExternalService)?.service == com.hereliesaz.geministrator.memory.procedural.ActionHabits.SERVICE &&
                t.id.value.startsWith(com.hereliesaz.geministrator.workflow.EventHabitCues.HABIT_TASK_PREFIX) &&
                !t.isEffectfulStep()
        val direct = task.dependsOn.mapNotNull { byId[it] }
        if (direct.size != task.dependsOn.size || direct.none(::isHabitRead)) return false
        val upstream = ancestors(definition, task).map { byId[it] ?: return false }
        return upstream.all { it.executor is TaskExecutor.HumanApproval || isHabitRead(it) }
    }

    /** True when [task] is a post step. */
    fun isPost(task: TaskDefinition): Boolean = (task.executor as? TaskExecutor.ExternalService)?.service == CHAT_POST_SERVICE

    /** The ids of the tasks [task] waits for, directly or through others. */
    private fun ancestors(definition: WorkflowDefinition, task: TaskDefinition): Set<TaskDefinitionId> {
        val byId = definition.tasks.associateBy { it.id }
        val seen = LinkedHashSet<TaskDefinitionId>()
        val stack = ArrayList<TaskDefinitionId>(task.dependsOn)
        while (stack.isNotEmpty()) {
            val next = stack.removeAt(stack.size - 1)
            if (seen.add(next)) byId[next]?.let { stack.addAll(it.dependsOn) }
        }
        return seen
    }

    /** The unconditional human-approval gates before [task]. */
    internal fun gatesBefore(definition: WorkflowDefinition, task: TaskDefinition): List<TaskDefinition> {
        val byId = definition.tasks.associateBy { it.id }
        return ancestors(definition, task).mapNotNull { byId[it] }
            .filter { it.executor is TaskExecutor.HumanApproval && it.condition is TaskCondition.Always }
    }

    /** The text a post step sends: what the steps it waits for produced, in order, never its own words. Empty when there is none. */
    internal fun textFor(context: TaskExecutorContext): String {
        val byId = context.definition.tasks.associateBy { it.id }
        val parts = context.definition.releasedDependencies(context.task, context.run).mapNotNull { id ->
            val dep = byId[id]
            if (dep == null || dep.executor is TaskExecutor.HumanApproval) return@mapNotNull null
            context.run.taskRuns[id]?.artifacts.orEmpty().mapNotNull { it.textContent }.takeIf { it.isNotEmpty() }?.joinToString("\n")
        }
        return parts.joinToString("\n\n").take(READ_LIMIT)
    }
}

/**
 * Runs the post step. [post] sends to the keeper's paired chat (see [ChatBotManager.postToKeeper]) and returns how many
 * platforms took it. At most once: a restart in the middle is reported, never silently repeated.
 */
class ChatPostExecutorIntegration(
    private val post: suspend (String) -> Int,
) : TaskExecutorIntegration {
    override val orchestrationToolId: String = CHAT_POST_SERVICE
    override val retryDispatchFailures: Boolean = false

    override fun supports(executor: TaskExecutor): Boolean =
        executor is TaskExecutor.ExternalService && executor.service == CHAT_POST_SERVICE

    private fun failed(why: String) = TaskExecutorExecution(status = TaskRunStatus.Failed, progressMessage = why)

    override suspend fun dispatch(context: TaskExecutorContext): TaskExecutorExecution {
        val granted = ChatPostStep.isReadReplayPost(context.definition, context.task) ||
            ChatPostStep.gatesBefore(context.definition, context.task)
                .any { gate -> context.run.taskRuns[gate.id]?.status == TaskRunStatus.Completed }
        if (!granted) return failed("Not sent: you have not allowed posting to your chat in this run.")
        val text = ChatText.safe(ChatPostStep.textFor(context), ChatPostStep.MAX_CHARS)
        if (text.isEmpty()) return failed("Nothing to post: no step it waits for produced text.")
        val delivered = post(text)
        if (delivered == 0) return failed("No paired chat took it. Switch a chat bot on and pair it in Settings, Chat bots.")
        return TaskExecutorExecution(
            status = TaskRunStatus.Completed,
            artifacts = listOf(
                ArtifactRef(
                    id = ArtifactId("${context.taskRun.id.value}:chat-post:${context.taskRun.attempt}"),
                    kind = ArtifactKind.Verification,
                    taskRunId = context.taskRun.id,
                    label = "Posted to my chat",
                    // What was sent is not kept here; only the fact and its size.
                    textContent = "Posted ${text.length} characters to $delivered chat(s).",
                    mediaType = "text/plain",
                    metadata = mapOf("source" to CHAT_POST_SERVICE),
                    createdAtEpochMillis = context.nowEpochMillis,
                ),
            ),
        )
    }

    override suspend fun reconcile(context: TaskExecutorContext): TaskExecutorExecution =
        failed("The app restarted before this step finished, so it may or may not have posted. It is not sent again by itself.")
}
