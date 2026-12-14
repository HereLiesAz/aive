package com.hereliesaz.aive

import kotlin.test.Test
import kotlin.test.assertEquals

/** A start-up line says when, how long since the last step, which thread, and what. */
class StartupTraceTest {
    @Test
    fun aLineNamesTheTimeTheGapTheThreadAndTheStep() {
        assertEquals("+826 ms (+120) [main] setContent next", StartupTrace.line(826, 120, "main", "setContent next"))
        assertEquals("+5 ms (+0) [DefaultDispatcher-worker-1] memory runtime: building", StartupTrace.line(5, 0, "DefaultDispatcher-worker-1", "memory runtime: building"))
    }
}
