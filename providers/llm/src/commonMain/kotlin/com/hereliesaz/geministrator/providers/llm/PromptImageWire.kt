package com.hereliesaz.geministrator.providers.llm

import com.hereliesaz.geministrator.PromptImage
import com.hereliesaz.geministrator.PromptImages
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.setBody
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** The four request shapes that take pictures. */
internal enum class ImageWire { Responses, Anthropic, Gemini, Chat }

/** [body], with [images] beside the user's first message. With no pictures it is [body] itself. */
internal fun JsonObject.withImages(wire: ImageWire, images: List<PromptImage>): JsonObject {
    if (images.isEmpty()) return this
    val key = when (wire) {
        ImageWire.Responses -> "input"
        ImageWire.Gemini -> "contents"
        else -> "messages"
    }
    val value = getValue(key)
    val changed: JsonElement = if (value is JsonPrimitive) {
        JsonArray(listOf(userMessage(wire, value, images)))
    } else {
        val messages = value as JsonArray
        val first = messages.first().jsonObject
        val field = if (wire == ImageWire.Gemini) "parts" else "content"
        val content = first.getValue(field)
        val filled = if (wire == ImageWire.Gemini) {
            JsonArray((content as JsonArray) + images.map(::geminiPart))
        } else {
            userContent(wire, content as JsonPrimitive, images)
        }
        JsonArray(listOf(JsonObject(first + (field to filled))) + messages.drop(1))
    }
    return JsonObject(this + (key to changed))
}

private fun userMessage(wire: ImageWire, text: JsonPrimitive, images: List<PromptImage>) = buildJsonObject {
    put("role", "user")
    put("content", userContent(wire, text, images))
}

private fun userContent(wire: ImageWire, text: JsonPrimitive, images: List<PromptImage>): JsonArray {
    val words = buildJsonObject {
        put("type", if (wire == ImageWire.Responses) "input_text" else "text")
        put("text", text)
    }
    val pictures = images.map { image ->
        val url = "data:${image.mediaType};base64,${image.base64}"
        buildJsonObject {
            when (wire) {
                ImageWire.Responses -> { put("type", "input_image"); put("image_url", url) }
                ImageWire.Chat -> { put("type", "image_url"); putJsonObject("image_url") { put("url", url) } }
                else -> {
                    put("type", "image")
                    putJsonObject("source") { put("type", "base64"); put("media_type", image.mediaType); put("data", image.base64) }
                }
            }
        }
    }
    // Anthropic reads pictures best ahead of the words about them.
    return JsonArray(if (wire == ImageWire.Anthropic) pictures + words else listOf(words) + pictures)
}

private fun geminiPart(image: PromptImage) = buildJsonObject {
    putJsonObject("inlineData") { put("mimeType", image.mediaType); put("data", image.base64) }
}

/** [body] as the request's body, carrying whatever pictures [prompt] names. */
internal inline fun <reified T> HttpRequestBuilder.setPromptBody(
    wire: ImageWire,
    prompt: String,
    body: T,
    images: List<PromptImage> = PromptImages.inPrompt(prompt),
) {
    if (images.isEmpty()) setBody(body) else setBody(streamJson.encodeToJsonElement(body).jsonObject.withImages(wire, images))
}

/** The bytes [setPromptBody] would send, for a request Kotlin's HTTP client does not carry. */
internal inline fun <reified T> promptBodyBytes(
    wire: ImageWire,
    prompt: String,
    body: T,
    images: List<PromptImage> = PromptImages.inPrompt(prompt),
): ByteArray = streamJson.encodeToJsonElement(body).jsonObject.withImages(wire, images).toString().encodeToByteArray()
