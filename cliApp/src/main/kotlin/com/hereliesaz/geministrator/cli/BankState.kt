package com.hereliesaz.geministrator.cli

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put

/** What a plain file in the bank directory held when it was last sealed or opened: [hash] of its content, and its size and time then. */
internal data class HeldFile(val hash: String, val size: Long, val modified: Long)

/**
 * What this device knows about one memory branch, in `store.json` beside the banks. [cursor] is the commit it has read up to; the bank
 * directory holds what that commit holds. The user's choices ([remote], [back], [forward], [neighbours]) are here too. No key and no
 * memory text is.
 */
internal data class BankState(
    val cursor: String? = null,
    /** Commits read since [cursor] that the next commit joins to it. */
    val joined: List<String> = emptyList(),
    /** Every path of the branch and the object it holds, with what is not committed yet. */
    val entries: Map<String, String> = emptyMap(),
    /** Paths in [entries] that no commit of this device's line holds yet. */
    val dirty: Set<String> = emptySet(),
    val held: Map<String, HeldFile> = emptyMap(),
    /** The latest commit of each bank, by its sealed name. */
    val heads: Map<String, String> = emptyMap(),
    /** Commits of a bank that its next commit continues besides its head. */
    val alsoFrom: Map<String, List<String>> = emptyMap(),
    /** Chats that are archived and not yet in their run's bank. */
    val unbanked: List<String> = emptyList(),
    /** True while a bank this device wrote may have work left in its queue. */
    val undrained: Boolean = false,
    val project: String? = null,
    val remote: String? = null,
    val back: Int? = null,
    val forward: Int? = null,
    val neighbours: List<String> = emptyList(),
) {
    fun write(file: File) {
        val root = buildJsonObject {
            put("format", FORMAT)
            cursor?.let { put("cursor", it) }
            put("joined", strings(joined))
            put("entries", JsonObject(entries.toSortedMap().mapValues { JsonPrimitive(it.value) }))
            put("dirty", strings(dirty.sorted()))
            put("held", JsonObject(held.toSortedMap().mapValues { (_, h) ->
                buildJsonObject { put("hash", h.hash); put("size", h.size); put("modified", h.modified) }
            }))
            put("heads", JsonObject(heads.toSortedMap().mapValues { JsonPrimitive(it.value) }))
            put("alsoFrom", JsonObject(alsoFrom.toSortedMap().mapValues { strings(it.value) }))
            put("unbanked", strings(unbanked))
            put("undrained", undrained)
            project?.let { put("project", it) }
            remote?.let { put("remote", it) }
            back?.let { put("back", it) }
            forward?.let { put("forward", it) }
            put("neighbours", strings(neighbours))
        }
        val temp = File(file.path + ".tmp")
        temp.writeText(Json.encodeToString(JsonObject.serializer(), root))
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    companion object {
        private const val FORMAT = "aive-bank-state-v1"

        private fun strings(values: Collection<String>) = JsonArray(values.map(::JsonPrimitive))

        fun read(file: File): BankState {
            if (!file.isFile) return BankState()
            // A file that does not parse is an error the user sees, never an empty state: that would start the branch over.
            val root = try {
                Json.parseToJsonElement(file.readText()).jsonObject
            } catch (damaged: Exception) {
                throw MemoryRefused("$file cannot be read; nothing was changed.")
            }
            if (root["format"]?.jsonPrimitive?.contentOrNull != FORMAT) throw MemoryRefused("$file is not a memory store of this version.")
            fun text(key: String) = root[key]?.jsonPrimitive?.contentOrNull
            fun list(key: String) = root[key]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
            fun map(key: String) = root[key]?.jsonObject?.mapValues { it.value.jsonPrimitive.content }.orEmpty()
            return BankState(
                cursor = text("cursor"),
                joined = list("joined"),
                entries = map("entries"),
                dirty = list("dirty").toSet(),
                held = root["held"]?.jsonObject?.mapValues { (_, value) ->
                    val h = value.jsonObject
                    HeldFile(h.getValue("hash").jsonPrimitive.content, h.getValue("size").jsonPrimitive.long, h.getValue("modified").jsonPrimitive.long)
                }.orEmpty(),
                heads = map("heads"),
                alsoFrom = root["alsoFrom"]?.jsonObject?.mapValues { (_, value) -> value.jsonArray.map { it.jsonPrimitive.content } }.orEmpty(),
                unbanked = list("unbanked"),
                undrained = root["undrained"]?.jsonPrimitive?.booleanOrNull ?: false,
                project = text("project"),
                remote = text("remote"),
                back = root["back"]?.jsonPrimitive?.intOrNull,
                forward = root["forward"]?.jsonPrimitive?.intOrNull,
                neighbours = list("neighbours"),
            )
        }
    }
}
