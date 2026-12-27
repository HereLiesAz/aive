package com.hereliesaz.geministrator.providers.cli

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class CliRuntimeGateTest {
    @Test
    fun runsGoSideBySideUpToTheLimitAndRemovalWaitsForThemAll() = runTest {
        val gate = CliRuntimeGate(maxRuns = 2)
        val release = CompletableDeferred<Unit>()
        var inside = 0
        var removed = 0
        repeat(3) { launch { gate.run { inside++; release.await() } } }
        runCurrent()
        assertEquals(2, inside)
        launch { gate.alone { removed++ } }
        runCurrent()
        assertEquals(0, removed)
        release.complete(Unit)
        runCurrent()
        assertEquals(3, inside)
        assertEquals(1, removed)
    }

    @Test
    fun installsTakeTurnsAndDoNotStopRuns() = runTest {
        val gate = CliRuntimeGate()
        val release = CompletableDeferred<Unit>()
        var installing = 0
        var ran = 0
        repeat(2) { launch { gate.install { installing++; release.await() } } }
        launch { gate.run { ran++ } }
        runCurrent()
        assertEquals(1, installing)
        assertEquals(1, ran)
        release.complete(Unit)
    }
}
