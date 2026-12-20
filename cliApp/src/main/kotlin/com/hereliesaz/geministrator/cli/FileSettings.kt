package com.hereliesaz.geministrator.cli

import com.russhwolf.settings.Settings
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * The app's [Settings] contract kept in one JSON file, so the lineage log and the bank registry (which the memory layer stores through
 * [Settings]) travel with the banks in `--bank-dir` instead of living in a per-user preferences store.
 *
 * Each write replaces the file atomically (write a sibling, then move it over), so a reader never sees half a file. With [readOnly] the
 * file is read once and writes stay in this object: a `cues` run can record its own run and parents for its lineage without touching disk.
 */
internal class FileSettings(private val file: File, private val readOnly: Boolean) : Settings {
    private val values = linkedMapOf<String, Pair<String, String>>()

    init {
        if (file.isFile) {
            val root = Json.parseToJsonElement(file.readText()).jsonObject
            root["entries"]?.jsonArray?.forEach { entry ->
                val e = entry.jsonObject
                values[e.getValue("k").jsonPrimitive.content] = e.getValue("t").jsonPrimitive.content to e.getValue("v").jsonPrimitive.content
            }
        }
    }

    @Synchronized private fun put(key: String, type: String, value: String) {
        values[key] = type to value
        flush()
    }

    @Synchronized private fun flush() {
        if (readOnly) return
        val root: JsonObject = buildJsonObject {
            put("format", "aive-memory-index-v1")
            put("entries", buildJsonArray {
                values.toSortedMap().forEach { (k, tv) ->
                    add(buildJsonObject { put("k", k); put("t", tv.first); put("v", tv.second) })
                }
            })
        }
        file.absoluteFile.parentFile?.mkdirs()
        val temp = File(file.absoluteFile.parentFile, file.name + ".tmp")
        temp.writeText(Json.encodeToString(JsonObject.serializer(), root))
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    @Synchronized private fun raw(key: String, type: String): String? = values[key]?.takeIf { it.first == type }?.second

    override val keys: Set<String> @Synchronized get() = values.keys.toSet()
    override val size: Int @Synchronized get() = values.size
    @Synchronized override fun clear() { values.clear(); flush() }
    @Synchronized override fun remove(key: String) { values.remove(key); flush() }
    @Synchronized override fun hasKey(key: String): Boolean = key in values

    override fun putInt(key: String, value: Int) = put(key, "i", value.toString())
    override fun getInt(key: String, defaultValue: Int): Int = getIntOrNull(key) ?: defaultValue
    override fun getIntOrNull(key: String): Int? = raw(key, "i")?.toIntOrNull()
    override fun putLong(key: String, value: Long) = put(key, "l", value.toString())
    override fun getLong(key: String, defaultValue: Long): Long = getLongOrNull(key) ?: defaultValue
    override fun getLongOrNull(key: String): Long? = raw(key, "l")?.toLongOrNull()
    override fun putString(key: String, value: String) = put(key, "s", value)
    override fun getString(key: String, defaultValue: String): String = getStringOrNull(key) ?: defaultValue
    override fun getStringOrNull(key: String): String? = raw(key, "s")
    override fun putFloat(key: String, value: Float) = put(key, "f", value.toString())
    override fun getFloat(key: String, defaultValue: Float): Float = getFloatOrNull(key) ?: defaultValue
    override fun getFloatOrNull(key: String): Float? = raw(key, "f")?.toFloatOrNull()
    override fun putDouble(key: String, value: Double) = put(key, "d", value.toString())
    override fun getDouble(key: String, defaultValue: Double): Double = getDoubleOrNull(key) ?: defaultValue
    override fun getDoubleOrNull(key: String): Double? = raw(key, "d")?.toDoubleOrNull()
    override fun putBoolean(key: String, value: Boolean) = put(key, "b", value.toString())
    override fun getBoolean(key: String, defaultValue: Boolean): Boolean = getBooleanOrNull(key) ?: defaultValue
    override fun getBooleanOrNull(key: String): Boolean? = raw(key, "b")?.toBooleanStrictOrNull()
}
