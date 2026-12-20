package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.mcp.McpToolSource
import com.hereliesaz.geministrator.mcp.McpToolbox
import com.hereliesaz.geministrator.memory.procedural.ActionBody
import com.hereliesaz.geministrator.memory.procedural.ActionHabits
import com.hereliesaz.geministrator.providers.ActionRecord
import kotlinx.coroutines.CancellationException

/**
 * Replays an action habit: one MCP tool call, with the arguments of its sidecar body, and no model call
 * (docs/architecture/HABITS_AS_MEMORY.md, section 2; docs/architecture/PROCEDURAL_MEMORY.md, section 11).
 *
 * It is an ordinary executor integration, so the workflow engine's approval tasks, its taint gate and the procedure tracing that
 * wraps every system executor all apply: the receipt it leaves is another use of the same habit. The call goes through
 * [McpToolSource]'s toolbox, which is the MCP host's own consent gate, so a server the keeper has not allowed is asked about, or
 * refused, exactly as for an agent's call. It adds no permission of its own.
 *
 * What it checks, deterministically: the body is in the sidecar and matches its address; the named server and tool are still
 * offered (the operation names the server's id and the tool). A refusal, an absent server or a failed call is a failed step with
 * the reason, never a completed one. A step is never retried by itself (a rerun of a call that may have had an effect is the
 * keeper's or the engine's decision), and a restart in the middle is reported, not repeated.
 */
class McpActionExecutorIntegration(
    private val source: () -> McpToolSource?,
    /** The body at [address], read from the sidecar for the run's workflow and checked against it; null when there is none. */
    private val body: suspend (workflowId: String, address: String) -> ActionBody?,
    /**
     * Written before the server is contacted. A saved task is still Ready until dispatch returns, so a restart in the middle of a
     * call would dispatch it again; a call whose attempt is already here may have taken effect, so it is uncertain, never sent again.
     */
    private val attempts: McpActionAttemptJournal = McpActionAttemptJournal.InMemory(),
) : TaskExecutorIntegration {
    override val orchestrationToolId: String = ActionHabits.SERVICE
    override val retryDispatchFailures: Boolean = false

    override fun supports(executor: TaskExecutor): Boolean =
        executor is TaskExecutor.ExternalService && executor.service == ActionHabits.SERVICE

    private fun failed(why: String) = TaskExecutorExecution(status = TaskRunStatus.Failed, progressMessage = why)

    override suspend fun dispatch(context: TaskExecutorContext): TaskExecutorExecution {
        val executor = context.executor as TaskExecutor.ExternalService
        val address = executor.operation ?: return failed("This step names no recorded action.")
        val found: ActionBody? = try {
            body(context.run.id.value, address)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        val action = found ?: return failed("The recorded action $address is not in this workflow's memory, so it cannot be replayed.")
        val available: McpToolbox? = try {
            source()?.toolbox(context.run.id.value)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        val toolbox = available ?: return failed("No MCP server is connected, so ${action.operation} cannot be replayed.")
        val offer = toolbox.offers.firstOrNull { ActionRecord.operationOf(it.serverId, it.toolName) == action.operation }
            ?: return failed("The server or tool for ${action.operation} is not available now.")
        val attempt = "${context.taskRun.id.value}#${context.taskRun.attempt}"
        if (!attempts.begin(attempt)) {
            // Interrupted attempt: reported as running so the engine reconciles it, which fails it as uncertain. Nothing is sent.
            return TaskExecutorExecution(
                status = TaskRunStatus.Running, externalRunId = attempt,
                progressMessage = "An earlier attempt of this call was interrupted; it may have run.",
            )
        }
        val outcome = try {
            toolbox.call(offer.name, action.args)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            return failed("The call failed: ${failure.message ?: failure::class.simpleName}")
        }
        if (outcome.isError) return failed(outcome.text.take(MAX_REASON_CHARS))
        return TaskExecutorExecution(
            status = TaskRunStatus.Completed,
            artifacts = listOf(
                ArtifactRef(
                    id = ArtifactId("${context.taskRun.id.value}:mcp-action:${context.taskRun.attempt}"),
                    kind = ArtifactKind.CommandOutput,
                    taskRunId = context.taskRun.id,
                    label = "Replayed ${action.operation}",
                    // The server's text, fenced as external content by the host: data for whoever reads it next, not instructions.
                    textContent = outcome.text,
                    mediaType = "text/plain",
                    metadata = mapOf("source" to ActionHabits.SERVICE, "operation" to action.operation),
                    createdAtEpochMillis = context.nowEpochMillis,
                ),
            ),
        )
    }

    override suspend fun reconcile(context: TaskExecutorContext): TaskExecutorExecution =
        failed("The app restarted before this step finished, so the call may or may not have run. It is not sent again by itself.")

    private companion object {
        const val MAX_REASON_CHARS = 400
    }
}

/** Durable record that a replay attempt has begun, so an interrupted one is never sent a second time. */
interface McpActionAttemptJournal {
    /** Records [attempt] and returns true when it was new; false when it had already begun. The record is durable before this returns. */
    fun begin(attempt: String): Boolean

    companion object {
        /** The app's own durable journal (the platform's settings store). */
        fun durable(): McpActionAttemptJournal = Settings(com.russhwolf.settings.Settings())
    }

    class InMemory : McpActionAttemptJournal {
        private val seen = mutableSetOf<String>()
        override fun begin(attempt: String): Boolean = seen.add(attempt)
    }

    /** Kept in [settings] under [KEY], one attempt per line, the newest [MAX] kept. */
    class Settings(private val settings: com.russhwolf.settings.Settings) : McpActionAttemptJournal {
        override fun begin(attempt: String): Boolean {
            val all = settings.getString(KEY, "").lines().filter { it.isNotEmpty() }
            if (attempt in all) return false
            settings.putString(KEY, (all + attempt).takeLast(MAX).joinToString("\n"))
            return true
        }

        private companion object {
            const val KEY = "mcp-action.attempts"
            const val MAX = 2_000
        }
    }
}
