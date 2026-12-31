package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.persistence.InMemorySettings
import com.hereliesaz.geministrator.queen.AuthorityBook
import com.hereliesaz.geministrator.queen.AuthorityCreature
import com.hereliesaz.geministrator.queen.AuthorityRun
import com.hereliesaz.geministrator.queen.AuthoritySituation
import com.hereliesaz.geministrator.queen.AuthorityStep
import com.hereliesaz.geministrator.queen.QueenAct
import com.hereliesaz.geministrator.queen.QueenChange
import com.hereliesaz.geministrator.queen.QueenRefusalReason
import com.hereliesaz.geministrator.queen.authorityOptions
import com.hereliesaz.geministrator.queen.authorityPrompt
import com.hereliesaz.geministrator.queen.authorityReview
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** An agent queen's authority: the deny list is in code, and what she sets is kept and used from then on. */
class AgentQueenAuthorityTest {
    @AfterTest
    fun restore() {
        EcologyValueBook.install(emptyList())
    }

    private val situation = AuthoritySituation(
        objective = "Ship it",
        run = AuthorityRun(live = true, awaitingPlan = false, frozen = false, keeperPaused = false, pausedByQueen = false, untrusted = false),
        steps = listOf(
            AuthorityStep("a", "A", "Ready", "writer", emptyList(), "Write it", emptyList(), approved = false, requiresAuthority = null),
        ),
        creatures = listOf(
            AuthorityCreature("writer", "Writer", true, true, null, emptyList(), emptyList(), emptyList(), emptyList(), "Write."),
        ),
        sources = listOf("p"),
        values = EcologyValues().named(),
    )

    @Test
    fun whatIsDeniedIsRefusedAndTheRestCrossesWhole() {
        val verdict = authorityReview(
            situation,
            """{"changes": [
                {"op": "value.set", "value": "trophic.read", "number": 700, "why": "more"},
                {"op": "value.set", "value": "trophic.mark", "number": 0},
                {"op": "creature.instructions", "creature": "writer", "instructions": "x", "tokenBudget": 9},
                {"op": "step.reword", "step": "a", "objective": "Write it well"}
            ]}""",
        )

        assertTrue(verdict.readable)
        assertEquals(listOf("value.set", "step.reword"), verdict.accepted.map { it.op })
        assertEquals(400, verdict.accepted.first().was)
        assertEquals(listOf(QueenRefusalReason.Scoring, QueenRefusalReason.Spend), verdict.refused.map { it.reason })
    }

    @Test
    fun aRuleChoosesFromWhatWouldBeAccepted() {
        val options = authorityOptions(situation)
        assertTrue(options.any { it.op == "swarm.rest" })
        assertTrue(options.any { it.op == "creature.sleep" && it.creature == "writer" })
    }

    @Test
    fun thePromptStatesTheValuesAndWhatIsNotHers() {
        val prompt = authorityPrompt(situation)
        assertTrue("trophic.read = 400" in prompt)
        assertTrue("Not yours to change" in prompt)
    }

    @Test
    fun aValueSheSetsHoldsForSwarmsMadeAfterItAndSurvivesAStart() {
        val settings = InMemorySettings()
        val book = AuthorityBook(settings)
        book.setValue(EcologyValues.TROPHIC_READ_NAME, 700, atEpochMillis = 1_000)
        book.add(QueenAct(1_000, "run", QueenChange("value.set", value = "trophic.read", number = 700, was = 400)))

        EcologyValueBook.install(emptyList())
        assertEquals(1, AuthorityBook(settings).acts("run").size)
        assertEquals(TROPHIC_READ, EcologyValueBook.at(999).trophicRead)
        assertEquals(700, EcologyValueBook.at(1_000).trophicRead)
    }

    @Test
    fun aTurnComesOnceForEachStepThatEnds() {
        val book = AuthorityBook(InMemorySettings())
        assertFalse(book.turnDue("run", 0))
        assertTrue(book.turnDue("run", 1))
        assertFalse(book.turnDue("run", 1))
        assertTrue(book.hadTurn("run"))
    }

    @Test
    fun inbreedingFollowsTheValues() {
        assertEquals(3_000, inbreedingEcho(80))
        assertEquals(0, inbreedingEcho(80, EcologyValues(mapOf(EcologyValues.KINSHIP_NAME to 90))))
    }
}
