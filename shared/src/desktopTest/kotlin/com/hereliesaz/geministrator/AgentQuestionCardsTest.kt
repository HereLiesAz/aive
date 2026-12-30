package com.hereliesaz.geministrator

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import com.hereliesaz.geministrator.agentui.AgentUi
import com.hereliesaz.geministrator.agentui.AgentUiComponent
import com.hereliesaz.geministrator.agentui.AgentUiParse
import com.hereliesaz.geministrator.agentui.AgentUiValue
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** An agent's question is a card in the Asks stack: the form it described, in the HUD's language, answered through the ordinary path. */
class AgentQuestionCardsTest {
    private val message = """
        Before I deploy, I need a decision.
        ```a2ui
        {"surfaceUpdate": {"surfaceId": "deploy", "components": [
          {"id": "root", "component": {"Column": {"children": {"explicitList": ["title", "plan", "replicas", "yes"]}}}},
          {"id": "title", "component": {"Text": {"text": {"literalString": "Deploy?"}, "usageHint": "h2"}}},
          {"id": "plan", "component": {"MultipleChoice": {"selections": {"literalArray": ["small"]}, "options": [{"label": {"literalString": "Small"}, "value": "small"}, {"label": {"literalString": "Large"}, "value": "large"}], "maxAllowedSelections": 1}}},
          {"id": "replicas", "component": {"TextField": {"label": {"literalString": "Replicas"}, "textFieldType": "number"}}},
          {"id": "yes", "component": {"Button": {"child": "yes-label", "primary": true, "action": {"name": "confirm"}}}},
          {"id": "yes-label", "component": {"Text": {"text": {"literalString": "Deploy"}}}}
        ]}}
        {"beginRendering": {"surfaceId": "deploy", "root": "root", "catalogId": "aive.keeper.v1"}}
        ```
    """.trimIndent()

    private val request = assertIs<AgentUiParse.Request>(AgentUi.parse(message)).request
    private val confirm = request.components["yes"] as AgentUiComponent.Action

    @Test
    fun aNumberFieldThatHoldsWordsIsSaidSoAndNothingIsSent() {
        val wrong = encodeAgentAnswer(request, confirm, mapOf("replicas" to AgentUiValue.Text("lots")))
        assertEquals(AgentAnswerProblemKind.NotANumber, (wrong.exceptionOrNull() as AgentAnswerProblem).kind)
        val right = encodeAgentAnswer(request, confirm, mapOf("replicas" to AgentUiValue.Text("3"), "plan" to AgentUiValue.Choices(listOf("large"))))
        assertTrue(right.getOrThrow().contains("\"confirm\""))
    }

    @Test
    fun theQuestionIsDrawnInTheHudLanguage() {
        val bytes = ImageComposeScene(width = 440, height = 400, density = Density(1f)) {
            LoadAzphaltFonts()
            Box(Modifier.fillMaxSize().background(Color(0xFF103B45)).padding(24.dp), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.width(360.dp).background(Color(0xD9061A1C)).padding(16.dp)) {
                    AgentQuestionCard(AgentQuestion("r", "t", "Deployer", message)) { null }
                }
            }
        }.use { scene ->
            scene.render(0L); scene.render(100_000_000L); scene.render(500_000_000L)
            requireNotNull(scene.render(900_000_000L).encodeToData(EncodedImageFormat.PNG)).bytes
        }
        ScreenshotChecks.check("agent question", bytes, 440, 400)
        System.getenv("AIVE_SHOTS")?.let { File(it, "agent-question.png").apply { parentFile.mkdirs() }.writeBytes(bytes) }
    }

    @Test
    fun aQuestionThatIsOnlyWordsGetsALineToAnswerIn() {
        val bytes = ImageComposeScene(width = 440, height = 260, density = Density(1f)) {
            LoadAzphaltFonts()
            Box(Modifier.fillMaxSize().background(Color(0xFF103B45)).padding(24.dp), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.width(360.dp).background(Color(0xD9061A1C)).padding(16.dp)) {
                    AgentQuestionCard(AgentQuestion("r", "t", "Deployer", "Which branch should I use?")) { null }
                }
            }
        }.use { scene ->
            scene.render(0L); scene.render(100_000_000L); scene.render(500_000_000L)
            requireNotNull(scene.render(900_000_000L).encodeToData(EncodedImageFormat.PNG)).bytes
        }
        ScreenshotChecks.check("agent question words", bytes, 440, 260)
    }
}
