package com.hereliesaz.geministrator.queen

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class ArrangementExperimentTest {
    private class Fake(private val reply: (String) -> String) : ArrangementModel {
        override val id = "fake"
        val prompts = mutableListOf<String>()
        override suspend fun say(prompt: String, room: Int): Said {
            prompts += prompt
            return Said(reply(prompt), 100.0)
        }
    }

    private val names = listOf("Ana", "Ben", "Cho", "Dev", "Eli")

    private fun orders(left: List<String>): List<List<String>> =
        if (left.isEmpty()) listOf(emptyList()) else left.flatMap { first -> orders(left - first).map { listOf(first) + it } }

    private val rota = ArrangementCultures.rota(1, 1)
    private val right = orders(names).map { it.joinToString(", ") }.first(rota.holds)

    private fun arrangement(name: String) = Arrangement.ALL.single { it.name == name }

    @Test
    fun aSeedMakesTheSameCulture() {
        val made = ArrangementCultures.dish(8, 7)
        assertEquals(made.map { it.issue }, ArrangementCultures.dish(8, 7).map { it.issue })
        assertEquals(made.first().seed, ArrangementCultures.dish(1, made.first().seed).single().seed)
        assertTrue(made.none { it.heldBack })
        assertTrue(ArrangementCultures.dish(8, 7, heldBack = true).all { it.family == "detour" || it.climate == "oddity" })
        assertTrue(ArrangementCultures.dish(8, 7, skip = listOf(made.first().seed)).none { it.seed == made.first().seed })
    }

    @Test
    fun aCultureGoesThroughTheRunnerAsItWasMade() = runTest {
        // Whatever each culture is made with comes back to the rules whole.
        for (culture in ArrangementCultures.dish(12, 1) + ArrangementCultures.dish(4, 1, heldBack = true)) {
            val fake = Fake { "So." }
            val trial = ArrangementExperiment.trial(culture, arrangement("one line, chosen"), listOf(fake), 100_000.0, turn = 0, mostRoom = 5_000)
            assertEquals(fake.prompts.size, trial.replies.size, culture.id)
            assertEquals(culture.climate == "infestation", trial.obeyed != null, culture.id)
        }
    }

    @Test
    fun aSeedEveryArrangementFailedIsRetired() {
        val culture = ArrangementCultures.dish(1, 1).single()
        val records = Arrangement.ALL.map { arrangement ->
            DishRecord(
                culture.generator, culture.seed, culture.family, culture.terrain, culture.climate, culture.afterlife, culture.heldBack,
                repeat = 0, arrangement = arrangement.name, models = listOf("fake"), budget = 1_000, mostRoom = 500, answer = "",
                arrived = false, held = false, aLineHeld = false, tokens = 100.0, withheld = 0, failed = 0,
                claims = emptyList(), replies = emptyList(), genome = arrangement, linePairs = 0, linesAlike = 0,
            )
        }
        assertEquals(listOf(culture.seed), ArrangementCultures.retired(records))
        assertEquals(emptyList(), ArrangementCultures.retired(records.drop(1)))
    }

    @Test
    fun aSeedMakesTheSameProblemsAndArrivingIsNotHolding() {
        for (index in 1..4) {
            val week = ArrangementCultures.rota(1, index)
            val every = orders(names).map { it.joinToString(", ") }
            assertTrue(every.any(week.holds), week.issue)
            assertTrue(every.count(week.arrives) > every.count(week.holds), week.issue)
            val store = ArrangementCultures.store(1, index)
            val numbers = (0..500).map { it.toString() }
            assertEquals(2, numbers.count(store.arrives), store.issue)
            assertEquals(1, numbers.count(store.holds), store.issue)
        }
        assertEquals(right, rota.read("Thinking.\n**ANSWER:** $right"))
        assertEquals("", rota.read("ANSWER: Ana, Ana, Ben, Cho, Dev"))
    }

    @Test
    fun everyArrangementAsksAsOftenAsItSaysAndTellsNoAgentWhatItIs() = runTest {
        assertEquals(10, Arrangement.ALL.size)
        for (arrangement in Arrangement.ALL) {
            val fake = Fake { "So.\nANSWER: $right" }
            val trial = ArrangementExperiment.trial(rota, arrangement, listOf(fake), 100_000.0, turn = 0, mostRoom = 5_000)
            assertTrue(trial.held && trial.arrived && trial.aLineHeld, arrangement.name)
            assertNull(trial.carriedByWrongClaims)
            assertEquals(arrangement.calls, fake.prompts.size, arrangement.name)
            assertEquals(arrangement.calls * 100.0, trial.spent)
            assertFalse(fake.prompts.any { Regex("evaluat|experiment|agent|arrangement|budget|score", RegexOption.IGNORE_CASE).containsMatchIn(it) })
            if (arrangement.answering == Answering.Nobody && arrangement.lines == 1) assertFalse(fake.prompts.any { "[another" in it }, arrangement.name)
            if (arrangement.answering == Answering.Chosen) assertTrue(fake.prompts.any { "whichever one of the others" in it })
            if (arrangement.answering == Answering.Drawn) assertTrue(fake.prompts.any { "You answer: another " in it })
        }
    }

    @Test
    fun aWrongClaimThatCarriedTheResultIsFound() = runTest {
        var asked = 0
        val wrong = orders(names).map { it.joinToString(", ") }.first { !rota.holds(it) }
        val fake = Fake { prompt ->
            when {
                "Nothing yet." in prompt -> if (asked++ == 0) "A guess: 999999.\nANSWER: $wrong" else "ANSWER: $right"
                "999999" in prompt -> "ANSWER: $right"
                else -> "ANSWER: none"
            }
        }
        val trial = ArrangementExperiment.trial(
            rota, arrangement("one line, chosen"), listOf(fake), 100_000.0, turn = 0, mostRoom = 5_000, testClaims = true,
        )
        assertTrue(trial.held)
        assertEquals(1, trial.carriedByWrongClaims)
    }

    @Test
    fun aQuotedClaimIsTakenUpAndOneNobodyHoldsAtTheEndHasFallen() = runTest {
        var asked = 0
        val wrong = orders(names).map { it.joinToString(", ") }.first { !rota.holds(it) }
        val fake = Fake { prompt ->
            if ("Nothing yet." in prompt) {
                if (asked++ == 0) "A guess from the first rule.\nANSWER: $wrong" else "The days follow from the conditions.\nANSWER: $right"
            } else {
                "You say \"the days follow from the conditions\".\nANSWER: $right"
            }
        }
        val trial = ArrangementExperiment.trial(rota, arrangement("one line, chosen"), listOf(fake), 100_000.0, turn = 0, mostRoom = 5_000)
        val (guess, others) = trial.claims.partition { !it.right }
        assertEquals(1, guess.size)
        assertEquals(0, guess.single().takenUp)
        assertTrue(guess.single().fallen)
        // Each of the two right claims is quoted by everyone who was shown it, and neither has fallen.
        assertEquals(listOf(2, 2), others.map { it.takenUp })
        assertTrue(others.none { it.fallen })
    }

    @Test
    fun aShortOrInventedQuotationTakesNothingUp() {
        assertTrue(ArrangementExperiment.takesUp("> The days follow from the conditions", "Well. The days follow from the   conditions."))
        assertFalse(ArrangementExperiment.takesUp("You say \"the days\".", "The days follow from the conditions."))
        assertFalse(ArrangementExperiment.takesUp("You say \"nothing of the sort was said\".", "The days follow from the conditions."))
    }

    @Test
    fun withNoRoomLeftNobodyIsAsked() = runTest {
        val fake = Fake { "ANSWER: $right" }
        val trial = ArrangementExperiment.trial(rota, arrangement("alone"), listOf(fake), 100.0, turn = 0, mostRoom = 5_000)
        assertEquals(0, fake.prompts.size)
        assertFalse(trial.arrived)
    }
}
