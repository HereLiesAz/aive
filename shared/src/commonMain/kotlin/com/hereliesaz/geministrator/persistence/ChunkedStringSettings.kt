package com.hereliesaz.geministrator.persistence

import com.hereliesaz.geministrator.withPlatformLock
import com.russhwolf.settings.Settings

/**
 * Settings decorator that stores selected String keys as generation-based chunks.
 *
 * JVM's Preferences-backed Settings implementation rejects values above its per-entry limit. The
 * selected durable snapshots and journal payloads can exceed that limit. Chunks are written under
 * a new generation and the short manifest is switched last,
 * which also keeps readers on the previous complete generation if a write is interrupted.
 */
internal class ChunkedStringSettings(
    private val delegate: Settings,
    private val chunkedKeys: Set<String>,
    private val chunkSize: Int = DEFAULT_CHUNK_SIZE,
    /** Treat every key as chunkable (for stores with dynamic keys); see [onlyWhenLarge]. */
    private val allKeys: Boolean = false,
    /** Keep values that fit in one entry as plain values; only a value over [chunkSize] is chunked. */
    private val onlyWhenLarge: Boolean = false,
) : Settings by delegate {
    private fun chunks(key: String): Boolean = allKeys || key in chunkedKeys

    init {
        require(chunkSize > 0) { "chunkSize must be positive" }
    }

    // Writers and readers of one delegate take turns, so two writers cannot pick the same generation or delete
    // each other's chunks, and a reader never sees a manifest whose chunks are being retired.
    override fun putString(key: String, value: String) = withPlatformLock(delegate) { putLocked(key, value) }

    private fun putLocked(key: String, value: String) {
        if (!chunks(key)) {
            delegate.putString(key, value)
            return
        }

        val previous = readManifest(key)
        if (onlyWhenLarge && value.length <= chunkSize) {
            // Write the plain value first, then retire any older chunked generation that would shadow it.
            delegate.putString(key, value)
            if (previous != null) {
                delegate.remove(manifestKey(key))
                repeat(previous.chunkCount) { index -> delegate.remove(chunkKey(key, previous.generation, index)) }
            }
            return
        }
        val generation = (previous?.generation ?: 0L) + 1L
        val chunks = value.chunked(chunkSize).ifEmpty { listOf("") }

        chunks.forEachIndexed { index, chunk ->
            delegate.putString(chunkKey(key, generation, index), chunk)
        }
        delegate.putString(manifestKey(key), "$generation:${chunks.size}")
        delegate.remove(key) // A plain small value is superseded by the chunks.

        previous?.let { old ->
            repeat(old.chunkCount) { index ->
                delegate.remove(chunkKey(key, old.generation, index))
            }
        }
    }

    override fun getString(key: String, defaultValue: String): String =
        getStringOrNull(key) ?: defaultValue

    override fun getStringOrNull(key: String): String? = withPlatformLock(delegate) { readLocked(key) }

    private fun readLocked(key: String): String? {
        if (!chunks(key)) return delegate.getStringOrNull(key)

        // A plain value is the current form only when small values are kept plain ([onlyWhenLarge]); otherwise every write is chunked.
        val manifest = readManifest(key) ?: return if (onlyWhenLarge) delegate.getStringOrNull(key) else null
        return buildString {
            repeat(manifest.chunkCount) { index ->
                val chunk = delegate.getStringOrNull(chunkKey(key, manifest.generation, index))
                    ?: throw PersistenceCorruptionException(
                        "Chunked Settings value '$key' is incomplete at generation ${manifest.generation}, chunk $index.",
                    )
                append(chunk)
            }
        }
    }

    override fun remove(key: String) = withPlatformLock(delegate) { removeLocked(key) }

    private fun removeLocked(key: String) {
        if (!chunks(key)) {
            delegate.remove(key)
            return
        }
        readManifest(key)?.let { manifest ->
            repeat(manifest.chunkCount) { index ->
                delegate.remove(chunkKey(key, manifest.generation, index))
            }
        }
        delegate.remove(manifestKey(key))
        delegate.remove(key)
    }

    override fun hasKey(key: String): Boolean =
        if (chunks(key)) {
            delegate.hasKey(manifestKey(key)) || (onlyWhenLarge && delegate.hasKey(key))
        } else {
            delegate.hasKey(key)
        }

    private fun readManifest(key: String): Manifest? {
        val encoded = delegate.getStringOrNull(manifestKey(key)) ?: return null
        val parts = encoded.split(':', limit = 2)
        val generation = parts.getOrNull(0)?.toLongOrNull()
        val chunkCount = parts.getOrNull(1)?.toIntOrNull()
        if (generation == null || generation < 1L || chunkCount == null || chunkCount < 1) {
            throw PersistenceCorruptionException("Chunked Settings manifest for '$key' is invalid.")
        }
        return Manifest(generation, chunkCount)
    }

    private fun manifestKey(key: String) = "$key.__chunks"

    private fun chunkKey(key: String, generation: Long, index: Int) =
        "$key.__chunk.$generation.$index"

    private data class Manifest(
        val generation: Long,
        val chunkCount: Int,
    )

    companion object {
        /** Wraps [settings] so any string value, under any key, may exceed the platform's per-entry limit. */
        fun unbounded(settings: Settings): Settings =
            if (settings is ChunkedStringSettings && settings.allKeys) {
                settings
            } else {
                ChunkedStringSettings(settings, emptySet(), allKeys = true, onlyWhenLarge = true)
            }

        // Safely below java.util.prefs.Preferences.MAX_VALUE_LENGTH (8192 chars) with room for
        // platform encoding/implementation differences.
        const val DEFAULT_CHUNK_SIZE: Int = 3_500
    }
}
