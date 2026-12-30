package com.hereliesaz.geministrator.providers.cli

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/** How a piece put into a settings file stands there now. */
enum class PieceState { Ok, Changed, Missing }

/**
 * Puts a piece into a settings file a person also writes, and takes exactly it out again (docs/Local-CLI-Agents.md, "Role kits"). Pure: text in,
 * text out. Null means the file is left alone: it is not plain JSON or TOML of the shape expected, or it holds something of the same name.
 *
 * A JSON piece has groups at the top (`hooks`, `mcpServers`). A list in a group is added to at its end; anything else in a group is a new key.
 * Everything else in the file keeps its value and its order, though a JSON file is laid out again. A TOML piece is one or more tables at the end.
 */
object KitPieces {
    fun add(kind: KitFileKind, text: String, piece: String): String? = if (kind == KitFileKind.TomlPiece) addToml(text, piece) else addJson(text, piece)
    fun remove(kind: KitFileKind, text: String, piece: String): String? = if (kind == KitFileKind.TomlPiece) removeToml(text, piece) else removeJson(text, piece)

    /** Whether [text] holds nothing, so a file the app made can go. */
    fun isEmpty(kind: KitFileKind, text: String): Boolean = text.isBlank() || (kind == KitFileKind.JsonPiece && parsed(text)?.isEmpty() == true)

    fun state(kind: KitFileKind, text: String, piece: String): PieceState = when {
        kind == KitFileKind.TomlPiece -> when {
            piece in text -> PieceState.Ok
            text.lines().any { it.trim() in headers(piece) } -> PieceState.Changed
            else -> PieceState.Missing
        }
        else -> {
            val whole = parsed(text)
            val put = parsed(piece)
            when {
                whole == null || put == null -> PieceState.Changed
                put.all { (group, inner) -> inner is JsonObject && inner.all { (key, value) -> holds((whole[group] as? JsonObject)?.get(key), value) } } -> PieceState.Ok
                taken(whole, put) == whole -> PieceState.Missing
                else -> PieceState.Changed
            }
        }
    }

    /** [payload] as a TOML table called [name], with each object in it as a table under that one. JSON's text escapes are TOML's too. */
    fun tomlTable(name: String, payload: JsonObject): String = buildString {
        append("[").append(name).append("]\n")
        payload.filterValues { it !is JsonObject }.forEach { (key, value) -> append(key).append(" = ").append(value).append('\n') }
        payload.forEach { (key, value) ->
            if (value is JsonObject) {
                append("[").append(name).append('.').append(key).append("]\n")
                value.forEach { (inner, text) -> append(JsonPrimitive(inner)).append(" = ").append(text).append('\n') }
            }
        }
    }

    private fun parsed(text: String): JsonObject? = if (text.isBlank()) JsonObject(emptyMap()) else runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()
    private fun written(whole: JsonObject): String = buildString { lay(whole, 0) } + "\n"

    /** [element] over lines, four spaces a level. Not the library's own writer: that one reads a number and writes `1.50` back as `1.5`. */
    private fun StringBuilder.lay(element: JsonElement, level: Int) {
        fun <T> inside(open: Char, close: Char, items: Collection<T>, each: (T) -> Unit) {
            append(open)
            items.forEachIndexed { index, item -> append(if (index == 0) "\n" else ",\n").append("    ".repeat(level + 1)); each(item) }
            if (items.isNotEmpty()) append('\n').append("    ".repeat(level))
            append(close)
        }
        when (element) {
            is JsonObject -> inside('{', '}', element.entries) { (key, value) -> append(JsonPrimitive(key).toString()).append(": "); lay(value, level + 1) }
            is JsonArray -> inside('[', ']', element) { lay(it, level + 1) }
            is JsonPrimitive -> append(element.toString())
        }
    }

    private fun holds(there: JsonElement?, value: JsonElement): Boolean = if (value is JsonArray) there is JsonArray && there.containsAll(value) else there == value

    private fun addJson(text: String, piece: String): String? {
        val whole = parsed(text) ?: return null
        val put = parsed(piece) ?: return null
        val result = whole.toMutableMap()
        for ((group, inner) in put) {
            val old = result[group] ?: JsonObject(emptyMap())
            if (old !is JsonObject || inner !is JsonObject) return null
            val merged = old.toMutableMap()
            for ((key, value) in inner) {
                val there = merged[key]
                merged[key] = when {
                    there == null -> value
                    there is JsonArray && value is JsonArray -> JsonArray(there.toMutableList().apply { addAll(value) })
                    else -> return null
                }
            }
            result[group] = JsonObject(merged)
        }
        return written(JsonObject(result))
    }

    private fun removeJson(text: String, piece: String): String? {
        val whole = parsed(text) ?: return null
        val left = taken(whole, parsed(piece) ?: return null)
        return if (left == whole) text else written(left)
    }

    /** [whole] without [piece]: a key of the app's own goes whatever it says now; from a list go the entries that are still as written. */
    private fun taken(whole: JsonObject, piece: JsonObject): JsonObject {
        val result = whole.toMutableMap()
        for ((group, inner) in piece) {
            val old = result[group] as? JsonObject ?: continue
            if (inner !is JsonObject) continue
            val left = old.toMutableMap()
            for ((key, value) in inner) {
                val there = left[key]
                if (value !is JsonArray) { left.remove(key); continue }
                if (there !is JsonArray) continue
                val kept = there.toMutableList()
                value.forEach { entry -> kept.lastIndexOf(entry).takeIf { it >= 0 }?.let(kept::removeAt) }
                if (kept.isEmpty() && there.isNotEmpty()) left.remove(key) else left[key] = JsonArray(kept)
            }
            if (left.isEmpty() && old.isNotEmpty()) result.remove(group) else result[group] = JsonObject(left)
        }
        return JsonObject(result)
    }

    /** The lines of [piece] that open a table. */
    private fun headers(piece: String): Set<String> = piece.lines().filter { it.startsWith("[") }.toSet()

    private fun addToml(text: String, piece: String): String? {
        val lines = text.lines().map { it.trim() }
        // A table cannot be added to one that is written on a single line, nor be there twice.
        val group = piece.removePrefix("[").substringBefore('.')
        if (lines.any { it in headers(piece) || it.replace("\"", "").substringBefore('=', "").trim() == group }) return null
        return text + (if (text.isEmpty() || text.endsWith("\n")) "" else "\n") + (if (text.isBlank()) "" else "\n") + piece
    }

    private fun removeToml(text: String, piece: String): String {
        if ("\n\n$piece" in text) return text.replaceFirst("\n\n$piece", "\n")
        if (piece in text) return text.replaceFirst(piece, "")
        // Something rewrote it. The tables are still told by their names; one ends at the next, at an empty line or at a comment.
        val mine = headers(piece)
        var inside = false
        return text.lines().filterNot { line ->
            val now = line.trim()
            if (now in mine) inside = true else if (now.isEmpty() || now.startsWith("#") || now.startsWith("[")) inside = false
            inside
        }.joinToString("\n")
    }
}
