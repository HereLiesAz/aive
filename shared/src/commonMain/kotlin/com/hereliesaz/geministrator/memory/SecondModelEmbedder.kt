package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.vector.TextEmbedder
import com.hereliesaz.geministrator.vector.normalized
import kotlinx.coroutines.CancellationException

/**
 * The installed sentence model (MiniLM) as the second embedding stage's embedder: its own space, never a fallback (a fallback would only copy the
 * first stage's vectors under a second name). Its width is learned by [open], which asks the model for one answer and returns null when it cannot
 * (not installed, no runtime), so the stage simply does not run until it can.
 */
internal class SecondModelEmbedder private constructor(
    private val modelId: String,
    private val embedModel: suspend (List<String>) -> List<List<Float>>,
    override val dimension: Int,
    private val hold: suspend (suspend () -> Unit) -> Unit,
) : TextEmbedder {
    override val id: String get() = "model:$modelId"
    override val version: Int get() = 1

    override suspend fun whileLoaded(work: suspend () -> Unit) = hold(work)

    override suspend fun embed(texts: List<String>): List<FloatArray> {
        val answered = embedModel(texts)
        require(answered.size == texts.size) { "$modelId returned ${answered.size} embeddings for ${texts.size} inputs" }
        require(answered.all { it.size == dimension }) { "$modelId changed width from $dimension" }
        return answered.map { normalized(it.toFloatArray()) }
    }

    companion object {
        /** [hold] runs its argument with the model kept loaded ([TextEmbedder.whileLoaded]). */
        suspend fun open(
            modelId: String,
            hold: suspend (suspend () -> Unit) -> Unit = { it() },
            embedModel: suspend (List<String>) -> List<List<Float>>,
        ): SecondModelEmbedder? {
            val width = try {
                embedModel(listOf("probe")).firstOrNull()?.size
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            } ?: return null
            return SecondModelEmbedder(modelId, embedModel, width, hold)
        }
    }
}
