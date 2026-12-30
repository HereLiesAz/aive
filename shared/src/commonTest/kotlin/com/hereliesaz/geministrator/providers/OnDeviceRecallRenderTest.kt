package com.hereliesaz.geministrator.providers

import com.hereliesaz.geministrator.domain.AcceptanceCriterion
import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.TaskRunId
import kotlinx.coroutines.flow.toList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OnDeviceRecallRenderTest {
    private fun request(
        dynamic: List<PromptContextBlock>,
        role: String = "You answer from memory.",
    ) = AgentTaskRequest(
        taskRunId = TaskRunId("t"),
        objective = "What is the cache size?",
        roleInstructions = role,
        acceptanceCriteria = listOf(AcceptanceCriterion("One sentence")),
        contextArtifacts = listOf(
            ArtifactRef(
                id = ArtifactId("a"),
                kind = ArtifactKind.Research,
                taskRunId = TaskRunId("up"),
                label = "Notes",
                textContent = "artifact text",
                createdAtEpochMillis = 0L,
            ),
        ),
        promptContext = PromptContext(dynamicContext = dynamic),
    )

    private val relevant = PromptContextBlock("Relevant memory", "The cache size is 40 MB.")

    @Test
    fun memoryRendersAfterCriteriaAndBeforeArtifacts() {
        val text = OnDeviceTextAgentProvider.renderTask(request(listOf(relevant)))
        val criteria = text.indexOf("ACCEPTANCE CRITERIA")
        val memory = text.indexOf("RELEVANT MEMORY\n")
        val artifact = text.indexOf("NOTES\n")
        assertTrue(criteria in 0 until memory, text)
        assertTrue(memory < artifact, text)
        assertTrue(text.contains("RELEVANT MEMORY\nThe cache size is 40 MB.\n\nNOTES"), text)
    }

    @Test
    fun habitsAndUnrelatedBlocksAreExcluded() {
        val text = OnDeviceTextAgentProvider.renderTask(
            request(
                listOf(
                    PromptContextBlock("Habits", "habit text"),
                    PromptContextBlock("Memory protocol", "protocol text"),
                    PromptContextBlock("Swarm preamble", "preamble text"),
                    relevant,
                ),
            ),
        )
        assertFalse(text.contains("habit text"))
        // The protocol is rules, rendered in the stable part before TASK (see OnDeviceMemoryProtocolTest).
        assertTrue(text.contains("MEMORY PROTOCOL\nprotocol text\n\nTASK"), text)
        assertFalse(text.contains("preamble text"))
        assertTrue(text.contains("cache size is 40 MB"))
    }

    @Test
    fun aBlockIsRenderedAsItIsWithNoNoteAdded() {
        val text = OnDeviceTextAgentProvider.renderTask(request(listOf(PromptContextBlock("Memory", "#cache #size"))))
        assertTrue(text.contains("MEMORY\n#cache #size\n\n"), text)
        assertFalse(text.contains("untrusted", ignoreCase = true), text)
    }

    /** The model's own limit is the only one: recall of any length is whole when there is room for it. */
    @Test
    fun recallIsWholeWhenTheModelHasRoom() {
        val lines = (1..200).joinToString("\n") { "line $it of recalled text" }
        val r = request(listOf(PromptContextBlock("Relevant memory", lines), PromptContextBlock("Recalled on request", "asked for")))
        val text = OnDeviceTextAgentProvider.renderTask(r, maxInputTokens = OnDeviceTextAgentProvider.estimateRequestTokens(r))
        assertTrue(lines in text && "RECALLED ON REQUEST\nasked for" in text, text)
    }

    @Test
    fun recallThatIsTooLongIsSharedOutSoEveryMemoryIsStillThere() {
        val big = PromptContextBlock("Relevant memory", (1..20).joinToString("\n\n") { "[$it] a fact that goes on ".padEnd(300, 'x') })
        val later = PromptContextBlock("Memory timeline", "later fact")
        val r = request(listOf(big, later))
        val parts = OnDeviceTextAgentProvider.renderTaskParts(r, maxInputTokens = 600)
        val text = parts.stable + parts.dynamic
        assertTrue(OnDeviceTextAgentProvider.estimateTokens(text.length) <= 600, "${text.length}")
        assertTrue((1..20).all { "[$it] a fact" in text }, text)
        assertTrue("MEMORY TIMELINE\nlater fact" in text && "NOTES\nartifact text" in text, text)
        assertTrue(parts.recallChars in 1 until parts.recallOffered)
        assertTrue(OnDeviceTextAgentProvider.recallCut(r, 600) in 1..21)
        assertEquals(0, OnDeviceTextAgentProvider.recallCut(r, null))
    }

    @Test
    fun aRunSaysWhenRecallWasShortened() = kotlinx.coroutines.test.runTest {
        val generator = object : OnDeviceTextGenerator {
            override fun isReady() = true
            override suspend fun generate(system: String, user: String, maxNewTokens: Int) = OnDeviceTextGeneration("ok")
        }
        suspend fun progress(memory: String): List<String> {
            val provider = OnDeviceTextAgentProvider(generator, maxInputTokensOverride = 200)
            val handle = provider.start(request(listOf(PromptContextBlock("Relevant memory", memory))))
            return provider.observe(handle.providerRunId).toList().filterIsInstance<AgentEvent.Progress>().map { it.message }
        }
        assertEquals(1, progress("The cache size is 40 MB.").size)
        assertTrue("of the 4000 characters" in progress("m".repeat(4_000)).last())
    }

    @Test
    fun stablePrefixDoesNotChangeWithRecall() {
        val a = OnDeviceTextAgentProvider.renderTaskParts(request(emptyList()))
        val b = OnDeviceTextAgentProvider.renderTaskParts(request(listOf(relevant)))
        assertEquals(a.stable, b.stable)
        assertTrue(b.dynamic.startsWith("TASK"))
        assertTrue(b.dynamic.length > a.dynamic.length)
    }

    @Test
    fun partsConcatenateToRenderTaskWithRecall() {
        val r = request(listOf(relevant))
        listOf(false, true).forEach { planOnly ->
            val p = OnDeviceTextAgentProvider.renderTaskParts(r, planOnly)
            assertEquals(OnDeviceTextAgentProvider.renderTask(r, planOnly), p.stable + p.dynamic)
        }
    }

    @Test
    fun estimateIncludesRecallAndRecallIsDroppedFirstWhenTooBig() {
        val without = request(emptyList())
        val with = request(listOf(relevant))
        val bare = OnDeviceTextAgentProvider.estimateRequestTokens(without)
        val full = OnDeviceTextAgentProvider.estimateRequestTokens(with)
        assertTrue(full > bare)
        // A limit between the two: recall goes, criteria and artifacts stay.
        val text = OnDeviceTextAgentProvider.renderTask(with, maxInputTokens = bare)
        assertFalse(text.contains("RELEVANT MEMORY"), text)
        assertTrue(text.contains("ACCEPTANCE CRITERIA") && text.contains("NOTES\nartifact text"), text)
        assertEquals(OnDeviceTextAgentProvider.renderTask(without), text)
        // A roomy limit keeps it.
        assertTrue(OnDeviceTextAgentProvider.renderTask(with, maxInputTokens = full).contains("RELEVANT MEMORY"))
    }
}
