package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.events.WorkflowEvent
import com.hereliesaz.geministrator.memory.EventCues
import com.hereliesaz.geministrator.memory.MemoryRuntimeBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The engine as a second reader of the cue cloud (macro-capture design, section 5): a session event, not an agent, recalls an
 * action habit. [MemoryRuntimeBridge.eventCueSink] reads the event's cue text ([EventCues.nativeCueTextOf]) against the habits that
 * have formed and answers the references of the ones it recalls. Each becomes a [HabitChoice] chosen by the event, which
 * [HabitLiveFiring] acts on exactly as it does for a choice an agent wrote: the step is added behind its own approval task (or
 * with none, for a habit whose every use ran ungated or whose continued use the keeper approved), after the task the event is
 * about, and only once that task is finished.
 *
 * Once per event and habit: the key is the event's own identity and the reference, so a repeated report of the same event, or
 * the story line the firing itself writes, does not fire a habit twice. An event that names no task has nothing to follow, and an
 * event of a run that has already finished has nothing to be added to (and neither has a keeper's message, which is a cue too): each becomes a [HabitLaunch] instead, which
 * `ApplicationRuntime` acts on once no run is unfinished, by starting a minimal run of that one habit's step ([HabitLaunching]):
 * behind its approval task unless every earlier use ran ungated or the keeper approved its continued use, exactly as an added
 * step is. A task a habit itself added (its id starts with [HABIT_TASK_PREFIX]) is never a source of cues: a macro's own events
 * do not call another macro up.
 * It never fails an append and never changes the run.
 */
class EventHabitCues(
    private val read: () -> (suspend (WorkflowEvent) -> List<String>)? = { MemoryRuntimeBridge.eventCueSink },
    private val readText: () -> (suspend (workflowId: String, text: String) -> List<String>)? = { MemoryRuntimeBridge.textCueSink },
) {
    private val lock = Mutex()
    private val queued = mutableListOf<HabitChoice>()
    private val launches = mutableListOf<HabitLaunch>()
    private val seen = LinkedHashSet<String>()

    suspend fun onEvent(event: WorkflowEvent) {
        val sink = read() ?: return
        val taskId = EventCues.stringOf(event, TASK_KEY)?.takeIf(String::isNotBlank)
        if (taskId != null && taskId.startsWith(HABIT_TASK_PREFIX)) return
        val refs = try {
            sink(event)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
        if (refs.isEmpty()) return
        val identity = "${event::class.simpleName}:${event.workflowRunId.value}:${taskId.orEmpty()}:${event.occurredAtEpochMillis}"
        lock.withLock {
            for (ref in refs.distinct().take(MAX_REFS)) {
                if (!seen.add("$identity|$ref")) continue
                while (seen.size > MAX_SEEN) seen.remove(seen.first())
                if (taskId == null) {
                    if (launches.size < MAX_QUEUED) launches += HabitLaunch(event.workflowRunId, "event:${event::class.simpleName}", ref, event.occurredAtEpochMillis)
                } else if (queued.size < MAX_QUEUED) {
                    queued += HabitChoice(event.workflowRunId, TaskDefinitionId(taskId), "event:${event::class.simpleName}", ref)
                }
            }
        }
    }

    /**
     * A message the keeper sent to an agent of [runId], read as a cue the way an event is: it names no task, so a habit it recalls is
     * a [HabitLaunch] (source `keeper`), not a step added after one. Once per message and habit. Never fails the send.
     */
    suspend fun onKeeperMessage(runId: WorkflowRunId, text: String, atEpochMillis: Long) {
        val sink = readText() ?: return
        if (text.isBlank()) return
        val refs = try {
            sink(runId.value, text.take(EventCues.MAX_CHARS))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
        if (refs.isEmpty()) return
        val identity = "keeper:${runId.value}:${text.hashCode()}:$atEpochMillis"
        lock.withLock {
            for (ref in refs.distinct().take(MAX_REFS)) {
                if (!seen.add("$identity|$ref")) continue
                while (seen.size > MAX_SEEN) seen.remove(seen.first())
                if (launches.size < MAX_QUEUED) launches += HabitLaunch(runId, "keeper", ref, atEpochMillis)
            }
        }
    }

    /** Turns a choice that has nothing to follow (its run finished) into a launch of its own, once. */
    suspend fun launchInstead(choice: HabitChoice, atEpochMillis: Long) = lock.withLock {
        if (launches.size < MAX_QUEUED) launches += HabitLaunch(choice.runId, choice.roleId, choice.ref, atEpochMillis)
    }

    /** Puts back a launch that must wait for the run on screen to finish. */
    suspend fun requeueLaunch(launch: HabitLaunch) = lock.withLock { if (launches.size < MAX_QUEUED) launches += launch }

    /** The launches events made that nobody has acted on yet; each is returned once. */
    suspend fun takeLaunches(): List<HabitLaunch> = lock.withLock { launches.toList().also { launches.clear() } }

    /**
     * Puts back a choice whose task has not finished yet: the event (an artifact, a failure) can come while the task still runs,
     * and a choice is acted on only once its task is complete. Kept until then, never dropped by one cycle.
     */
    suspend fun requeue(choice: HabitChoice) = lock.withLock { if (queued.size < MAX_QUEUED) queued += choice }

    /** The choices events made that nobody has acted on yet; each is returned once. */
    suspend fun take(): List<HabitChoice> = lock.withLock { queued.toList().also { queued.clear() } }

    companion object {
        const val TASK_KEY = "taskDefinitionId"

        /** A habit reference as it can appear in a task id: its name made safe, and for a sequence (many long names) a short hash of them. */
        fun refTag(ref: String): String =
            if (ref.startsWith(com.hereliesaz.geministrator.memory.procedural.HabitSequences.REF_PREFIX)) "seq-" + ref.hashCode().toUInt().toString(16)
            else ref.removePrefix("proc:").map { if (it.isLetterOrDigit() || it == '.' || it == '_') it else '-' }.joinToString("")

        /** The id prefix of every task a habit adds to a run ([HabitLiveFiring], [HabitLaunching]). */
        const val HABIT_TASK_PREFIX = "habit-"
        private const val MAX_REFS = 3
        private const val MAX_QUEUED = 16
        private const val MAX_SEEN = 1_000

        /** The one the app's event sink feeds. */
        val Shared = EventHabitCues()
    }
}

/**
 * An action habit an event recalled that has no run to be added to: [runId] is the run the event belongs to (whose lineage
 * holds the habit), [source] says what recalled it, [atEpochMillis] is when the event happened (a launch waiting longer than
 * [HabitLaunching.MAX_WAIT_MILLIS] for the run on screen to finish is dropped, like a trigger event that waited too long).
 */
data class HabitLaunch(val runId: WorkflowRunId, val source: String, val ref: String, val atEpochMillis: Long)
