package com.hereliesaz.geministrator.providers.llm

import com.hereliesaz.geministrator.PromptImage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PromptImageWireTest {
    private val images = listOf(PromptImage("image/png", "QUJD"))
    private fun body(json: String) = Json.parseToJsonElement(json).jsonObject

    @Test
    fun eachShapeCarriesThePictureAndNoPicturesChangesNothing() {
        val responses = body("""{"input":"hi"}""")
        assertSame(responses, responses.withImages(ImageWire.Responses, emptyList()))
        assertTrue("\"input_image\"" in responses.withImages(ImageWire.Responses, images).toString())
        val anthropic = body("""{"messages":[{"role":"user","content":"hi"}]}""").withImages(ImageWire.Anthropic, images).toString()
        assertTrue(anthropic.indexOf("\"media_type\":\"image/png\"") < anthropic.indexOf("\"text\":\"hi\""))
        val chat = body("""{"messages":[{"role":"user","content":"hi"}]}""").withImages(ImageWire.Chat, images).toString()
        assertTrue("data:image/png;base64,QUJD" in chat)
        val gemini = body("""{"contents":[{"role":"user","parts":[{"text":"hi"}]}]}""").withImages(ImageWire.Gemini, images)
        assertTrue("\"inlineData\"" in gemini.toString())
    }
}
