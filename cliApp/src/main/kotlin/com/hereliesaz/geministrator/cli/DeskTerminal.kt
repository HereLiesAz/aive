package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.TerminalPassphrase
import com.hereliesaz.geministrator.mcpbridge.ControlUnreachable
import com.hereliesaz.geministrator.mcpbridge.HttpControlTransport
import java.io.File
import java.io.InputStream
import java.util.concurrent.BlockingQueue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Reaches the headless engine's desk: its key is unlocked with the passphrase the keeper types, and neither is ever an argument or printed. */
object DeskConnection {
    fun transport(
        passphrase: () -> String,
        directory: File = HeadlessEngine.defaultDirectory(),
        env: Map<String, String> = System.getenv(),
    ): HttpControlTransport {
        val discovered = runCatching { Json.parseToJsonElement(File(directory, "control/control.json").readText()) as? JsonObject }.getOrNull()
        val url = env["AIVE_HEADLESS_CONTROL_URL"]?.takeIf(String::isNotBlank)
            ?: (discovered?.get("url") as? JsonPrimitive)?.contentOrNull
            ?: throw ControlUnreachable("The Aive headless engine is not running. Start 'aive serve'.")
        val tokenFile = env["AIVE_HEADLESS_TOKEN_FILE"]?.takeIf(String::isNotBlank)
            ?: (discovered?.get("tokenFile") as? JsonPrimitive)?.contentOrNull
            ?: File(directory, "control/control-token").absolutePath
        val deskFile = env["AIVE_HEADLESS_DESK_TOKEN_FILE"]?.takeIf(String::isNotBlank)
            ?: (discovered?.get("deskTokenFile") as? JsonPrimitive)?.contentOrNull
            ?: File(directory, "control/desk-token").absolutePath
        val locked = TerminalPassphrase(File(deskFile))
        if (!locked.isSet) throw ControlUnreachable("No terminal passphrase is set. Run 'aive desk --set-passphrase'.")
        val key = locked.unlock(passphrase()) ?: throw ControlUnreachable("That is not the terminal passphrase.")
        return HttpControlTransport(
            url,
            token = { runCatching { File(tokenFile).readText().trim() }.getOrNull()?.takeIf(String::isNotEmpty) },
            extraHeaders = { mapOf("X-Aive-Desk" to key) },
        )
    }
}

/** Reads single keys from a terminal: raw mode through `stty` where there is one, whole lines (the first letter counts) where there is not. */
internal class DeskTerminal(private val input: InputStream = System.`in`) {
    private var saved: String? = null

    /** Puts a real terminal in single-key mode; false where `stty` or a terminal is missing, and keys then need Enter. */
    fun enterRaw(): Boolean {
        if (interactiveConsole() == null) return false
        val before = stty("-g") ?: return false
        if (stty("-icanon", "-echo", "min", "1") == null) return false
        saved = before.trim()
        return true
    }

    /** Stops the terminal showing what is typed, until [restore]; false where the input is not a terminal `stty` can reach. */
    fun hideTyping(): Boolean {
        val before = stty("-g") ?: return false
        if (stty("-echo") == null) return false
        saved = before.trim()
        return true
    }

    fun restore() {
        saved?.let { stty(it) }
        saved = null
    }

    /** Feeds [queue] with keys until the input ends, then [DeskKey.End]. Run on its own thread. */
    fun pump(queue: BlockingQueue<DeskKey>, raw: Boolean) {
        try {
            while (true) {
                val c = input.read()
                if (c < 0) break
                val ch = c.toChar()
                when {
                    ch == '\u001B' -> {
                        // An arrow key arrives as ESC [ A or ESC [ B.
                        if (raw && input.available() >= 2) {
                            input.read()
                            when (input.read().toChar()) { 'A' -> queue.put(DeskKey.Up); 'B' -> queue.put(DeskKey.Down); else -> queue.put(DeskKey.Other) }
                        } else queue.put(DeskKey.Other)
                    }
                    ch == '\n' || ch == '\r' -> if (!raw) Unit else queue.put(DeskKey.Other)
                    raw -> queue.put(DeskKeys.fromChar(ch))
                    else -> {
                        // Line mode: the first letter of the line is the key; the rest of the line is dropped.
                        queue.put(DeskKeys.fromChar(ch))
                        while (true) { val n = input.read(); if (n < 0 || n.toChar() == '\n') break }
                    }
                }
            }
        } finally {
            queue.put(DeskKey.End)
        }
    }

    private fun stty(vararg args: String): String? = runCatching {
        val process = ProcessBuilder(listOf("stty") + args).redirectInput(ProcessBuilder.Redirect.INHERIT).redirectErrorStream(true).start()
        val text = process.inputStream.bufferedReader().readText()
        if (process.waitFor() == 0) text else null
    }.getOrNull()
}
