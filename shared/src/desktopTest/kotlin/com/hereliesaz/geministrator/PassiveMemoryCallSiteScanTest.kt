package com.hereliesaz.geministrator

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Source scan for the passive memory tag invariant (docs/passive-memory-tag-audit.md): a provider-bound message or
 * session start is built only in the managed-session gateway, and each one there goes through the recipient-scoped
 * cue adapter. A new call site fails here until it uses the adapter or is added to the audit with a reason.
 */
class PassiveMemoryCallSiteScanTest {
    private val root = File("src/commonMain/kotlin/com/hereliesaz/geministrator")
    private val gatewayName = "ProviderBackedManagedSessionGateway.kt"

    private fun sources() = root.walkTopDown().filter { it.extension == "kt" }.toList().also {
        assertTrue(it.size > 100, "sources not found under ${root.absolutePath}")
    }

    private fun code(file: File) = file.readLines().filterNot {
        val t = it.trim()
        t.startsWith("*") || t.startsWith("//") || t.startsWith("/*")
    }

    @Test
    fun providerSendMessageIsOnlyCalledFromTheGateway() {
        val hits = sources().filter { it.name != gatewayName && !it.path.contains("/providers/") }
            .flatMap { f -> code(f).filter { Regex("""\.sendMessage\(""").containsMatchIn(it) }.map { "${f.name}: ${it.trim()}" } }
        assertEquals(emptyList(), hits, "provider sendMessage outside the gateway; add the cue adapter and the audit row")
    }

    @Test
    fun everyGatewaySendCarriesTheCueAdapterOrIsMemorysOwnText() {
        val lines = code(sources().single { it.name == gatewayName })
        lines.forEachIndexed { i, line ->
            if (!Regex("""\.sendMessage\(""").containsMatchIn(line)) return@forEachIndexed
            val adapted = "withIncomingMemory(" in line || line.contains(", outgoing)")
            val memoryOwn = lines.subList(maxOf(0, i - 4), i).any { "fun sendMemoryMessage" in it }
            assertTrue(adapted || memoryOwn, "unadapted provider message: ${line.trim()}")
        }
    }

    @Test
    fun sessionStartAndPlanDraftUseRecalledMemory() {
        val text = code(sources().single { it.name == gatewayName }).joinToString("\n")
        assertEquals(1, Regex("""provider\.start\(""").findAll(text).count(), "a second provider.start needs the audit")
        assertTrue(Regex("""\.withRecalledMemory\(newSession = true\)\s*\n?.*""").containsMatchIn(text) || "withRecalledMemory(newSession = true)" in text)
        assertTrue("provider.draftPlanWithUsage(request.withRecalledMemory())" in text)
    }
}
