package com.hereliesaz.geministrator.providers.lfm

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Qwen3's chat format, for a runtime that takes a prompt already written out (see [LfmChatPrompt], whose messages it takes). The turns are
 * marked as LFM3's are; the rest differs: a tool is declared as an OpenAI-style function object with instructions around it, the model asks for one
 * with a JSON object (`<tool_call>{"name": …, "arguments": …}</tool_call>`, read by [LfmToolCallParser]), results go back inside a user turn, and
 * the model opens its thought itself.
 *
 * It writes what the model's own chat template (Qwen/Qwen3-0.6B) writes; `Qwen3ChatPromptTest` holds output of that template, case by case.
 */
object Qwen3ChatPrompt {
    /** The prompt for [messages], ending where the model starts to write; with [enableThinking] false its thought is written empty for it. */
    fun format(
        messages: List<LfmChatPrompt.Message>,
        tools: List<LfmChatPrompt.ToolSpec> = emptyList(),
        enableThinking: Boolean = true,
    ): String = buildString {
        val system = (messages.firstOrNull() as? LfmChatPrompt.Message.System)?.content
        if (tools.isNotEmpty()) {
            append(LfmChatPrompt.TURN_START).append("system\n")
            if (system != null) append(system).append("\n\n")
            append(TOOLS_BEFORE)
            tools.forEach { append('\n').append(LfmChatPrompt.toJson(declaration(it))) }
            append(TOOLS_AFTER).append(LfmChatPrompt.TURN_END).append('\n')
        } else if (system != null) {
            turn("system", system)
        }

        val lastQuestion = messages.indexOfLast { it is LfmChatPrompt.Message.User }
            .let { if (it < 0) messages.lastIndex else it }
        messages.forEachIndexed { index, message ->
            when (message) {
                is LfmChatPrompt.Message.User -> turn("user", message.content)
                is LfmChatPrompt.Message.System -> if (index > 0) turn("system", message.content)
                is LfmChatPrompt.Message.Assistant -> {
                    append(LfmChatPrompt.TURN_START).append("assistant\n")
                    val thought = message.thinking.orEmpty()
                    // Only what was thought since the last question is kept.
                    if (index > lastQuestion && (index == messages.lastIndex || thought.isNotEmpty())) {
                        append("<think>\n").append(thought.trim('\n')).append("\n</think>\n\n").append(message.content.trimStart('\n'))
                    } else {
                        append(message.content)
                    }
                    message.toolCalls.forEachIndexed { number, call ->
                        if (number > 0 || message.content.isNotEmpty()) append('\n')
                        append("<tool_call>\n{\"name\": \"").append(call.name).append("\", \"arguments\": ")
                            .append(LfmChatPrompt.toJson(call.arguments)).append("}\n</tool_call>")
                    }
                    append(LfmChatPrompt.TURN_END).append('\n')
                }
                is LfmChatPrompt.Message.Tool -> {
                    if (messages.getOrNull(index - 1) !is LfmChatPrompt.Message.Tool) append(LfmChatPrompt.TURN_START).append("user")
                    append("\n<tool_response>\n").append(message.content).append("\n</tool_response>")
                    if (messages.getOrNull(index + 1) !is LfmChatPrompt.Message.Tool) append(LfmChatPrompt.TURN_END).append('\n')
                }
            }
        }
        append(LfmChatPrompt.TURN_START).append("assistant\n")
        if (!enableThinking) append("<think>\n\n</think>\n\n")
    }

    private fun StringBuilder.turn(role: String, content: String) {
        append(LfmChatPrompt.TURN_START).append(role).append('\n').append(content).append(LfmChatPrompt.TURN_END).append('\n')
    }

    private fun declaration(tool: LfmChatPrompt.ToolSpec): JsonObject =
        JsonObject(linkedMapOf("type" to JsonPrimitive("function"), "function" to tool.toJsonObject()))

    private const val TOOLS_BEFORE = "# Tools\n\nYou may call one or more functions to assist with the user query.\n\n" +
        "You are provided with function signatures within <tools></tools> XML tags:\n<tools>"

    private const val TOOLS_AFTER = "\n</tools>\n\nFor each function call, return a json object with function name and arguments within " +
        "<tool_call></tool_call> XML tags:\n<tool_call>\n{\"name\": <function-name>, \"arguments\": <args-json-object>}\n</tool_call>"
}
