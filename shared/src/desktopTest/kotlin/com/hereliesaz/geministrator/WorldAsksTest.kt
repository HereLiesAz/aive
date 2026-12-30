package com.hereliesaz.geministrator

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import com.hereliesaz.geministrator.mcp.McpConsentDecision
import com.hereliesaz.geministrator.mcp.McpConsentRequest
import com.hereliesaz.geministrator.mcp.McpElicitationChoice
import com.hereliesaz.geministrator.mcp.McpElicitationField
import com.hereliesaz.geministrator.mcp.McpElicitationFieldKind
import com.hereliesaz.geministrator.mcp.McpElicitationRequest
import com.hereliesaz.geministrator.mcp.PromptingMcpConsentGate
import com.hereliesaz.geministrator.mcp.PromptingMcpElicitationGate
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertNull

/** The MCP questions and the platform's are cards in the world's Asks stack, not dialogs; the call holds until the card is answered. */
class WorldAsksTest {
    private val consent = McpConsentRequest("srv", "Notes", "https://notes.example", "append_note", "{\"text\":\"buy paint\"}", "run-1")

    @Test
    fun aConsentQuestionHoldsTheCallUntilTheKeeperAnswers() = runBlocking {
        val gate = PromptingMcpConsentGate()
        val decision = async(start = CoroutineStart.UNDISPATCHED) { gate.decide(consent) }
        assertEquals(consent, gate.pending.value, "the card has something to show while the call waits")
        assertEquals(false, decision.isCompleted)
        gate.answer(McpConsentDecision.AllowForRun)
        assertEquals(McpConsentDecision.AllowForRun, decision.await())
        assertNull(gate.pending.value, "answered, the card goes")
    }

    private fun draw(asks: WorldAsks, name: String): ByteArray {
        val bytes = ImageComposeScene(width = 720, height = 760, density = Density(1f)) {
            LoadAzphaltFonts()
            Box(Modifier.fillMaxSize().background(Color(0xFF103B45)).padding(16.dp), contentAlignment = Alignment.BottomCenter) {
                Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) { WorldAskCards(asks) }
            }
        }.use { scene ->
            scene.render(0L)
            scene.render(100_000_000L)
            requireNotNull(scene.render(200_000_000L).encodeToData(EncodedImageFormat.PNG)).bytes
        }
        ScreenshotChecks.check(name, bytes, 720, 760)
        System.getenv("AIVE_SHOTS")?.let { File(it, "$name.png").apply { parentFile.mkdirs() }.writeBytes(bytes) }
        return bytes
    }

    @Test
    fun theConsentCardIsDrawnInTheHudLanguage() = runBlocking {
        val gate = PromptingMcpConsentGate()
        val decision = async(start = CoroutineStart.UNDISPATCHED) { gate.decide(consent) }
        assertTrue(draw(WorldAsks(mcpConsent = gate), "ask-mcp-consent").isNotEmpty())
        gate.answer(McpConsentDecision.Deny)
        decision.await()
        Unit
    }

    @Test
    fun theFormAndThePlatformsCardsAreDrawn() = runBlocking {
        val gate = PromptingMcpElicitationGate()
        val form = McpElicitationRequest.Form(
            "srv", "Notes", "https://notes.example", "append_note", "Which notebook?", "run-1",
            listOf(
                McpElicitationField("title", "Title", null, McpElicitationFieldKind.Text, required = true),
                McpElicitationField("pin", "Pin it", "Keeps it at the top.", McpElicitationFieldKind.Flag, required = false),
                McpElicitationField(
                    "book", "Notebook", null, McpElicitationFieldKind.SingleChoice, required = true,
                    choices = listOf(McpElicitationChoice("a", "Mural"), McpElicitationChoice("b", "Hive")),
                ),
            ),
        )
        val answer = async(start = CoroutineStart.UNDISPATCHED) { gate.elicit(form) }
        val typed = PromptingMcpElicitationGate()
        val secret = async(start = CoroutineStart.UNDISPATCHED) { typed.elicit(McpElicitationRequest.Secret("DOCS_TOKEN", "To read the docs.", "run-1")) }
        assertTrue(draw(WorldAsks(mcpElicitation = typed), "ask-secret").isNotEmpty())
        typed.answer(com.hereliesaz.geministrator.mcp.McpElicitationResponse.Cancel)
        secret.await()
        val update = PlatformAsk("update", "A newer version is out", "Version 0.92.52 fixes the free Sources.", listOf(PlatformAskAction("Open release") {}, PlatformAskAction("Later") {}))
        assertTrue(draw(WorldAsks(mcpElicitation = gate, platform = listOf(update)), "ask-mcp-form").isNotEmpty())
        gate.answer(com.hereliesaz.geministrator.mcp.McpElicitationResponse.Cancel)
        answer.await()
        Unit
    }
}
