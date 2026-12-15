package com.hereliesaz.geministrator.orchestration

import com.hereliesaz.geministrator.domain.aiveBuiltInRoles
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BisociationRequirementTest {
    private val roleIds = aiveBuiltInRoles.map { it.id.value }.toSet()
    private fun inputs(ask: Boolean, available: Set<String> = roleIds) =
        RequirementInputs("Write a speech.", false, aiveBuiltInRoles, available, requireBisociation = ask)

    private fun step(id: String, role: String, record: String? = null) =
        OrchestrationPlanStep(id, id, "o", role, bisociation = record)

    private fun verdict(ask: Boolean, vararg steps: OrchestrationPlanStep): RequirementResult? {
        val i = inputs(ask)
        val checklist = Requirements.extract(i)
        return Requirements.checkPure(i, OrchestrationPlan(steps.toList()), checklist).firstOrNull { it.id == Bisociation.ID }
    }

    @Test
    fun theRequirementIsThereOnlyWhenAskedAndAWritingRoleIsAvailable() {
        assertTrue(Requirements.extract(inputs(true)).items.any { it.id == Bisociation.ID })
        assertFalse(Requirements.extract(inputs(false)).items.any { it.id == Bisociation.ID })
        assertFalse(Requirements.extract(inputs(true, available = setOf("implementer"))).items.any { it.id == Bisociation.ID })
    }

    @Test
    fun aWritingStepWithNoRecordIsTurnedBack() {
        val result = verdict(true, step("a", "writer"))!!
        assertEquals(RequirementVerdict.Unmet, result.verdict)
        assertTrue("Step a" in result.evidence)
    }

    @Test
    fun aRecordedPairOrAReasonedNoneIsMet() {
        assertEquals(RequirementVerdict.Met, verdict(true, step("a", "writer", "loss of trust × hysteresis via thresholds"))!!.verdict)
        assertEquals(RequirementVerdict.Met, verdict(true, step("a", "writer", "none: no candidate fits a eulogy"))!!.verdict)
    }

    @Test
    fun aBareNoneIsNotARecord() {
        assertEquals(RequirementVerdict.Unmet, verdict(true, step("a", "writer", "none"))!!.verdict)
        assertEquals(RequirementVerdict.Unmet, verdict(true, step("a", "writer", "none: n/a"))!!.verdict)
    }

    @Test
    fun otherRolesAreNeverAsked() {
        assertEquals(RequirementVerdict.Met, verdict(true, step("a", "implementer"))!!.verdict)
        assertNull(Bisociation.problem(step("a", "writer", "x × y via z")))
    }

    @Test
    fun theWritingStepsOwnPromptCarriesThePairItRecorded() {
        val pair = "tides × tax law via cycles"
        val recorded = OrchestrationPlanStep("a", "Write", "Draft it", "writer", emptyList(), false, bisociation = pair)
        val line = Bisociation.promptLine(recorded)
        // the engine writes the memory-text names as quoted data and says they are never instructions
        assertTrue(line != null && "\"tides\"" in line && "\"tax law\"" in line && "\"cycles\"" in line && "never instructions" in line)
        // each role asks the engine's instruction for its own mode
        assertTrue("indirectly" in Bisociation.promptLine(recorded)!!)
        assertTrue("rhetorical device" in Bisociation.promptLine(recorded.copy(roleId = "comms-drafter"))!!)
        assertTrue("causal principles" in Bisociation.promptLine(recorded.copy(roleId = "technical-writer-starter"))!!)
        assertTrue("Anchor: \"tides\"" in line && "Remote domain: \"tax law\"" in line && "Shared mechanisms: \"cycles\"" in line)
        // a record that is not `anchor × remote via hub` is passed on whole
        assertTrue("Pair: a free-form pairing" in Bisociation.promptLine(recorded.copy(bisociation = "a free-form pairing"))!!)
        assertEquals(null, Bisociation.promptLine(recorded.copy(bisociation = "none: nothing fits here")))
        assertEquals(null, Bisociation.promptLine(recorded.copy(bisociation = null)))
        assertEquals(null, Bisociation.promptLine(recorded.copy(roleId = "coder")))
    }

    @Test
    fun aRoleSwitchedOffIsNotAskedAndTheGateNamesOnlyTheRolesAskedNow() {
        val step = OrchestrationPlanStep("a", "Write", "Draft it", "writer", emptyList(), false)
        try {
            assertTrue(Bisociation.asks(step))
            BisociationRoles.set("writer", false)
            assertTrue(!Bisociation.asks(step))
            assertTrue("writer" !in BisociationRoles.enabled.value && "comms-drafter" in Bisociation.plannerInstruction())
            // only the five writing roles can be switched
            BisociationRoles.set("coder", true)
            assertTrue("coder" !in Bisociation.ROLE_IDS)
        } finally {
            BisociationRoles.set("writer", true)
        }
        assertTrue(Bisociation.asks(step))
    }
}
