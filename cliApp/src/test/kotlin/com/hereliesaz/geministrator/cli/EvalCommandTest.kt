package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.providers.llm.TextGenerationApi
import com.hereliesaz.geministrator.providers.llm.TextGenerationResult
import com.hereliesaz.geministrator.queen.CollectiveEvalTasks
import com.hereliesaz.geministrator.queen.Fossil
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EvalCommandTest {
    /** Knows every right answer, or none. */
    private class Scripted(private val right: Boolean) : TextGenerationApi {
        val prompts = mutableListOf<String>()
        override val modelId = "scripted"
        override suspend fun generate(prompt: String): TextGenerationResult {
            prompts += prompt
            val answer = CollectiveEvalTasks.of(6, 1).single { prompt.startsWith(it.task.prompt) }.answer
            return TextGenerationResult("Worked out.\nANSWER: ${if (right) answer else answer + 1}", inputTokens = 100, outputTokens = 50)
        }
    }

    private val good = Scripted(right = true)
    private val bad = Scripted(right = false)
    private val output = StringBuilder()
    private val command = EvalCommand(emptyMap(), api = { if (it == "good") good else if (it == "bad") bad else null }, linked = { emptyList() })

    @Test fun listingTheTasksAsksNoModel() {
        assertEquals(0, command.run(listOf("--list", "--tasks", "6"), output))
        assertEquals(6, Regex("Right answer: ").findAll(output).count())
    }

    @Test fun withoutGoOnlyThePlanAndItsLimitAreSaid() {
        assertEquals(0, command.run(listOf("--agent", "good", "--agent", "bad", "--tasks", "2", "--budget", "1000"), output))
        assertTrue(output.contains("6000 tokens in all"), output.toString())
        assertTrue(good.prompts.isEmpty() && bad.prompts.isEmpty())
    }

    @Test fun theThreeWaysAreComparedAndModelsAreNotToldTheyAreCompared() {
        val args = listOf("--go", "--tasks", "6", "--max-output", "200", "--budget", "2000", "--agent", "good", "--agent", "good", "--agent", "bad")
        assertEquals(0, command.run(args, output))
        for (way in listOf("isolated", "centralized", "collective")) {
            assertTrue(Regex("(?m)^$way +100%").containsMatchIn(output), output.toString())
        }
        assertTrue(good.prompts.any { "Other answers to the same question" in it && "Worked out." in it }, "others' working is passed on, not only the number")
        assertFalse((good.prompts + bad.prompts).any { Regex("evaluat|agent|collective|budget|score", RegexOption.IGNORE_CASE).containsMatchIn(it) })
    }

    @Test fun theArrangementsAreSizedBeforeAnythingIsAsked() {
        assertEquals(0, command.run(listOf("--arrangements", "--agent", "good", "--agent", "bad", "--agent", "good", "--cultures", "2"), output))
        assertTrue(output.contains("804 requests"), output.toString())
        assertTrue(good.prompts.isEmpty() && bad.prompts.isEmpty())
    }

    @Test fun eachArrangementIsReported() {
        val any = object : TextGenerationApi {
            override val modelId = "any"
            override suspend fun generate(prompt: String) = TextGenerationResult("ANSWER: 1", inputTokens = 100, outputTokens = 50)
        }
        val arrangements = EvalCommand(emptyMap(), api = { any }, linked = { listOf("a", "b", "c") })
        assertEquals(0, arrangements.run(listOf("--arrangements", "--go", "--cultures", "2", "--repeats", "1"), output))
        assertTrue(Regex("(?m)^alone +0% +0%").containsMatchIn(output), output.toString())
        assertTrue("three lines, three models, by lot" in output, output.toString())
    }

    @Test fun theStoreKeepsEachResultAndPassesOverASeedThatToldNothingApart() {
        val any = object : TextGenerationApi {
            override val modelId = "any"
            override suspend fun generate(prompt: String) = TextGenerationResult("So.", inputTokens = 100, outputTokens = 50)
        }
        val arrangements = EvalCommand(emptyMap(), api = { any }, linked = { listOf("a", "b", "c") })
        val store = File.createTempFile("dish", ".jsonl").apply { delete(); deleteOnExit() }
        // Breeding reads the store, so it needs one.
        assertFailsWith<IllegalArgumentException> { arrangements.run(listOf("--arrangements", "--bred", "--list"), output) }
        val args = listOf("--arrangements", "--go", "--cultures", "1", "--repeats", "1", "--store", store.path)
        assertEquals(0, arrangements.run(args, output))
        assertEquals(10, store.readLines().size)
        val seed = Regex("\"seed\":(\\d+)").find(store.readLines().first())!!.groupValues[1]
        output.clear()
        assertEquals(0, arrangements.run(listOf("--arrangements", "--list", "--cultures", "1", "--store", store.path), output))
        // Nothing was answered, so no arrangement held that culture: its seed is passed over.
        assertTrue("seeds $seed." in output, output.toString())
        assertFalse("(seed $seed;" in output, output.toString())
    }

    @Test fun aRealFailureComesBackAsAVariantUnderItsCondition() {
        val wild = EvalCommand(emptyMap(), api = { null }, linked = { emptyList() }, wild = {
            listOf(Fossil("step", 2, "drought"), Fossil("result", 1))
        })
        assertEquals(0, wild.run(listOf("--arrangements", "--wild", "--list", "--cultures", "2"), output))
        assertTrue("Fossils in the record: 2." in output, output.toString())
        assertEquals(2, Regex("A variant of a step lost at depth 2, condition drought").findAll(output).count(), output.toString())
        assertFailsWith<IllegalArgumentException> { wild.run(listOf("--arrangements", "--wild", "--calm"), output) }
    }

    @Test fun aRecordWithNoFossilMakesNoVariant() {
        val none = EvalCommand(emptyMap(), api = { null }, linked = { emptyList() }, wild = { emptyList() })
        assertEquals(0, none.run(listOf("--arrangements", "--wild", "--list"), output))
        assertFalse("(seed " in output, output.toString())
    }

    @Test fun oneModelOrAnUnknownOptionIsRefused() {
        assertFailsWith<IllegalArgumentException> { command.run(listOf("--agent", "good"), output) }
        assertFailsWith<IllegalArgumentException> { command.run(listOf("--nope"), output) }
        assertFailsWith<IllegalArgumentException> { command.run(listOf("--agent", "good", "--agent", "elsewhere"), output) }
    }
}
