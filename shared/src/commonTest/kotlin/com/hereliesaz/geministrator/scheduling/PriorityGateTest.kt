package com.hereliesaz.geministrator.scheduling

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class PriorityGateTest {
    @Test
    fun theMostUrgentWaiterGoesNextNotTheLongestWaiting() = runTest {
        val gate = PriorityGate(clock = { 0L })
        val order = mutableListOf<String>()
        val release = CompletableDeferred<Unit>()
        val holder = launch { gate.withPermit { release.await() } }
        advanceUntilIdle()
        val heavy = launch { withWorkClass(WorkClass.Heavy) { gate.withPermit { order += "heavy" } } }
        advanceUntilIdle()
        val interactive = launch { withWorkClass(WorkClass.Interactive) { gate.withPermit { order += "interactive" } } }
        advanceUntilIdle()
        release.complete(Unit)
        advanceUntilIdle()
        holder.join(); heavy.join(); interactive.join()
        assertEquals(listOf("interactive", "heavy"), order)
    }

    @Test
    fun aWaiterThatHasWaitedTooLongGoesAheadEvenIfHeavy() = runTest {
        var now = 0L
        val gate = PriorityGate(maxWaitMillis = 1_000L, clock = { now })
        val order = mutableListOf<String>()
        val release = CompletableDeferred<Unit>()
        val holder = launch { gate.withPermit { release.await() } }
        advanceUntilIdle()
        val heavy = launch { withWorkClass(WorkClass.Heavy) { gate.withPermit { order += "heavy" } } }
        advanceUntilIdle()
        now = 5_000L
        val interactive = launch { withWorkClass(WorkClass.Interactive) { gate.withPermit { order += "interactive" } } }
        advanceUntilIdle()
        release.complete(Unit)
        advanceUntilIdle()
        holder.join(); heavy.join(); interactive.join()
        assertEquals(listOf("heavy", "interactive"), order)
    }

    @Test
    fun severalPermitsLetThatManyRunAtOnce() = runTest {
        val gate = PriorityGate(permits = 2, clock = { 0L })
        val running = mutableListOf<String>()
        val release = CompletableDeferred<Unit>()
        val jobs = listOf("a", "b", "c").map { name ->
            async { gate.withPermit { running += name; release.await() } }
        }
        advanceUntilIdle()
        assertEquals(listOf("a", "b"), running)
        release.complete(Unit)
        advanceUntilIdle()
        jobs.forEach { it.await() }
        assertEquals(listOf("a", "b", "c"), running)
    }

    @Test
    fun aCancelledWaiterLeavesTheLineAndTheNextStillGoes() = runTest {
        val gate = PriorityGate(clock = { 0L })
        val order = mutableListOf<String>()
        val release = CompletableDeferred<Unit>()
        val holder = launch { gate.withPermit { release.await() } }
        advanceUntilIdle()
        val dropped = launch { gate.withPermit { order += "dropped" } }
        advanceUntilIdle()
        val kept = launch { gate.withPermit { order += "kept" } }
        advanceUntilIdle()
        dropped.cancel()
        advanceUntilIdle()
        release.complete(Unit)
        advanceUntilIdle()
        holder.join(); kept.join()
        assertEquals(listOf("kept"), order)
    }

    @Test
    fun timeInTheQueueAddsWeightSoALongWaitCanOutweighAHigherClass() = runTest {
        var now = 0L
        val gate = PriorityGate(maxWaitMillis = 1_000_000L, ageStepMillis = 1_000L, clock = { now })
        val order = mutableListOf<String>()
        val release = CompletableDeferred<Unit>()
        val holder = launch { gate.withPermit { release.await() } }
        advanceUntilIdle()
        val heavy = launch { withWorkClass(WorkClass.Heavy) { gate.withPermit { order += "heavy" } } }
        advanceUntilIdle()
        now = 3_000L // heavy has gained 3; a fresh interactive is worth 2
        val interactive = launch { withWorkClass(WorkClass.Interactive) { gate.withPermit { order += "interactive" } } }
        advanceUntilIdle()
        release.complete(Unit)
        advanceUntilIdle()
        holder.join(); heavy.join(); interactive.join()
        assertEquals(listOf("heavy", "interactive"), order)
    }
}
