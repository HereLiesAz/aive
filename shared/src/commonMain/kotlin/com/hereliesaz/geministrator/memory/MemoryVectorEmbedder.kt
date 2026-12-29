package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.vector.BuiltInTextEmbedder
import com.hereliesaz.geministrator.vector.TextEmbedder
import kotlinx.coroutines.CancellationException

/**
 * The memory layer's built-in embedder: the native core's hashing embedder with the shipped WordNet as its concept source, so a word and
 * its synonyms share features. The WordNet is loaded before the first vector is made and every vector in this space includes concepts; if
 * the resource cannot be read the embedder falls back to the plain space, under its own id so the two never mix.
 */
class MemoryVectorEmbedder(override val dimension: Int = 384) : TextEmbedder {
    /** Null until the first vector is asked for. */
    private var concepts: Boolean? = null

    override val id: String
        get() = if (concepts == false) NativeBackedMemoryTool.HASHING_ID else NativeBackedMemoryTool.HASHING_WORDNET_ID
    override val version: Int get() = BUILT_IN_VERSION

    override suspend fun embed(texts: List<String>): List<FloatArray> {
        val withConcepts = concepts ?: try {
            MemoryLanguage.load()
            true
        } catch (cancelled: CancellationException) {
            // A cancelled caller must not be taken for an unreadable WordNet and pin the plain space.
            throw cancelled
        } catch (_: Exception) {
            false
        }.also { concepts = it }
        return if (texts.isEmpty()) emptyList() else embedBuiltInNatively(texts, dimension, withConcepts)
    }

    private companion object {
        val BUILT_IN_VERSION = BuiltInTextEmbedder().version
    }
}
