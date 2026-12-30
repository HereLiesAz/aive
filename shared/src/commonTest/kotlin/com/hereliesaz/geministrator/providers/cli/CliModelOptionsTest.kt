package com.hereliesaz.geministrator.providers.cli

import com.hereliesaz.geministrator.ListedModel
import com.hereliesaz.geministrator.ModelChoice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CliModelOptionsTest {
    @Test
    fun nothingChosenLeavesEveryCommandLineAsItWas() {
        CliAgentSpecs.all.forEach { spec ->
            assertEquals(emptyList(), spec.models.arguments(ModelChoice.AsItComes), spec.id)
            CliRunMode.entries.forEach { mode ->
                assertFalse(spec.models.modelFlag in spec.fixedArguments(mode, "/w", ModelChoice.AsItComes), "${spec.id} $mode")
            }
        }
    }

    @Test
    fun aChosenModelReachesEveryCliAndNeverTakesThePromptsPlace() {
        CliAgentSpecs.all.forEach { spec ->
            CliRunMode.entries.forEach { mode ->
                val plain = spec.arguments(mode, "/w", "do the task", ModelChoice.AsItComes)
                val chosen = spec.arguments(mode, "/w", "do the task", ModelChoice("vendor/some-model"))
                assertEquals("vendor/some-model", chosen[chosen.indexOf(spec.models.modelFlag) + 1], "${spec.id} $mode")
                assertEquals(plain.size + 2, chosen.size)
                if (spec.promptChannel == CliPromptChannel.Argument) assertEquals("do the task", chosen.last(), "${spec.id} $mode")
                // A subcommand stays first.
                if (plain.firstOrNull()?.startsWith("-") == false) assertEquals(plain.first(), chosen.first(), spec.id)
                assertEquals(null, CliAgentSpecs.violation(spec.fixedArguments(mode, "/w", ModelChoice("vendor/some-model"))))
            }
        }
    }

    @Test
    fun theAmountGoesTheWayEachProgramTakesIt() {
        assertEquals(listOf("--model", "m-1", "--effort", "high"), CliAgentSpecs.Claude.models.arguments(ModelChoice("m-1", "high")))
        assertEquals(listOf("--effort", "high"), CliAgentSpecs.Claude.models.arguments(ModelChoice(null, "high")))
        assertEquals(emptyList(), CliAgentSpecs.Claude.models.arguments(ModelChoice(null, "ultra")), "a word it does not take is not sent")
        assertEquals(listOf("--model", "m-1[effort=high]"), CliAgentSpecs.Cursor.models.arguments(ModelChoice("m-1", "high")))
        assertEquals(emptyList(), CliAgentSpecs.Cursor.models.arguments(ModelChoice(null, "high")), "it takes an amount only with a model")
    }

    @Test
    fun aPlainListIsReadWithoutItsHeadingsAndSentences() {
        val text = "Available models:\n\n  * gpt-5 (GPT-5)\n- anthropic/claude-x\nsonnet-4 - the usual one\nRun --help for more\ngpt-5\n"
        assertEquals(
            listOf(ListedModel("gpt-5", "GPT-5"), ListedModel("anthropic/claude-x"), ListedModel("sonnet-4")),
            CliModelLists.parse(CliModelListFormat.Lines, text),
        )
        assertTrue(CliModelLists.parse(CliModelListFormat.Lines, "Not logged in").isEmpty())
    }

    @Test
    fun codexListsItsModelsWithTheAmountsEachTakes() {
        val text = """a warning
            {"models":[{"slug":"gpt-x","display_name":"GPT X","supported_reasoning_levels":[{"effort":"low"},{"effort":"high"}]},
            {"slug":"inside","visibility":"hide"}]}"""
        assertEquals(listOf(ListedModel("gpt-x", "GPT X", listOf("low", "high"))), CliModelLists.parse(CliModelListFormat.CodexJson, text))
        assertTrue(CliModelLists.parse(CliModelListFormat.CodexJson, "no json").isEmpty())
    }
}
