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
            // `outgoing` counts only when the nearest declaration of it just above was built by the cue adapter.
            val adapted = "withIncomingMemory(" in line || (line.contains(", outgoing)") &&
                lines.subList(maxOf(0, i - 8), i).lastOrNull { "val outgoing =" in it }.orEmpty().contains("= withIncomingMemory("))
            val memoryOwn = lines.subList(maxOf(0, i - 4), i).any { "fun sendMemoryMessage" in it }
            assertTrue(adapted || memoryOwn, "unadapted provider message: ${line.trim()}")
        }
    }

    /**
     * Where a model's answer is asked for (not a provider session): every site is listed with how many there are, so a new one fails here
     * until it is wrapped by the scoped cue adapter (DirectChatMemory.voice) or added to docs/passive-memory-tag-audit.md with a reason.
     * Receivers of any name count; the ones that answer a person or a desk, not a model, are listed apart.
     */
    @Test
    fun everyModelAnswerCallSiteIsKnown() {
        val ask = Regex("""(?m)(\b\w+|^[ \t]*)\.answer\(""")
        val found = sources().filter { !it.path.contains("/providers/") }
            .associate { it.name to ask.findAll(code(it).joinToString("\n")).count() }.filterValues { it > 0 }
        val known = mapOf(
            "ApplicationRuntime.kt" to 4, "QueenCallContext.kt" to 1, "CollectiveAnswer.kt" to 1, "DisputeWiring.kt" to 2, "Disputes.kt" to 2,
            "QueenWording.kt" to 1, "ResearchInvestigation.kt" to 1, "OrchestrationDecisions.kt" to 1, "TutorialDirector.kt" to 3, "DirectChatMemory.kt" to 1,
        )
        // The keeper's own answers to an ask, a plan or the host's desk, and the evaluation harness's agent interface.
        val notModels = mapOf(
            "HostDeskSection.kt" to 2, "WorldAsks.kt" to 3, "WorldPrompts.kt" to 3, "KeeperDeskGate.kt" to 1, "HostBridgeEngine.kt" to 4,
            "ControlApi.kt" to 1, "CollectiveEvalHarness.kt" to 1,
        )
        assertEquals(known + notModels, found, "a model answer call site changed; wrap it in the scoped cue adapter or add it to the audit")
    }

    @Test
    fun sessionStartAndPlanDraftUseRecalledMemory() {
        val text = code(sources().single { it.name == gatewayName }).joinToString("\n")
        assertEquals(1, Regex("""provider\.start\(""").findAll(text).count(), "a second provider.start needs the audit")
        assertTrue(Regex("""\.withRecalledMemory\(newSession = true\)\s*\n?.*""").containsMatchIn(text) || "withRecalledMemory(newSession = true)" in text)
        assertTrue("provider.draftPlanWithUsage(request.withRecalledMemory(planDraft = true))" in text)
    }
}
