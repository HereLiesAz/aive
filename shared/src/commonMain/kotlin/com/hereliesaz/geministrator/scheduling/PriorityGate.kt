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
 * One holder at a time, like a lock, but the next holder is the weightiest waiter: each waiter's weight is its class (interactive, then quick, then heavy)
 * plus the time it has spent in the queue, so what has waited grows heavier and a long wait can outweigh a higher class. So that heavy work cannot wait for ever behind a stream of urgent work, a waiter that has waited [maxWaitMillis] goes
 * ahead of the rest, the oldest first. A holder is never interrupted: a long job in hand still finishes.
 */
@OptIn(ExperimentalTime::class)
class PriorityGate(
    /** How many may hold it at once: 1 for a model that can do one thing at a time, the core count for a pool of threads. */
    private val permits: Int = 1,
    private val maxWaitMillis: Long = DEFAULT_MAX_WAIT_MILLIS,
    /** How long a waiter must wait to gain one whole class of weight: a heavy job that has waited twice this is as weighty as a fresh interactive one. */
    private val ageStepMillis: Long = DEFAULT_AGE_STEP_MILLIS,
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    internal class Waiter(val workClass: WorkClass, val since: Long, val turn: CompletableDeferred<Unit>)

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
        // Weight = what the class is worth + what the time in the queue has added; the heaviest goes first, the longest waiting on a tie.
        return waiting.maxWithOrNull(compareBy<Waiter> { weight(it, now) }.thenByDescending { it.since })
    }

    /** The weight of a waiter at [now]: its class (interactive 2, quick 1, heavy 0) plus one for every [ageStepMillis] it has waited. */
    internal fun weight(waiter: Waiter, now: Long): Double =
        (WorkClass.entries.size - 1 - waiter.workClass.ordinal) + (now - waiter.since).coerceAtLeast(0) / ageStepMillis.toDouble()

    companion object {
        const val DEFAULT_MAX_WAIT_MILLIS: Long = 60_000L
        const val DEFAULT_AGE_STEP_MILLIS: Long = 20_000L
    }
}
