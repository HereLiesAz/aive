package com.hereliesaz.geministrator.orchestration

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RunPlanningContextsTest {
    @Test
    fun aLiveRunFindsItsPlannerAndReviewerAndAnEndedRunDropsThem() {
        val contexts = RunPlanningContexts<String, String>()
        contexts.retain("r1", "planner", "reviewer")
        assertNull(contexts.lookup("r2") { true })
        assertEquals("planner" to "reviewer", contexts.lookup("r1") { true })
        assertNull(contexts.lookup("r1") { false })
        assertNull(contexts.lookup("r1") { true }) // dropped for good once it had ended
    }
}
