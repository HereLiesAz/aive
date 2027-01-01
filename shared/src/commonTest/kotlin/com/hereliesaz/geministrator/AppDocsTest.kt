package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.providers.cli.CliAgentSpecs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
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
}
