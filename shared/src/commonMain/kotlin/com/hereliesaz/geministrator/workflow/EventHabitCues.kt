package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.events.WorkflowEvent
import com.hereliesaz.geministrator.memory.EventCues
import com.hereliesaz.geministrator.memory.MemoryRuntimeBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The engine as a second reader of the cue cloud (macro-capture design, section 5): a session event, not an agent, recalls an
 * action habit. [MemoryRuntimeBridge.eventCueSink] reads the event's cue text ([EventCues.cueTextOf]) against the habits that
 * have formed and answers the references of the ones it recalls. Each becomes a [HabitChoice] chosen by the event, which
 * [HabitLiveFiring] acts on exactly as it does for a choice an agent wrote: the step is added behind its own approval task (or
 * with none, for a habit whose every use ran ungated or whose continued use the keeper approved), after the task the event is
 * about, and only once that task is finished.
 *
 * Once per event and habit: the key is the event's own identity and the reference, so a repeated report of the same event, or
 * the story line the firing itself writes, does not fire a habit twice. An event that names no task has nothing to follow: it is
 * not acted on. A launch path for a macro with no workflow run is not built; text-only macros would post to chat.
 * It never fails an append and never changes the run.
 */
class EventHabitCues(
    private val read: () -> (suspend (WorkflowEvent) -> List<String>)? = { MemoryRuntimeBridge.eventCueSink },
) {
    private val lock = Mutex()
    private val queued = mutableListOf<HabitChoice>()
    private val seen = LinkedHashSet<String>()

    suspend fun onEvent(event: WorkflowEvent) {
        val sink = read() ?: return
        val taskId = EventCues.stringOf(event, TASK_KEY)?.takeIf(String::isNotBlank) ?: return
        val refs = try {
            sink(event)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
        if (refs.isEmpty()) return
        val identity = "${event::class.simpleName}:${event.workflowRunId.value}:$taskId:${event.occurredAtEpochMillis}"
        lock.withLock {
            for (ref in refs.distinct().take(MAX_REFS)) {
                if (!seen.add("$identity|$ref")) continue
                while (seen.size > MAX_SEEN) seen.remove(seen.first())
                if (queued.size < MAX_QUEUED) {
                    queued += HabitChoice(event.workflowRunId, TaskDefinitionId(taskId), "event:${event::class.simpleName}", ref)
                }
            }
        }
    }

    /**
     * Puts back a choice whose task has not finished yet: the event (an artifact, a failure) can come while the task still runs,
     * and a choice is acted on only once its task is complete. Kept until then, never dropped by one cycle.
     */
    suspend fun requeue(choice: HabitChoice) = lock.withLock { if (queued.size < MAX_QUEUED) queued += choice }

    /** The choices events made that nobody has acted on yet; each is returned once. */
    suspend fun take(): List<HabitChoice> = lock.withLock { queued.toList().also { queued.clear() } }

    companion object {
        const val TASK_KEY = "taskDefinitionId"
        private const val MAX_REFS = 3
        private const val MAX_QUEUED = 16
        private const val MAX_SEEN = 1_000

        /** The one the app's event sink feeds. */
        val Shared = EventHabitCues()
    }
}
