package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.persistence.InMemorySettings
import com.hereliesaz.geministrator.workflow.improvement.ImprovementKind
import com.hereliesaz.geministrator.workflow.improvement.ProposalStatus
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class DecisionRulesTest {
    private fun endings(rounds: Int, vararg agreed: Boolean) = agreed.mapIndexed { i, yes -> DisputeEnding("c$i", rounds, yes) }

    @Test
    fun aRoundIsProposedOnlyWhenDisputesKeepEndingWithoutAgreement() {
        assertNull(decisionRuleProposal(DecisionRules(2, endings(2, false, false)), emptyList(), "r", 1L))
        assertNull(decisionRuleProposal(DecisionRules(2, endings(2, false, false, false, true, true, true, true)), emptyList(), "r", 1L))
        val made = assertNotNull(decisionRuleProposal(DecisionRules(2, endings(2, false, false, false, true)), emptyList(), "r", 1L))
        assertEquals(ImprovementKind.DecisionRule, made.kind)
        assertEquals("3", made.newText)
        // Turned down once, it is not offered again; and endings under two rounds say nothing about three.
        assertNull(decisionRuleProposal(DecisionRules(2, endings(2, false, false, false)), listOf(made.copy(status = ProposalStatus.Dismissed)), "r", 2L))
        assertNull(decisionRuleProposal(DecisionRules(3, endings(2, false, false, false)), emptyList(), "r", 2L))
        assertNull(decisionRuleProposal(DecisionRules(4, endings(4, false, false, false)), emptyList(), "r", 2L))
    }

    @Test
    fun onlyAnAnsweredApproachCountsAsAnEnding() {
        val approach = Approach(ApproachKind.Rule, "line", emptyList())
        val objection = Objection("a", "no", null)
        fun escalated(reason: EscalationReason, stated: Approach?, objections: List<Objection>) =
            disputeEnding("c", 2, DisputeResolution.Escalated(Escalation(reason, stated, objections, null)))
        assertEquals(DisputeEnding("c", 2, agreed = false), escalated(EscalationReason.NotAgreed, approach, listOf(objection)))
        assertNull(escalated(EscalationReason.NotAgreed, null, listOf(objection)))
        assertNull(escalated(EscalationReason.QueenUnavailable, approach, emptyList()))
        assertEquals(true, disputeEnding("c", 2, DisputeResolution.Agreed(DisputeOutcome.Ruled("a", "why", byModel = true), approach))?.agreed)
    }

    @Test
    fun theRuleAndItsEndingsSurviveARestartAndErasingTheRecordKeepsTheRule() = runTest {
        val settings = InMemorySettings()
        val store = DecisionRuleStore(settings)
        assertEquals(MAX_APPROACH_ROUNDS, store.rules().disputeRounds)
        store.setDisputeRounds(3)
        store.recordEnding(DisputeEnding("c", 3, agreed = false))
        val again = DecisionRuleStore(settings)
        assertEquals(DecisionRules(3, listOf(DisputeEnding("c", 3, agreed = false))), again.rules())
        again.clearEndings()
        assertEquals(DecisionRules(3), DecisionRuleStore(settings).rules())
    }
}
