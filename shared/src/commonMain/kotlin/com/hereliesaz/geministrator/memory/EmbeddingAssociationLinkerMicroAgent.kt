package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.vector.HeldWhileUsed

/**
 * The model that turns a text into its vector (MiniLM), offered by the platform in the [MemoryMicroAgentRole.AssociationLinker] role. It makes the
 * vectors by which memories and tags are embedded, tags are linked, and memories that may be merged are found; it links nothing itself. Vectors are
 * cached by model, artifact and text.
 */
class EmbeddingAssociationLinkerMicroAgent(
    override val model: MemoryMicroAgentModelSpec,
    private val runtime: MemoryEmbeddingInferenceRuntime,
    private val maxCachedEmbeddings: Int = 4_096,
) : MemoryMicroAgent {
    override val role: MemoryMicroAgentRole = MemoryMicroAgentRole.AssociationLinker
    private val embeddingCache = linkedMapOf<EmbeddingCacheKey, List<Float>>()

    /** What is worth keeping is saved in a bank, so the texts embedded are forgotten with the model. */
    private val cached = HeldWhileUsed { embeddingCache.clear() }

    init {
        require(model.requirements.workload == MemoryInferenceWorkload.Embedding)
        require(maxCachedEmbeddings > 0)
        require(model.deployment.artifactsFor(runtime.platform).isNotEmpty()) {
            "Model ${model.modelId} has no ${runtime.platform} deployment artifact"
        }
    }

    /** Memories are not linked to each other, so no stage hands it a packet. */
    override suspend fun process(packet: MemoryWorkPacket): MemoryMutationBatch = error("The embedder has no packets")

    /** Runs [work] with the model kept loaded, and what it embeds remembered, until it is done. */
    suspend fun whileLoaded(work: suspend () -> Unit) = cached.use { runtime.whileLoaded(work) }

    /** Embeddings of [texts] with this model; a text is asked for once while the model is loaded. */
    suspend fun embedTexts(texts: List<String>): List<List<Float>> = if (texts.isEmpty()) emptyList() else cached.use { embedAll(texts) }

    private suspend fun embedAll(texts: List<String>): List<List<Float>> {
        val artifact = selectArtifact()
        val keys = texts.map { EmbeddingCacheKey(model.modelId, artifact.artifactId, it) }
        val missing = keys.indices.filter { keys[it] !in embeddingCache }.distinctBy { texts[it] }
        val fresh = HashMap<String, List<Float>>()
        if (missing.isNotEmpty()) {
            val result = runtime.embed(MemoryEmbeddingInferenceRequest(model = model, artifact = artifact, texts = missing.map { texts[it] }))
            require(result.vectors.size == missing.size) { "${model.modelId} returned ${result.vectors.size} embeddings for ${missing.size} inputs" }
            result.vectors.forEachIndexed { i, vector ->
                require(vector.isNotEmpty()) { "${model.modelId} returned an empty embedding" }
                putCached(keys[missing[i]], vector)
                fresh[texts[missing[i]]] = vector
            }
        }
        return keys.map { key -> fresh[key.text] ?: embeddingCache.getValue(key) }
    }

    private fun putCached(key: EmbeddingCacheKey, vector: List<Float>) {
        embeddingCache.remove(key)
        embeddingCache[key] = vector.toList()
        while (embeddingCache.size > maxCachedEmbeddings) {
            val oldest = embeddingCache.keys.firstOrNull() ?: break
            embeddingCache.remove(oldest)
        }
    }

    private suspend fun selectArtifact(): MemoryMicroAgentArtifact {
        for (candidate in model.deployment.artifactsFor(runtime.platform)) {
            if (runtime.isAvailable(model, candidate)) return candidate
        }
        error("No available ${runtime.platform} embedding artifact for ${model.modelId}")
    }

    private data class EmbeddingCacheKey(
        val modelId: String,
        val artifactId: String,
        val text: String,
    )
}
