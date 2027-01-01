package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.providers.PromptContext
import com.hereliesaz.geministrator.providers.cli.CliAgentSpecs
import com.hereliesaz.geministrator.providers.cli.CliPrompt
import com.hereliesaz.geministrator.providers.cli.CliRunPlace
import com.hereliesaz.geministrator.retrieval.AiveDocsChunkSource
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppDocsTest {
    @AfterTest
    fun forget() = AppDocs.installed("", emptyMap())

    @Test
    fun aPageIsReadByNameOrFullPathAndALongOneInPieces() {
        AppDocs.installed("/docs-here", mapOf("docs/A.md" to "a".repeat(AppDocs.PAGE_CHARS + 5), "README.md" to "hello"))
        assertEquals("README.md\ndocs/A.md", AppDocs.read(""))
        assertEquals("hello", AppDocs.read("/docs-here/README.md"))
        assertTrue(AppDocs.read("docs/A.md").endsWith("offset ${AppDocs.PAGE_CHARS}.]"))
        assertEquals("aaaaa", AppDocs.read("docs/A.md", AppDocs.PAGE_CHARS))
        assertTrue(AppDocs.read("../secrets").startsWith("No page named"))
    }

    @Test
    fun withNothingWrittenThereIsNoLocationAndNoFlag() {
        assertNull(AppDocs.location)
        assertEquals(emptyList(), CliAgentSpecs.Claude.readAccess(AppDocs.location))
        assertEquals(listOf("--add-dir", "/d"), CliAgentSpecs.Claude.readAccess("/d"))
        assertEquals(emptyList(), CliAgentSpecs.Codex.readAccess("/d"))
    }

    @Test
    fun aCliIsToldOfBloodsGuideOnlyWhenItIsPackedAndToRunBloodOnlyWhereItMayRunCommands() {
        val request = AgentTaskRequest(
            taskRunId = TaskRunId("tr-1"), objective = "Check main.blood", roleInstructions = "", acceptanceCriteria = emptyList(),
            promptContext = PromptContext(),
        )
        AppDocs.installed("/d", mapOf("README.md" to "hello"))
        assertFalse("Blood" in CliPrompt.build(request, "plan", CliRunPlace.Computer))

        AppDocs.installed("/d", mapOf(AppDocs.BLOOD_GUIDE to "guide"))
        val inRepository = CliPrompt.build(request, "plan", CliRunPlace.Computer, commands = true)
        assertTrue("/d/${AppDocs.BLOOD_GUIDE}" in inRepository)
        assertTrue("do not install it" in inRepository)
        val inScratchFolder = CliPrompt.build(request, null, CliRunPlace.Computer, commands = true)
        assertTrue("/d/${AppDocs.BLOOD_GUIDE}" in inScratchFolder)
        assertFalse("`blood`" in inScratchFolder)
    }

    @Test
    fun anotherAuthorsGuideIsNotRetrievedAsTheAppsDocumentation() {
        val chunks = AiveDocsChunkSource.splitDocs(mapOf(AppDocs.BLOOD_GUIDE to "# Blood\nEffects.", "README.md" to "# The Aive\nHives."))
        assertTrue(chunks.isNotEmpty())
        assertTrue(chunks.all { "README.md" in it.label })
    }
}
