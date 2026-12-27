package com.hereliesaz.geministrator

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** A picture a goal carries, ready for a request body. */
data class PromptImage(val mediaType: String, val base64: String)

/** Where attached pictures are kept; each platform gives [PromptImages] a folder so they outlive the process. */
interface PromptImageStore {
    fun save(id: String, bytes: ByteArray)
    fun load(id: String): ByteArray?
}

/**
 * Pictures travel with a goal as a short marker in its text, so the goal stays text everywhere it is stored and shown; a provider
 * that can send pictures looks the markers up when it builds a request.
 */
object PromptImages {
    /** The largest picture every vision API takes once encoded; a picker shrinks a bigger one before keeping it. */
    const val MAX_IMAGE_BYTES = 3_700_000
    const val MAX_PER_REQUEST = 8

    var store: PromptImageStore = object : PromptImageStore {
        private val kept = mutableMapOf<String, ByteArray>()
        override fun save(id: String, bytes: ByteArray) { kept[id] = bytes }
        override fun load(id: String): ByteArray? = kept[id]
    }

    private val marker = Regex("\\[aive-image:([0-9a-f]{1,16}-[0-9]{1,8})]")

    /** The picture types the vision APIs share, told from the bytes themselves; null for anything else. */
    fun mediaType(bytes: ByteArray): String? {
        fun starts(vararg magic: Int, at: Int = 0) =
            bytes.size >= at + magic.size && magic.indices.all { bytes[at + it] == magic[it].toByte() }
        return when {
            starts(0xFF, 0xD8, 0xFF) -> "image/jpeg"
            starts(0x89, 0x50, 0x4E, 0x47) -> "image/png"
            starts(0x47, 0x49, 0x46, 0x38) -> "image/gif"
            starts(0x52, 0x49, 0x46, 0x46) && starts(0x57, 0x45, 0x42, 0x50, at = 8) -> "image/webp"
            else -> null
        }
    }

    /** Keeps [bytes] and returns the marker that stands for them. */
    fun keep(bytes: ByteArray): String {
        var hash = -3750763034362895579L
        bytes.forEach { hash = (hash xor (it.toLong() and 0xFF)) * 1099511628211L }
        val id = "${hash.toULong().toString(16)}-${bytes.size}"
        store.save(id, bytes)
        return "[aive-image:$id]"
    }

    /** The pictures [prompt] names that are still kept, each once. */
    @OptIn(ExperimentalEncodingApi::class)
    fun inPrompt(prompt: String): List<PromptImage> =
        marker.findAll(prompt).map { it.groupValues[1] }.distinct()
            .mapNotNull { id -> store.load(id) }
            .mapNotNull { bytes -> mediaType(bytes)?.let { PromptImage(it, Base64.encode(bytes)) } }
            .take(MAX_PER_REQUEST)
            .toList()
}
