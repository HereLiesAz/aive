package com.hereliesaz.geministrator.scheduling

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/*
 * Small work does not wait behind long work (docs/architecture/SCHEDULING.md). A thing that can do one job at a time (an on-device model, say)
 * is guarded by a PriorityGate instead of a plain lock: when the job in hand finishes, the next one is the most urgent waiting, not simply
 * the longest waiting.
 */

/** How urgent a piece of work is: what a person is waiting on, ordinary work, or long background work. */
enum class WorkClass { Interactive, Quick, Heavy }

/** Carries the [WorkClass] of the work a coroutine is doing; set with [withWorkClass]. */
class WorkClassContext(val workClass: WorkClass) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<WorkClassContext>
}

/** The class of the work this coroutine is doing: [WorkClass.Quick] when nobody said. */
suspend fun currentWorkClass(): WorkClass = coroutineContext[WorkClassContext]?.workClass ?: WorkClass.Quick

/** Runs [block] as [workClass] work. */
suspend fun <T> withWorkClass(workClass: WorkClass, block: suspend () -> T): T = withContext(WorkClassContext(workClass)) { block() }

/**
 * One holder at a time, like a lock, but the next holder is the most urgent waiter (interactive, then quick, then heavy; the one that has waited
 * longest within a class). So that heavy work cannot wait for ever behind a stream of urgent work, a waiter that has waited [maxWaitMillis] goes
 * ahead of the rest, the oldest first. A holder is never interrupted: a long job in hand still finishes.
 */
@OptIn(ExperimentalTime::class)
class PriorityGate(
    /** How many may hold it at once: 1 for a model that can do one thing at a time, the core count for a pool of threads. */
    private val permits: Int = 1,
    private val maxWaitMillis: Long = DEFAULT_MAX_WAIT_MILLIS,
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private class Waiter(val workClass: WorkClass, val since: Long, val turn: CompletableDeferred<Unit>)

    init {
        require(permits >= 1) { "A gate needs at least one permit" }
    }

    private val lock = Mutex()
    private var free = permits
    private val waiting = ArrayList<Waiter>()

    /** Runs [block] once it is this caller's turn, as the work class the caller's coroutine carries. */
    suspend fun <T> withPermit(block: suspend () -> T): T {
        acquire(currentWorkClass())
        try {
            return block()
        } finally {
            withContext(NonCancellable) { lock.withLock { passOn() } }
        }
    }

    private suspend fun acquire(workClass: WorkClass) {
        var waiter: Waiter? = null
        lock.withLock {
            if (free > 0) free-- else waiter = Waiter(workClass, clock(), CompletableDeferred()).also { waiting += it }
        }
        val mine = waiter ?: return
        try {
            mine.turn.await()
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) {
                lock.withLock {
                    // Still waiting: leave the line. Already given the turn as it was cancelled: hand it on.
                    if (!waiting.remove(mine)) passOn()
                }
            }
            throw cancelled
        }
    }

    /** The turn goes to the most urgent waiter, or a permit is free again. Called with [lock] held. */
    private fun passOn() {
        val next = pick()
        if (next == null) {
            free++
        } else {
            waiting.remove(next)
            next.turn.complete(Unit)
        }
    }

    private fun pick(): Waiter? {
        if (waiting.isEmpty()) return null
        val now = clock()
        waiting.filter { now - it.since >= maxWaitMillis }.minByOrNull { it.since }?.let { return it }
        return waiting.minWithOrNull(compareBy<Waiter> { it.workClass.ordinal }.thenBy { it.since })
    }

    companion object {
        const val DEFAULT_MAX_WAIT_MILLIS: Long = 60_000L
    }
}
