package com.hereliesaz.geministrator.telemetry

import com.hereliesaz.geministrator.appLog
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.persistence.WorkflowEventRepository
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Turns finished runs into OTLP traces (docs/architecture/OBSERVABILITY.md). It watches the
 * runs the runtime publishes; when one ends, it reads that run's event journal, derives its
 * spans and hands them to the exporter's queue. Nothing here runs inside an engine cycle, and
 * nothing happens while export is off.
 */
class WorkflowTraceExport(
    val store: TraceExportSettingsStore,
    exporterFactory: (() -> TraceExportSettings) -> OtlpTraceExporter = { settings ->
        OtlpTraceExporter(defaultHttpClient(), settings)
    },
) {
    private val exporter: OtlpTraceExporter by lazy { exporterFactory(store::load) }
    private var worker: Job? = null
    private val guard = Mutex()
    private val inFlight = mutableMapOf<String, PendingTrace>()

    /** One run's trace on its way out: how many of its spans no batch has accounted for, and whether any were lost. */
    private class PendingTrace(val runId: String, var outstanding: Int = 0, var lost: Boolean = false)

    /**
     * Accounts for a delivered batch. A run is marked exported once every span of its trace was delivered or refused for good
     * (a refusal is not retried); if any gave up, never started or was dropped, the run is freed to be sent again.
     */
    internal suspend fun batchFinished(spans: List<OtelSpan>, outcome: OtlpExportOutcome) {
        account(spans, lost = outcome != OtlpExportOutcome.Sent && outcome != OtlpExportOutcome.Rejected)
    }

    private suspend fun account(spans: List<OtelSpan>, lost: Boolean) {
        guard.withLock {
            spans.groupingBy(OtelSpan::traceId).eachCount().forEach { (traceId, count) ->
                val pending = inFlight[traceId] ?: return@forEach
                pending.outstanding -= count
                if (lost) pending.lost = true
                if (pending.outstanding > 0) return@forEach
                if (!pending.lost) store.markExported(pending.runId)
                inFlight -= traceId
            }
        }
    }

    /** Watches [runs] in [scope] until it is cancelled. Each run is exported at most once. */
    fun attach(
        scope: CoroutineScope,
        runs: Flow<WorkflowRun?>,
        events: WorkflowEventRepository,
    ): Job = scope.launch {
        runs.collect { run ->
            if (run == null) return@collect
            try {
                exportIfFinished(scope, run, events)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                // Trace export is best effort and must never disturb the runtime.
            }
        }
    }

    internal suspend fun exportIfFinished(
        scope: CoroutineScope,
        run: WorkflowRun,
        events: WorkflowEventRepository,
    ): Boolean {
        val spans = spansIfDue(run, events) ?: return false
        exporter.onBatchFinished = ::batchFinished
        if (worker?.isActive != true) worker = scope.launch { exporter.run() }
        // A trace longer than the whole queue can never go out whole: its newest spans are sent and the run then counts as done.
        val fitting = spans.takeLast(exporter.maxQueuedSpans)
        if (fitting.size < spans.size) {
            appLog("TraceExport", "${spans.size - fitting.size} spans of run ${run.id.value} left out: more than the queue holds")
            account(spans.take(spans.size - fitting.size), lost = false)
        }
        val dropped = exporter.enqueue(fitting)
        if (dropped.isNotEmpty()) {
            appLog("TraceExport", "${dropped.size} queued spans dropped to make room; their runs will be sent again")
            account(dropped, lost = true)
        }
        return true
    }

    /** The run's spans when it has ended since export was turned on and was not sent before; otherwise null. */
    internal suspend fun spansIfDue(run: WorkflowRun, events: WorkflowEventRepository): List<OtelSpan>? {
        if (!run.status.isFinished()) return null
        val settings = store.load()
        if (settings.activeTracesUrl() == null) return null
        val enabledAt = settings.enabledAtEpochMillis ?: return null
        if (run.updatedAtEpochMillis < enabledAt) return null
        val runId = run.id.value
        if (store.isExported(runId)) return null
        // Recorded as exported only once a batch carrying it was delivered (see batchFinished).
        val traceId = traceIdFor(runId)
        val pending = PendingTrace(runId)
        val claimed = guard.withLock {
            if (traceId in inFlight) false else { inFlight[traceId] = pending; true }
        }
        if (!claimed) return null
        var spans = emptyList<OtelSpan>()
        try {
            spans = WorkflowTraceBuilder.build(events.forRun(run.id), settings.contentPolicy)
        } finally {
            guard.withLock { if (spans.isEmpty()) inFlight -= traceId else pending.outstanding = spans.size }
        }
        return spans.takeIf { it.isNotEmpty() }
    }

    companion object {
        /** The app's instance, on the app's settings. Created on first use. */
        val durable: WorkflowTraceExport by lazy { WorkflowTraceExport(TraceExportSettingsStore()) }

        private fun defaultHttpClient(): HttpClient = HttpClient {
            followRedirects = false
            install(HttpTimeout) {
                requestTimeoutMillis = 30_000L
                connectTimeoutMillis = 10_000L
                // OkHttp's own read timeout is 10 s unless set, which cut a slow answer off before the request timeout; they agree.
                socketTimeoutMillis = 30_000L
            }
        }
    }
}

private fun WorkflowRunStatus.isFinished(): Boolean = when (this) {
    WorkflowRunStatus.Completed, WorkflowRunStatus.Failed, WorkflowRunStatus.Cancelled -> true
    WorkflowRunStatus.Created, WorkflowRunStatus.Running, WorkflowRunStatus.AwaitingHuman -> false
}
