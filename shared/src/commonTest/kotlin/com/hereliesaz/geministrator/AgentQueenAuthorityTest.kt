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
        CreatureSetBook.install(emptyList())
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

    @Test
    fun theBetterFedFollowsTheStartingReserveSheSet() {
        val engineer = BuiltInRoles.ImplementationEngineer
        val qa = BuiltInRoles.QaEngineer
        // A creature never seen stands at the starting reserve: 6000 beats 5000, and loses to 7000.
        assertEquals(qa.id, bestFed(listOf(engineer, qa), mapOf(qa.id to 6_000)))
        AuthorityBook(InMemorySettings()).setValue(EcologyValues.TROPHIC_START_NAME, 7_000, atEpochMillis = 0)
        assertEquals(engineer.id, bestFed(listOf(engineer, qa), mapOf(qa.id to 6_000)))
    }

    @Test
    fun everyValueTheAppHoldsIsOneSheMaySet() {
        val prompt = authorityPrompt(situation)
        EcologyValues().named().forEach { (name, value) -> assertTrue("$name = $value (" in prompt, name) }
    }

    @Test
    fun herSettingsOfEchoAndReserveAreReplayedAtTheirTimeAndSurviveAStart() {
        val writer = RoleDefinitionId("writer")
        val settings = InMemorySettings()
        val book = AuthorityBook(settings)
        book.setCreature(CreatureSet(1_000, CreatureHolding.Reserve, writer, number = 7_000, was = 5_000))
        book.setCreature(CreatureSet(2_000, CreatureHolding.Echo, writer, number = 4_000, was = 0))

        CreatureSetBook.install(emptyList())
        AuthorityBook(settings)
        assertEquals(null, TrophicHistory().setUpTo(999).balances[writer])
        assertEquals(7_000, TrophicHistory().setUpTo(1_000).balances[writer])
        // A reserve moves by what she moved it: what was lost since she looked stays lost.
        assertEquals(5_000, TrophicHistory(balances = mapOf(writer to 3_000)).setUpTo(1_000).balances[writer])
        // Taken in once.
        assertEquals(5_000, TrophicHistory(balances = mapOf(writer to 3_000)).setUpTo(1_000).setUpTo(3_000).balances[writer])
        assertEquals(null, EchoHistory().setUpTo(1_999).balances[writer])
        assertEquals(4_000, EchoHistory(balances = mapOf(writer to 900)).setUpTo(2_000).balances[writer])
        // The history the confidence of a result is read from takes none of hers in.
        assertEquals(null, EchoHistory(setThrough = Long.MAX_VALUE).setUpTo(Long.MAX_VALUE).balances[writer])
        // A history that begins after a setting does not take it in again.
        assertEquals(900, EchoHistory(balances = mapOf(writer to 900), setThrough = 2_000).setUpTo(3_000).balances[writer])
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
    fun echoAndKinshipFollowTheValues() {
        assertEquals(EchoState.Grounded, echoStateOf(2_999))
        assertEquals(EchoState.SelfAbsorbed, echoStateOf(3_000))
        assertEquals(EchoState.Fevered, echoStateOf(6_000))
        assertEquals(EchoState.Insane, echoStateOf(8_500))
        val sooner = EcologyValues(mapOf(EcologyValues.ECHO_SEPTIC_NAME to 7_000))
        assertEquals(EchoState.Insane, echoStateOf(7_000, sooner))

        val a = WorkflowRunId("source")
        val one = RoleDefinitionId("one")
        val two = RoleDefinitionId("two")
        val alike = mapOf(setOf(one, two) to 60)
        val seed = EchoBirthSeed(a, setOf(one, two), mapOf(one to 1_000, two to 3_000), alike, alike)
        assertEquals(500, seed.inherited(listOf(one, two)))
        val half = seed.copy(values = EcologyValues(mapOf(EcologyValues.INHERIT_SHARE_NAME to 50)))
        assertEquals(1_000, half.inherited(listOf(one, two)))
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
