package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.events.UiEventRecorded
import com.hereliesaz.geministrator.events.WorkflowEvent
import com.hereliesaz.geministrator.events.WorkflowEventSink
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/*
 * The writer and reader of a run's UI-event records (docs/RUST-ENGINE-RUNLOOP.md, default 55). Anything that shows something
 * in the spatial world for a run (a bridge card, a pin-on-touch, a keeper widget) records it here; the record is generic: a
 * kind, a JSON object payload and a position. Rust (`aive_core::workflow::ui_journal`) decides what a well-formed record is.
 */

/** The canonical text Rust keeps for a record; throws [IllegalArgumentException] for a bad kind, payload or position. */
internal expect fun encodeUiRecord(seq: Long, tick: Long, kind: String, payloadJson: String, x: Double, y: Double): String

/**
 * Writes [runId]'s UI records to [sink], numbered from [firstSeq] (the count already stored for the run). [tickOf] answers the
 * run journal's position now: how many run events have been written.
 */
class UiEventJournal(
    private val runId: WorkflowRunId,
    private val sink: WorkflowEventSink,
    private val tickOf: suspend () -> Long,
    private val nowEpochMillis: () -> Long,
    firstSeq: Long = 0,
) {
    private val mutex = Mutex()
    private var next = firstSeq

    /** Records that [kind] happened at ([x], [y]) with [payloadJson]; returns the record written. Nothing is written if it is refused. */
    suspend fun record(kind: String, payloadJson: String, x: Double, y: Double): UiEventRecorded = mutex.withLock {
        val tick = tickOf()
        encodeUiRecord(next, tick, kind, payloadJson, x, y)
        val event = UiEventRecorded(runId, next, tick, kind, payloadJson, x, y, nowEpochMillis())
        sink.append(event)
        next += 1
        event
    }
}

/** The UI records among [this] run's events, in their own order. */
fun List<WorkflowEvent>.uiRecords(): List<UiEventRecorded> = filterIsInstance<UiEventRecorded>().sortedBy { it.seq }

/** What the world had shown by [tick]: the records written at or before it. */
fun List<UiEventRecorded>.upTo(tick: Long): List<UiEventRecorded> = filter { it.tick <= tick }
