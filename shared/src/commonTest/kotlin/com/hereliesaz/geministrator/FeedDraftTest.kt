package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.WorkflowRunId
import kotlin.test.Test
import kotlin.test.assertEquals

class FeedDraftTest {
    @Test
    fun keptUntilTheLaunchItCameFromShowsANewRun() {
        val draft = FeedDraft()
        draft.forRun(WorkflowRunId("one"))
        draft.objective = "Tidy the parser"
        draft.requireReview = true

        draft.forRun(null)
        draft.forRun(WorkflowRunId("one"))
        assertEquals("Tidy the parser", draft.objective)
        assertEquals(true, draft.requireReview)

        draft.forRun(WorkflowRunId("two"))
        assertEquals("", draft.objective)
        assertEquals(false, draft.requireReview)
    }
}
