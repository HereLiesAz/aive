package com.hereliesaz.geministrator.remote

import com.hereliesaz.geministrator.ApplicationRuntime
import com.hereliesaz.geministrator.ApplicationRuntimeState
import com.hereliesaz.geministrator.ExternalWorkflowLaunchRequest
import com.hereliesaz.geministrator.LiveWorkflowPresentation
import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.domain.RepositorySource
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.isTerminal
import com.hereliesaz.geministrator.events.WorkflowEvent
import com.hereliesaz.geministrator.log.AppLog
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * What one host of remote requests holds between a request's arrival and the runtime: the launches waiting for the runtime, how each
 * ended, and the status and events of every live run, which the host streams to watching clients. The host hands each launch back
 * through [complete] once it started or failed, and has the bridge [follow] the runtime.
 *
 * The queue lives in memory only: it is lost with the process, holds at most [MAX_PENDING]
 * requests, and a request still queued [PENDING_TTL_MILLIS] after it arrived is dropped as expired
 * rather than launched long after the client asked. Every request ends in one [RemoteLaunchOutcome].
 *
 * While at least one client watches run events ([holdEventWatch]), each live run's timeline is read
 * too ([publishTimeline]) and becomes that run's ordered log in [runEvents].
 */
open class RemoteBridge(private val expiredMessage: String = EXPIRED_MESSAGE) {
    private val nextRequestId = AtomicLong(1)
    private val lock = Any()
    private val enqueuedAt = mutableMapOf<Long, Long>()
    private val pending = MutableStateFlow<List<ExternalWorkflowLaunchRequest>>(emptyList())
    private val statuses = MutableStateFlow<List<RemoteRunStatus>>(emptyList())
    private val outcomeEvents = MutableSharedFlow<RemoteLaunchOutcome>(
        replay = MAX_PENDING,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** The run on show and the live runs, both guarded by [lock]. */
    private var shown: LiveWorkflowPresentation? = null
    private var swarms: List<LiveWorkflowPresentation> = emptyList()
    private val events = MutableStateFlow<List<RemoteRunEventLog>>(emptyList())
    private val eventWatchCount = MutableStateFlow(0)

    /** Launch requests not yet handed to the runtime, oldest first. */
    val pendingLaunches: StateFlow<List<ExternalWorkflowLaunchRequest>> = pending.asStateFlow()

    /** Every live run and the one the runtime currently shows, which comes last; empty before any run is live. */
    val runStatuses: StateFlow<List<RemoteRunStatus>> = statuses.asStateFlow()

    /** The typed, ordered events of each run in [runStatuses], newest [RemoteRunEventLimits.RETAINED_EVENTS] of each. */
    val runEvents: StateFlow<List<RemoteRunEventLog>> = events.asStateFlow()

    /** How many clients watch [runEvents]; the host loads the runs' timelines only while this is > 0. */
    val eventWatchers: StateFlow<Int> = eventWatchCount.asStateFlow()

    /** How queued launches ended; replays the most recent [MAX_PENDING] to new collectors. */
    val outcomes: SharedFlow<RemoteLaunchOutcome> = outcomeEvents.asSharedFlow()

    /** Queues a launch and returns its id, or null when [MAX_PENDING] requests are already waiting. */
    fun enqueue(
        projectName: String,
        objective: String,
        repository: RepositoryRef?,
        nowMillis: Long = System.currentTimeMillis(),
    ): Long? = synchronized(lock) {
        pruneExpiredLocked(nowMillis)
        if (pending.value.size >= MAX_PENDING) return@synchronized null
        val request = ExternalWorkflowLaunchRequest(nextRequestId.getAndIncrement(), projectName, objective, repository)
        enqueuedAt[request.requestId] = nowMillis
        pending.update { it + request }
        request.requestId
    }

    /** Ends [requestId]: started when [failure] is null, else failed with that reason. */
    fun complete(requestId: Long, failure: String?) {
        synchronized(lock) {
            if (enqueuedAt.remove(requestId) == null) return
            pending.update { queue -> queue.filterNot { it.requestId == requestId } }
            outcomeEvents.tryEmit(RemoteLaunchOutcome(requestId, started = failure == null, error = failure))
        }
    }

    /** Drops requests queued longer than [PENDING_TTL_MILLIS], reporting each as expired. */
    fun pruneExpired(nowMillis: Long = System.currentTimeMillis()) {
        synchronized(lock) { pruneExpiredLocked(nowMillis) }
    }

    /** The recorded outcome of [requestId], while it is among the most recent [MAX_PENDING]. */
    fun outcomeOf(requestId: Long): RemoteLaunchOutcome? = outcomes.replayCache.lastOrNull { it.requestId == requestId }

    private fun pruneExpiredLocked(nowMillis: Long) {
        val expired = enqueuedAt.filterValues { nowMillis - it >= PENDING_TTL_MILLIS }.keys
        if (expired.isEmpty()) return
        expired.forEach(enqueuedAt::remove)
        pending.update { queue -> queue.filterNot { it.requestId in expired } }
        expired.sorted().forEach {
            outcomeEvents.tryEmit(RemoteLaunchOutcome(it, started = false, error = expiredMessage))
        }
    }

    /** Publishes what [runtime] shows and every live run of it, until cancelled. */
    suspend fun follow(runtime: ApplicationRuntime): Unit = coroutineScope {
        launch { runtime.state.collect { publish(it) } }
        launch { runtime.liveSwarms.collect { publishSwarms(it) } }
        launch {
            eventWatchCount.map { it > 0 }.distinctUntilChanged().collectLatest { watched ->
                if (!watched) return@collectLatest
                var read = emptyMap<WorkflowRunId, LiveWorkflowPresentation>()
                runtime.liveSwarms.collect { now ->
                    // First, so a run that just became live is known when its timeline arrives.
                    publishSwarms(now)
                    // A timeline is read again only once its run has changed.
                    now.forEach { if (read[it.run.id] != it) readTimeline(runtime, it.run.id) }
                    read = now.associateBy { it.run.id }
                }
            }
        }
    }

    private suspend fun readTimeline(runtime: ApplicationRuntime, runId: WorkflowRunId) {
        try {
            publishTimeline(runtime.loadRunTimeline(runId))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            AppLog.record("relay", "The timeline of run ${runId.value} could not be loaded: ${failure.message ?: failure::class.simpleName}")
        }
    }

    /** What the runtime shows. */
    fun publish(state: ApplicationRuntimeState) {
        val live = state as? ApplicationRuntimeState.Live ?: return
        synchronized(lock) {
            shown = live.presentation
            refreshLocked()
        }
    }

    /** Every live run ([com.hereliesaz.geministrator.ApplicationRuntime.liveSwarms]), so the ones not on show are followed too. */
    fun publishSwarms(live: List<LiveWorkflowPresentation>) {
        synchronized(lock) {
            swarms = live
            refreshLocked()
        }
    }

    private fun followedLocked(): List<LiveWorkflowPresentation> {
        val onShow = shown
        return swarms.filter { it.run.id != onShow?.run?.id } + listOfNotNull(onShow)
    }

    private fun refreshLocked() {
        val followed = followedLocked()
        statuses.value = followed.map { it.remoteStatus(shown = it === shown) }
        val ids = followed.mapTo(HashSet<String?>()) { it.run.id.value }
        events.update { logs -> logs.filter { it.runId in ids } }
    }

    private fun LiveWorkflowPresentation.remoteStatus(shown: Boolean): RemoteRunStatus {
        val tasks = run.taskRuns.values
        return RemoteRunStatus(
            runId = run.id.value,
            objective = run.objective,
            status = run.status.name,
            tasksTotal = tasks.size,
            tasksDone = tasks.count { it.status.isTerminal() },
            progressMessage = tasks.lastOrNull { it.status == TaskRunStatus.Running }?.progressMessage,
            shown = shown,
        )
    }

    /**
     * One followed run's event [timeline], in order. A timeline of any other run (it was let go
     * while it loaded) is ignored.
     */
    fun publishTimeline(timeline: List<WorkflowEvent>) {
        val runId = timeline.firstOrNull()?.workflowRunId ?: return
        synchronized(lock) {
            val presentation = followedLocked().firstOrNull { it.run.id == runId } ?: return
            events.update { logs ->
                val before = logs.firstOrNull { it.runId == runId.value }
                val after = (before ?: RemoteRunEventLog.EMPTY).advance(presentation.run, presentation.definition, timeline)
                if (before == null) logs + after else logs.map { if (it === before) after else it }
            }
        }
    }

    /** Marks one client as watching [runEvents]; call the returned function, once, when it stops. */
    fun holdEventWatch(): () -> Unit {
        eventWatchCount.update { it + 1 }
        val released = AtomicBoolean(false)
        return { if (released.compareAndSet(false, true)) eventWatchCount.update { it - 1 } }
    }

    companion object {
        const val MAX_PENDING = 10
        const val PENDING_TTL_MILLIS = 60 * 60 * 1000L
        const val EXPIRED_MESSAGE = "The Aive was not opened within an hour, so the launch expired"
    }
}

/** How a queued launch ended: [started], or not with [error] saying why. */
data class RemoteLaunchOutcome(
    val requestId: Long,
    val started: Boolean,
    val error: String?,
)

/** One run as a watching client is told of it. */
data class RemoteRunStatus(
    val runId: String,
    val objective: String,
    val status: String,
    val tasksTotal: Int,
    val tasksDone: Int,
    val progressMessage: String?,
    /** Whether this is the run The Aive is showing; the others go on in the background. */
    val shown: Boolean = true,
)

/** Each status that is new or differs from the one last sent for its run, in the list's order. */
fun Flow<List<RemoteRunStatus>>.changedStatuses(): Flow<RemoteRunStatus> = flow {
    var sent = emptyMap<String, RemoteRunStatus>()
    collect { now ->
        now.forEach { if (sent[it.runId] != it) emit(it) }
        sent = now.associateBy { it.runId }
    }
}

/** What a remote request can do; [RelayHostRouter] is tested against a fake of this. */
interface RemoteActions {
    /** Runs [prompt] headless; throws with a user-facing message when it cannot. */
    suspend fun prompt(prompt: String, providerId: String?, model: String?): String

    /**
     * Queues a workflow for the runtime and returns its launch id; throws
     * [IllegalArgumentException] with a user-facing message when the request is invalid, or
     * [IllegalStateException] when the queue is full.
     */
    fun launchWorkflow(projectName: String?, objective: String?, repositoryUrl: String?): Long
}

/** Validates a launch request, then queues it with [enqueue] (which returns null when full). */
fun queueRemoteLaunch(
    projectName: String?,
    objective: String?,
    repositoryUrl: String?,
    enqueue: (projectName: String, objective: String, repository: RepositoryRef?) -> Long?,
): Long {
    val cleanObjective = objective?.trim().orEmpty()
    val cleanProjectName = projectName?.trim().orEmpty()
    val url = repositoryUrl?.takeIf(String::isNotBlank)
    val repository = gitHubRepositoryRef(url)
    require(cleanObjective.isNotEmpty()) { "Objective is required" }
    require(cleanProjectName.isNotEmpty()) { "Project name is required" }
    require(url == null || repository != null) { "Only https://github.com/owner/name repositories are supported" }
    return enqueue(cleanProjectName, cleanObjective, repository)
        ?: error("${RemoteBridge.MAX_PENDING} launches are already waiting")
}

/** `https://github.com/owner/name[.git]` as a [RepositoryRef]; null for anything else. */
fun gitHubRepositoryRef(url: String?): RepositoryRef? {
    val match = Regex("""^https://github\.com/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+?)(?:\.git)?/?$""")
        .find(url?.trim().orEmpty()) ?: return null
    val (owner, name) = match.destructured
    return RepositoryRef(owner = owner, name = name, source = RepositorySource.GitHub, remoteUrl = "https://github.com/$owner/$name")
}
