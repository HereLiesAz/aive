package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.memory.MEMORY_HABIT_WINDOW_VALUE
import com.hereliesaz.geministrator.memory.MEMORY_LIKENESS_VALUE
import com.hereliesaz.geministrator.memory.MemoryLayerSettings
import com.hereliesaz.geministrator.memory.memoryValues
import com.hereliesaz.geministrator.memory.withMemoryValue
import com.hereliesaz.geministrator.orchestration.MAX_PLAN_REVIEW_ROUNDS
import com.hereliesaz.geministrator.orchestration.Requirements
import com.hereliesaz.geministrator.orchestration.planRevisionRounds
import com.hereliesaz.geministrator.persistence.InMemorySettings
import com.hereliesaz.geministrator.queen.AuthorityBook
import com.hereliesaz.geministrator.queen.AuthorityCreature
import com.hereliesaz.geministrator.queen.AuthorityRun
import com.hereliesaz.geministrator.queen.AuthoritySituation
import com.hereliesaz.geministrator.queen.AuthorityStep
import com.hereliesaz.geministrator.queen.QueenAct
import com.hereliesaz.geministrator.queen.QueenChange
import com.hereliesaz.geministrator.queen.QueenRefusalReason
import com.hereliesaz.geministrator.queen.TrainingLimits
import com.hereliesaz.geministrator.queen.authorityOptions
import com.hereliesaz.geministrator.queen.authorityPrompt
import com.hereliesaz.geministrator.queen.authorityReview
import com.hereliesaz.geministrator.queen.defaultTrainingLimits
import com.hereliesaz.geministrator.research.MAX_RESEARCH_FACTS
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
                {"op": "value.set", "value": "resonance.read", "number": 700, "why": "more"},
                {"op": "value.set", "value": "resonance.mark", "number": 0},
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
        assertTrue("resonance.read = 400" in prompt)
        assertTrue("Not yours to change" in prompt)
    }

    @Test
    fun aValueSheSetsHoldsForSwarmsMadeAfterItAndSurvivesAStart() {
        val settings = InMemorySettings()
        val book = AuthorityBook(settings)
        book.setValue(EcologyValues.RESONANCE_READ_NAME, 700, atEpochMillis = 1_000)
        book.add(QueenAct(1_000, "run", QueenChange("value.set", value = "resonance.read", number = 700, was = 400)))

        EcologyValueBook.install(emptyList())
        assertEquals(1, AuthorityBook(settings).acts("run").size)
        assertEquals(RESONANCE_READ, EcologyValueBook.at(999).resonanceRead)
        assertEquals(700, EcologyValueBook.at(1_000).resonanceRead)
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
    fun theMoreResonantFollowsTheStartingResonanceSheSet() {
        val engineer = BuiltInRoles.ImplementationEngineer
        val qa = BuiltInRoles.QaEngineer
        // A creature never seen stands at the starting Resonance: 6000 beats 5000, and loses to 7000.
        assertEquals(qa.id, mostResonant(listOf(engineer, qa), mapOf(qa.id to 6_000)))
        AuthorityBook(InMemorySettings()).setValue(EcologyValues.RESONANCE_START_NAME, 7_000, atEpochMillis = 0)
        assertEquals(engineer.id, mostResonant(listOf(engineer, qa), mapOf(qa.id to 6_000)))
    }

    @Test
    fun everyValueTheAppHoldsIsOneSheMaySet() {
        val prompt = authorityPrompt(situation)
        EcologyValues().named().forEach { (name, value) -> assertTrue("$name = $value (" in prompt, name) }
    }

    @Test
    fun thePlanAndTrainingLimitsFollowTheValues() {
        assertEquals(12, Requirements.MAX_PLAN_STEPS)
        assertEquals(3, MAX_PLAN_REVIEW_ROUNDS)
        assertEquals(3, MAX_RESEARCH_FACTS)
        assertEquals(3, defaultTrainingLimits().rounds)
        val book = AuthorityBook(InMemorySettings())
        book.setValue(EcologyValues.PLAN_STEPS_NAME, 20, atEpochMillis = 1_000)
        book.setValue(EcologyValues.PLAN_REVIEW_ROUNDS_NAME, 5, atEpochMillis = 1_000)
        book.setValue(EcologyValues.PLAN_REVISION_ROUNDS_NAME, 6, atEpochMillis = 1_000)
        book.setValue(EcologyValues.PLAN_RESEARCH_FACTS_NAME, 7, atEpochMillis = 1_000)
        book.setValue(EcologyValues.TRAINING_ROUNDS_NAME, 8, atEpochMillis = 1_000)
        book.setValue(EcologyValues.TRAINING_TASKS_NAME, 1, atEpochMillis = 1_000)

        assertEquals(20, Requirements.MAX_PLAN_STEPS)
        assertEquals(15, Requirements.stepLimit("At most 15 steps."))
        assertEquals(12, Requirements.planSteps(EcologyValueBook.at(999)))
        assertEquals(5, MAX_PLAN_REVIEW_ROUNDS)
        assertEquals(6, planRevisionRounds())
        assertEquals(3, planRevisionRounds(EcologyValueBook.at(999)))
        assertEquals(7, MAX_RESEARCH_FACTS)
        assertEquals(TrainingLimits(8, 1, null), defaultTrainingLimits())
    }

    @Test
    fun aMemoryValueIsWrittenIntoTheKeepersOwnSettings() {
        val start = MemoryLayerSettings()
        val held = start.memoryValues()
        assertEquals(75, held[MEMORY_LIKENESS_VALUE])
        held.forEach { (name, number) -> assertEquals(start, start.withMemoryValue(name, number), name) }
        val changed = start.withMemoryValue(MEMORY_LIKENESS_VALUE, 60).withMemoryValue(MEMORY_HABIT_WINDOW_VALUE, 20)
        assertEquals(0.6f, changed.policy.likenessThreshold)
        assertEquals(20, changed.habitFormation.runsPerClass)
        assertEquals(60, changed.memoryValues()[MEMORY_LIKENESS_VALUE])
        // The switch that spends tokens is none of them.
        assertFalse(changed.creaturesSortMemory)
        // The app's names are the ones her prompt knows.
        val prompt = authorityPrompt(situation.copy(values = held))
        held.forEach { (name, number) -> assertTrue("$name = $number (" in prompt, name) }
    }

    @Test
    fun noValueMovesHowEchoIsCounted() {
        // An epoch that names them, as one kept from before would, changes none of them.
        val tampered = EcologyValues(
            mapOf(
                "echo.septic" to 10_000, "echo.strangerPerPoint" to 1_000, "inbreeding.kinship" to 100,
                "birth.inheritShare" to 0, "kinship.model" to 0,
            ),
        )
        assertEquals(EcologyValues().echoSeptic, tampered.echoSeptic)
        assertEquals(ECHO_STRANGER_PER_POINT, tampered.echoStrangerPerPoint)
        assertEquals(3_000, inbreedingEcho(80, tampered))
        assertEquals(BIRTH_INHERIT_SHARE, tampered.inheritShare)
        assertEquals(KINSHIP_MODEL, tampered.kinshipModel)
        assertTrue(EcologyValues().named().keys.none { it.startsWith("echo.") || it.startsWith("kinship.") })
    }

    @Test
    fun sheCannotWipeAnything() {
        val verdict = authorityReview(
            situation,
            """{"changes": [
                {"op": "creature.echo", "creature": "writer", "number": 0},
                {"op": "creature.resonance", "creature": "writer", "number": 10000},
                {"op": "step.redo", "step": "a"},
                {"op": "value.set", "value": "echo.septic", "number": 10000}
            ]}""",
        )
        assertTrue(verdict.accepted.isEmpty())
        assertEquals(List(4) { QueenRefusalReason.Rule }, verdict.refused.map { it.reason })
    }

    @Test
    fun aCreatureSheMakesBeginsWithItsParentsEcho() {
        val parent = BuiltInRoles.ImplementationEngineer
        val child = parent.copy(id = RoleDefinitionId("made"), parents = listOf(parent.id), hatchedFromRunId = null)
        val grandchild = parent.copy(id = RoleDefinitionId("made-again"), parents = listOf(child.id), hatchedFromRunId = null)
        val history = EchoHistory(balances = mapOf(parent.id to 7_000))

        val seeded = history.withBirths(listOf(grandchild, child))

        assertEquals(7_000, seeded.balances[child.id])
        assertEquals(7_000, seeded.balances[grandchild.id])
        // What it has heard since is its own: the parent's balance is not copied over it again.
        assertEquals(100, EchoHistory(balances = mapOf(parent.id to 7_000, child.id to 100)).withBirths(listOf(child)).balances[child.id])
    }

    @Test
    fun aPollenBlockOfOneAlwaysFollowsTheReviewer() {
        val parents = listOf(RoleDefinitionId("qa"), RoleDefinitionId("engineer"))
        (1..7).forEach {
            val p = Pollination(WorkflowDefinitionId("w"), parents.first(), it, parents, WorkflowRunId("r$it"), block = 1)
            assertTrue(followsReviewer(p))
        }
    }

    @Test
    fun aValueSetLaterLeavesEarlierSwarmsAsTheyWere() {
        val book = AuthorityBook(InMemorySettings())
        book.setValue(EcologyValues.PEER_MAX_PENDING_NAME, 9, atEpochMillis = 1_000)
        book.setValue(EcologyValues.RETRY_BASE_NAME, 100, atEpochMillis = 2_000)

        assertEquals(PEER_MAX_PENDING, EcologyValueBook.at(999).peerMaxPending)
        assertEquals(null, EcologyValueBook.at(1_999).retryBaseMillis)
        assertEquals(9, EcologyValueBook.at(2_000).peerMaxPending)
        assertEquals(100, EcologyValueBook.at(2_000).retryBaseMillis)
    }
}
