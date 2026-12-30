package com.hereliesaz.geministrator.providers.lfm

import com.hereliesaz.geministrator.providers.lfm.LfmChatPrompt.Message
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** Each expectation is what the chat template of Qwen/Qwen3-0.6B writes for the same conversation, run through Jinja. */
class Qwen3ChatPromptTest {
    private val weather = LfmChatPrompt.ToolSpec(
        "weather", "Weather for a city",
        buildJsonObject { put("type", "object"); putJsonObject("properties") { putJsonObject("city") { put("type", "string") } } },
    )
    private val declared = "# Tools\n\nYou may call one or more functions to assist with the user query.\n\nYou are provided with function signatures within <tools></tools> XML tags:\n<tools>\n" +
        "{\"type\": \"function\", \"function\": {\"name\": \"weather\", \"description\": \"Weather for a city\", \"parameters\": {\"type\": \"object\", \"properties\": {\"city\": {\"type\": \"string\"}}}}}\n" +
        "</tools>\n\nFor each function call, return a json object with function name and arguments within <tool_call></tool_call> XML tags:\n<tool_call>\n{\"name\": <function-name>, \"arguments\": <args-json-object>}\n</tool_call><|im_end|>\n"

    private fun call(city: String) = LfmChatPrompt.ToolCall("weather", JsonObject(mapOf("city" to JsonPrimitive(city))))

    @Test
    fun aQuestionAlone() {
        assertEquals("<|im_start|>user\nHi é<|im_end|>\n<|im_start|>assistant\n", Qwen3ChatPrompt.format(listOf(Message.User("Hi é"))))
    }

    @Test
    fun withoutThinkingItsThoughtIsWrittenEmpty() {
        assertEquals(
            "<|im_start|>system\nBe brief.<|im_end|>\n<|im_start|>user\nHi<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n",
            Qwen3ChatPrompt.format(listOf(Message.System("Be brief."), Message.User("Hi")), enableThinking = false),
        )
    }

    @Test
    fun toolsAreDeclaredAfterTheSystemText() {
        assertEquals(
            "<|im_start|>system\nBe brief.\n\n$declared<|im_start|>user\nWeather?<|im_end|>\n<|im_start|>assistant\n",
            Qwen3ChatPrompt.format(listOf(Message.System("Be brief."), Message.User("Weather?")), listOf(weather)),
        )
    }

    @Test
    fun theResultsOfOneTurnGoBackTogether() {
        assertEquals(
            "<|im_start|>system\n$declared<|im_start|>user\nWeather?<|im_end|>\n<|im_start|>assistant\n" +
                "<tool_call>\n{\"name\": \"weather\", \"arguments\": {\"city\": \"Paris\"}}\n</tool_call>\n<tool_call>\n{\"name\": \"weather\", \"arguments\": {\"city\": \"Rome\"}}\n</tool_call><|im_end|>\n" +
                "<|im_start|>user\n<tool_response>\nsunny\n</tool_response>\n<tool_response>\nrain\n</tool_response><|im_end|>\n<|im_start|>assistant\n",
            Qwen3ChatPrompt.format(
                listOf(Message.User("Weather?"), Message.Assistant("", toolCalls = listOf(call("Paris"), call("Rome"))), Message.Tool("sunny"), Message.Tool("rain")),
                listOf(weather),
            ),
        )
    }

    @Test
    fun onlyWhatWasThoughtSinceTheLastQuestionIsKept() {
        assertEquals(
            "<|im_start|>user\nA?<|im_end|>\n<|im_start|>assistant\nOne.<|im_end|>\n<|im_start|>user\nB?<|im_end|>\n" +
                "<|im_start|>assistant\n<think>\nneed it\n</think>\n\nLet me see.\n<tool_call>\n{\"name\": \"weather\", \"arguments\": {\"city\": \"Oslo\"}}\n</tool_call><|im_end|>\n" +
                "<|im_start|>user\n<tool_response>\nsnow\n</tool_response><|im_end|>\n<|im_start|>assistant\n",
            Qwen3ChatPrompt.format(
                listOf(
                    Message.User("A?"), Message.Assistant("One.", thinking = "old"), Message.User("B?"),
                    Message.Assistant("Let me see.", thinking = "need it", toolCalls = listOf(call("Oslo"))), Message.Tool("snow"),
                ),
            ),
        )
    }

    @Test
    fun aCallWrittenAsJsonIsReadWithItsTypes() {
        val reply = LfmToolCallParser.parse(
            "<think>\nI should look.\n</think>\n\n<tool_call>\n{\"name\": \"weather\", \"arguments\": {\"city\": \"Paris\", \"days\": 3}}\n</tool_call><|im_end|>",
            openedThought = false,
        )
        assertEquals("I should look.", reply.thought)
        assertEquals("", reply.text)
        assertTrue(reply.problems.isEmpty())
        val call = reply.toolCalls.single()
        assertEquals("weather", call.name)
        assertEquals(buildJsonObject { put("city", "Paris"); put("days", 3) }, LfmToolCallParser.argumentsJson(call, null))
    }

    @Test
    fun argumentsWrittenAsTextAreReadAndACallThatIsNoJsonIsAProblem() {
        val asText = LfmToolCallParser.parse("<tool_call>{\"name\":\"weather\",\"arguments\":\"{\\\"city\\\":\\\"Rome\\\"}\"}</tool_call>", openedThought = false)
        assertEquals(JsonPrimitive("Rome"), LfmToolCallParser.argumentsJson(asText.toolCalls.single(), null)["city"])
        val broken = LfmToolCallParser.parse("<tool_call>{\"name\": \"weather\", </tool_call>", openedThought = false)
        assertTrue(broken.toolCalls.isEmpty())
        assertTrue(broken.problems.isNotEmpty())
    }
}
