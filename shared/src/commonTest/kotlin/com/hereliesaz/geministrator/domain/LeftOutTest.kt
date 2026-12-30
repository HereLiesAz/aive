package com.hereliesaz.geministrator.domain

import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.providers.PromptContext
import com.hereliesaz.geministrator.providers.PromptContextBlock
import com.hereliesaz.geministrator.providers.cli.CliPrompt
import com.hereliesaz.geministrator.providers.cli.CliRunPlace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** What a cut request is said to have lost: the count and the kind, and nothing of it in the prompt. */
class LeftOutTest {
    private fun artifact(id: String, chars: Int) = ArtifactRef(
        ArtifactId(id), ArtifactKind.Research, TaskRunId("up"), id, textContent = "x".repeat(chars), createdAtEpochMillis = 1L,
    )

    @Test
    fun onlyItemsTheCutReachesAreCounted() {
        fun cut(over: Int) = listOf("aaaa", "bb", "ccc").cutFromEnd(over) { it.length }
        assertEquals(emptyList(), cut(0))
        assertEquals(emptyList(), cut(-5))
        assertEquals(listOf("ccc"), cut(3))
        assertEquals(listOf("bb", "ccc"), cut(4))
        assertEquals(listOf("aaaa", "bb", "ccc"), cut(100))
    }

    @Test
    fun artifactsJoinedAndCutSayHowManyLostText() {
        val upstream = listOf(artifact("a", 100), artifact("b", 100), artifact("c", 100))
        assertEquals(emptyMap(), upstream.leftOutBeyond(1_000))
        assertEquals(mapOf(LeftOutKind.UpstreamWork to 2), upstream.leftOutBeyond(150))
        assertEquals(emptyMap(), listOf(artifact("empty", 0)).leftOutBeyond(0), "nothing was there to lose")
    }

    @Test
    fun aCommandLinePromptCountsWhatItCutsAndNeverMentionsIt() {
        val request = AgentTaskRequest(
            TaskRunId("t"), "Do it", "", emptyList(), contextArtifacts = listOf(artifact("long", 20_001), artifact("short", 10)),
            promptContext = PromptContext(dynamicContext = listOf(PromptContextBlock("Memory", "m".repeat(20_001), ContextProvenance.MemoryRecall))),
            leftOut = mapOf(LeftOutKind.Files to 7),
        )
        assertEquals(mapOf(LeftOutKind.Memory to 1, LeftOutKind.UpstreamWork to 1), CliPrompt.leftOut(request, CliRunPlace.Phone))
        assertEquals(mapOf(LeftOutKind.Memory to 1, LeftOutKind.UpstreamWork to 2), CliPrompt.leftOut(request, CliRunPlace.Computer, maxChars = 30_000))
        assertFalse(LeftOutKind.entries.any { it.name in CliPrompt.build(request, null, CliRunPlace.Computer) && it != LeftOutKind.Memory })
    }
}
