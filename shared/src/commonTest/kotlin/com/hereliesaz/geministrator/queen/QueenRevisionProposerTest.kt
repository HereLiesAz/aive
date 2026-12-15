package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.orchestration.OrchestrationRole
import com.hereliesaz.geministrator.workflow.QueenRevisionProposer
import com.hereliesaz.geministrator.workflow.WorkflowNegotiationFeedback
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QueenRevisionProposerTest {
    private val existing = listOf("a", "b")

    @Test
    fun readsStepsInOrderAndAllowsDependingOnEarlierOnes() {
        val steps = QueenRevisionProposer.parse(
            "Sure.\nSTEP: review-it | reviewer | a, b | yes | Review the output.\nstep: fix-it | engineer | review-it | no | Fix findings.",
            existing,
        )!!
        assertEquals(listOf("review-it", "fix-it"), steps.map { it.id })
        assertEquals(listOf("a", "b"), steps[0].dependsOn)
        assertTrue(steps[0].requiresHumanApproval)
        assertFalse(steps[1].requiresHumanApproval)
    }

    @Test
    fun anythingMalformedChangesNothing() {
        assertNull(QueenRevisionProposer.parse("no steps needed", existing))
        assertNull(QueenRevisionProposer.parse("STEP: a | reviewer | - | no | reuses an id", existing))
        assertNull(QueenRevisionProposer.parse("STEP: x | reviewer | zzz | no | unknown dependency", existing))
        assertNull(QueenRevisionProposer.parse("STEP: x | reviewer | - | maybe | bad approval", existing))
        assertNull(QueenRevisionProposer.parse("STEP: X Y | reviewer | - | no | bad id", existing))
        assertNull(QueenRevisionProposer.parse("STEP: x | reviewer | no | missing field", existing))
    }

    @Test
    fun theObjectionAndRefusalAreRedactedDataInATextOnlyPrompt() {
        val key = "sk-" + "a".repeat(40)
        val prompt = QueenRevisionProposer.prompt(
            "Add a review. My key is $key", listOf(OrchestrationRole("reviewer", "Reviewer", emptyList())), existing,
            WorkflowNegotiationFeedback(1, listOf("Step 'a' loses its approval.")),
        )
        assertFalse(prompt.contains(key))
        assertTrue(prompt.contains("DATA objection"))
        assertTrue(prompt.contains("reviewer"))
        assertTrue(prompt.contains("loses its approval"))
        assertTrue(prompt.contains("You have no tools"))
    }
}
