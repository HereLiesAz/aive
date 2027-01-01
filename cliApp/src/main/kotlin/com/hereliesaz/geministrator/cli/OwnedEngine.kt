package com.hereliesaz.geministrator.cli

import java.io.BufferedReader
import java.io.PrintStream
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * `aive serve --owned`: the engine `aive-cli` runs for itself (docs/CLI.md). The process that started it holds the only ends of its input
 * and output. It says when it is listening, and it stops when its input closes, so it never outlives its terminal. `--look` is for a
 * one-off listing: nothing is resumed or scheduled.
 */
internal class OwnedEngine(
    val lookOnly: Boolean,
    private val input: BufferedReader = System.`in`.bufferedReader(),
    private val output: PrintStream = System.out,
) {
    /** The line `aive-cli` waits for. Lines that start with [MARK] are for it; any other is for a person. */
    fun ready(address: String) = say(JsonObject(mapOf("ready" to JsonPrimitive(address))))

    private fun say(message: JsonObject) {
        output.println("$MARK $message")
        output.flush()
    }

    /**
     * Answers what the owner asks, one line at a time, with [answer] (nothing, where none is given). Returns when the owner closes the
     * pipe, or ends.
     */
    suspend fun follow(answer: suspend (String) -> JsonObject? = { null }) {
        while (true) {
            val line = input.readLine() ?: return
            answer(line)?.let(::say)
        }
    }

    companion object {
        const val MARK = "@aive"

        /** The engine's `serve` arguments: none for the daemon, `--owned [--look]` for a terminal's own. */
        fun of(args: List<String>): OwnedEngine? = when (args) {
            emptyList<String>() -> null
            listOf("--owned") -> OwnedEngine(lookOnly = false)
            listOf("--owned", "--look") -> OwnedEngine(lookOnly = true)
            else -> throw IllegalArgumentException("Usage: aive serve")
        }
    }
}
