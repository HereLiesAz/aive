package com.hereliesaz.geministrator

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** A picture a goal carries, ready for a request body. */
data class PromptImage(val mediaType: String, val base64: String)

/** Where attached pictures are kept; each platform gives [PromptImages] a folder so they outlive the process. */
interface PromptImageStore {
    fun save(id: String, bytes: ByteArray)
    fun load(id: String): ByteArray?

    /** [bytes], a picture in any format this device reads, as a JPEG of at most [maxBytes]; null if it cannot be read. */
    fun convert(bytes: ByteArray, maxBytes: Int): ByteArray? = null
}

/**
 * Pictures travel with a goal as a short marker in its text, so the goal stays text everywhere it is stored and shown; a provider
 * that can send pictures looks the markers up when it builds a request.
 */
object PromptImages {
    /** What a kept picture is brought down to; one already smaller, in a format the models take, is left as it is. */
    const val KEPT_BYTES = 1_000_000
    /** What one request's pictures may weigh together before base64 (Gemini takes 20 MB inline); more pictures, smaller each. */
    const val REQUEST_BYTES = 12_000_000
    /** The long edge a converted picture starts from: more is paid for and thrown away. */
    const val LONG_EDGE = 1568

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

    /** Whether [bytes] are a picture: one of [mediaType]'s, or one that has to be converted first (HEIC, AVIF, BMP, TIFF). */
    fun isPicture(bytes: ByteArray): Boolean {
        if (mediaType(bytes) != null) return true
        if (bytes.size < 12) return false
        val head = CharArray(12) { (bytes[it].toInt() and 0xFF).toChar() }.concatToString()
        return (head.startsWith("BM") && (6..9).all { bytes[it] == 0.toByte() }) ||
            (head.substring(4, 8) == "ftyp" && head.substring(8, 12) in setOf("heic", "heix", "mif1", "msf1", "avif")) ||
            head.startsWith("II*\u0000") || head.startsWith("MM\u0000*")
    }

    /** [bytes] as a picture to keep: converted and shrunk where need be; null when this device cannot make it sendable. */
    fun sendable(bytes: ByteArray): ByteArray? =
        if (mediaType(bytes) != null && bytes.size <= KEPT_BYTES) bytes
        else store.convert(bytes, KEPT_BYTES) ?: bytes.takeIf { mediaType(it) != null }

    /** Keeps [bytes] and returns the marker that stands for them. */
    fun keep(bytes: ByteArray): String {
        var hash = -3750763034362895579L
        bytes.forEach { hash = (hash xor (it.toLong() and 0xFF)) * 1099511628211L }
        val id = "${hash.toULong().toString(16)}-${bytes.size}"
        store.save(id, bytes)
        return "[aive-image:$id]"
    }

    /** The kept bytes of the first picture [text] names, or null. */
    fun bytes(text: String): ByteArray? = marker.find(text)?.let { store.load(it.groupValues[1]) }

    /** Every picture [prompt] names that is still kept, each once, all of them made to fit one request together. */
    @OptIn(ExperimentalEncodingApi::class)
    fun inPrompt(prompt: String): List<PromptImage> {
        val ids = marker.findAll(prompt).map { it.groupValues[1] }.distinct().toList()
        // An id ends in its picture's size, so the budget is known before anything is loaded: one original is held at a time.
        val total = ids.sumOf { it.substringAfter('-').toLong() }
        val share = if (total <= REQUEST_BYTES) null else REQUEST_BYTES / ids.size
        return ids.mapNotNull { id ->
            val full = store.load(id) ?: return@mapNotNull null
            val bytes = if (share != null && full.size > share) store.convert(full, share) ?: full else full
            mediaType(bytes)?.let { PromptImage(it, Base64.encode(bytes)) }
        }
    }
}
