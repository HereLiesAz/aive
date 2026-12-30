package com.hereliesaz.geministrator.memory

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/** Runtime-agnostic structured worker for the autoregressive memory clerks. */
class StructuredMemoryMicroAgent(
    override val role: MemoryMicroAgentRole,
    override val model: MemoryMicroAgentModelSpec,
    private val runtime: MemoryGenerativeInferenceRuntime,
    private val json: Json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    },
    private val nowEpochMillis: () -> Long = ::microAgentNowEpochMillis,
) : MemoryMicroAgent {
    init {
        require(role != MemoryMicroAgentRole.AssociationLinker) {
            "AssociationLinker is embedding inference; use EmbeddingAssociationLinkerMicroAgent"
        }
        require(model.requirements.workload == MemoryInferenceWorkload.AutoregressiveGeneration)
        require(model.deployment.artifactsFor(runtime.platform).isNotEmpty()) {
            "Model ${model.modelId} has no ${runtime.platform} deployment artifact"
        }
    }

    override suspend fun process(packet: MemoryWorkPacket): MemoryMutationBatch {
        val artifact = selectArtifact()
        val prompt = packet.renderMicroAgentPrompt(role)
        require(prompt.length <= model.maxInputChars) {
            "Rendered ${role.name} prompt has ${prompt.length} chars; limit is ${model.maxInputChars}"
        }
        val result = runtime.generate(
            MemoryGenerativeInferenceRequest(
                role = role,
                model = model,
                artifact = artifact,
                prompt = prompt,
            ),
        )
        require(result.text.length <= model.maxOutputChars) {
            "${role.name} output has ${result.text.length} chars; limit is ${model.maxOutputChars}"
        }
        val element = json.parseToJsonElement(result.text.extractMicroAgentJson())
        // Unknown keys are ignored, so an answer in another schema (e.g. a mutation list
        // `{"mutations":[...]}`) would otherwise decode to an empty proposal and silently drop the packet.
        require(element is JsonObject && PROPOSAL_KEYS.any(element::containsKey)) {
            "${role.name} output does not follow the sections/nodes/links contract" +
                ((element as? JsonObject)?.keys?.let { " (keys: ${it.joinToString()})" } ?: "")
        }
        val proposal = json.decodeFromJsonElement(MicroAgentProposal.serializer(), element)
        return when (role) {
            MemoryMicroAgentRole.Sectioner -> {
                val batch = proposal.toMutationBatch(packet, role, nowEpochMillis())
                // Sections are the chat, cut: a model that left out or changed any of it is not followed.
                if (batch.holds(packet)) batch else builtIn(packet)
            }
            MemoryMicroAgentRole.SalienceFilter -> {
                // Every section is kept as it is; the model only says how much each stands out.
                val scores = proposal.nodes.flatMap { node -> node.sourceIds.map { it to node.salience.coerceIn(0f, 1f) } }.toMap()
                val batch = builtIn(packet)
                batch.copy(nodesToAdd = batch.nodesToAdd.map { node ->
                    node.sourceSectionIds.firstNotNullOfOrNull { scores[it.value] }?.let { node.copy(salience = it) } ?: node
                })
            }
            MemoryMicroAgentRole.PhraseSynthesizer, MemoryMicroAgentRole.SummarySynthesizer -> {
                val batch = proposal.toMutationBatch(packet, role, nowEpochMillis())
                // A phrase is what the chat says, and a summary is made of the text of every memory it is asked to summarize: a model that
                // wrote words of its own, or left a memory out, is not followed.
                if (proposal.keepsToItsSources(packet, role)) batch else builtIn(packet)
            }
            else -> proposal.toMutationBatch(packet, role, nowEpochMillis())
        }
    }

    private suspend fun builtIn(packet: MemoryWorkPacket): MemoryMutationBatch =
        ProgrammaticMemoryClerks.forRole(role, nowEpochMillis).process(packet)

    private suspend fun selectArtifact(): MemoryMicroAgentArtifact {
        for (candidate in model.deployment.artifactsFor(runtime.platform)) {
            if (runtime.isAvailable(model, candidate)) return candidate
        }
        error("No available ${runtime.platform} artifact for ${model.modelId}/${role.name}")
    }
}

/** Whether these sections, in order, are the text of every chunk in [packet], white space aside. */
private fun MemoryMutationBatch.holds(packet: MemoryWorkPacket): Boolean {
    fun bare(text: String) = text.filterNot(Char::isWhitespace)
    return packet.items.all { item ->
        bare(item.text) == bare(sectionsToAdd.filter { MemoryChunkId(item.id) in it.sourceChunkIds }.joinToString("") { it.text })
    } && sectionsToAdd.all { it.sourceChunkIds.size == 1 }
}

/** Whether every phrase and summary is in the words of its sources and, when the memories of [packet] are being summarized, each is a source. */
private fun MicroAgentProposal.keepsToItsSources(packet: MemoryWorkPacket, role: MemoryMicroAgentRole): Boolean {
    val items = (packet.items + packet.neighborhood).associateBy(MemoryWorkItem::id)
    val written = nodes.filter { it.kind == MemoryNodeKind.Phrase.name || it.kind == MemoryNodeKind.Summary.name }
    val summarized = written.filter { it.kind == MemoryNodeKind.Summary.name }.flatMapTo(hashSetOf()) { it.sourceIds }
    return written.all { it.isLiteral(items) } &&
        (role != MemoryMicroAgentRole.SummarySynthesizer || packet.items.all { it.id in summarized || it.text.isBlank() })
}

@Serializable
private data class MicroAgentProposal(
    val sections: List<MicroSectionDraft> = emptyList(),
    val nodes: List<MicroNodeDraft> = emptyList(),
    val links: List<MicroLinkDraft> = emptyList(),
)

@Serializable
private data class MicroSectionDraft(
    val text: String,
    val sourceIds: List<String>,
)

@Serializable
private data class MicroNodeDraft(
    val key: String,
    val kind: String,
    val text: String,
    val sourceIds: List<String>,
    val salience: Float = 0.5f,
    val confidence: Float = 1f,
)

@Serializable
private data class MicroLinkDraft(
    val from: String,
    val to: String,
    val relation: String,
    val weight: Float = 1f,
)

private fun MicroAgentProposal.toMutationBatch(
    packet: MemoryWorkPacket,
    role: MemoryMicroAgentRole,
    nowEpochMillis: Long,
): MemoryMutationBatch {
    require(sections.all { it.text.isNotBlank() && it.sourceIds.isNotEmpty() })
    require(nodes.all { it.key.isNotBlank() && it.text.isNotBlank() && it.sourceIds.isNotEmpty() })
    require(nodes.map(MicroNodeDraft::key).distinct().size == nodes.size)

    val workItems = (packet.items + packet.neighborhood).associateBy(MemoryWorkItem::id)
    // Before any node is left out: an answer that names a source it was not given is refused whole.
    require(nodes.all { node -> node.sourceIds.all { it in workItems } })
    // A tag or a category is words of the chat: one that is not in its sources is not a tag of them.
    val foreign = nodes.filter { it.kind in LITERAL_KINDS && !it.isLiteral(workItems) }.mapTo(hashSetOf()) { it.key }
    val nodes = nodes.filter { it.key !in foreign }
    val links = links.filter { it.from !in foreign && it.to !in foreign }
    val packetIds = workItems.keys
    val namespace = "${packet.queueId.value}:${packet.stage.name}:${packet.packetKey}:${role.name}"

    val builtSections = sections.mapIndexed { index, draft ->
        require(draft.sourceIds.all { it in packetIds })
        MemorySection(
            id = MemorySectionId("$namespace:section:$index"),
            episodeId = packet.episodeId,
            sourceChunkIds = draft.sourceIds.mapTo(linkedSetOf(), ::MemoryChunkId),
            ordinal = draft.sourceIds
                .mapNotNull { workItems[it]?.metadata?.get("ordinal")?.toIntOrNull() }
                .minOrNull()
                ?: index,
            text = draft.text.trim(),
        )
    }

    val nodeIdsByKey = nodes.mapIndexed { index, draft ->
        val tag = draft.kind == MemoryNodeKind.NounTag.name || draft.kind == MemoryNodeKind.VerbTag.name
        draft.key to if (tag) memoryTagId(draft.text) else MemoryNodeId("$namespace:node:$index:${draft.key.microSafeIdPart()}")
    }.toMap()

    val builtNodes = nodes.map { draft ->
        val kind = runCatching { MemoryNodeKind.valueOf(draft.kind) }
            .getOrElse { error("Unknown memory node kind ${draft.kind}") }
        require(kind.isClerkMemory) { "A memory clerk may not write ${kind.name} nodes" }
        val inheritedEpisodes = draft.sourceIds
            .flatMap { workItems[it]?.microSourceEpisodeIds().orEmpty() }
            .toMutableSet()
            .apply { add(packet.episodeId) }
        val inheritedSections = draft.sourceIds
            .flatMap { workItems[it]?.microSourceSectionIds().orEmpty() }
            .toMutableSet()
        if (packet.stage == MemoryConsolidationStage.Salience) {
            draft.sourceIds.mapTo(inheritedSections, ::MemorySectionId)
        }
        MemoryNode(
            id = requireNotNull(nodeIdsByKey[draft.key]),
            kind = kind,
            text = draft.text.trim(),
            sourceEpisodeIds = inheritedEpisodes,
            sourceSectionIds = inheritedSections,
            salience = draft.salience.coerceIn(0f, 1f),
            confidence = draft.confidence.coerceIn(0f, 1f),
            createdAtEpochMillis = nowEpochMillis,
        )
    }.distinctBy { it.id }

    val knownNodeIds = workItems.values
        .filter { it.kind.startsWith("node:") }
        .mapTo(hashSetOf()) { it.id }
    val builtEdges = links.mapIndexed { index, link ->
        val from = nodeIdsByKey[link.from] ?: MemoryNodeId(link.from)
        val to = nodeIdsByKey[link.to] ?: MemoryNodeId(link.to)
        require(from.value in knownNodeIds || from in nodeIdsByKey.values)
        require(to.value in knownNodeIds || to in nodeIdsByKey.values)
        val relation = runCatching { MemoryRelationKind.valueOf(link.relation) }
            .getOrElse { error("Unknown memory relation ${link.relation}") }
        require(relation in MODEL_WRITABLE_RELATIONS) { "A memory clerk may not write ${relation.name}" }
        MemoryEdge(
            id = MemoryEdgeId("$namespace:edge:$index"),
            from = from,
            to = to,
            relation = relation,
            weight = link.weight.coerceIn(0f, 1f),
            createdAtEpochMillis = nowEpochMillis,
        )
    }

    return MemoryMutationBatch(
        sectionsToAdd = builtSections,
        nodesToAdd = builtNodes,
        edgesToAdd = builtEdges,
    )
}

private fun MemoryWorkPacket.renderMicroAgentPrompt(role: MemoryMicroAgentRole): String = buildString {
    appendLine("You are a local Aive memory micro-agent.")
    appendLine("ROLE: ${role.name}")
    appendLine("STAGE: ${stage.name}")
    appendLine("PACKET: $packetKey")
    appendLine(instruction)
    appendLine()
    appendLine("INPUT ITEMS")
    items.forEach(::appendMicroWorkItem)
    if (neighborhood.isNotEmpty()) {
        appendLine()
        appendLine("BOUNDED MEMORY NEIGHBORHOOD")
        neighborhood.forEach(::appendMicroWorkItem)
    }
    appendLine()
    appendLine("Return exactly one JSON object and nothing else.")
    appendLine("{\"sections\":[{\"text\":\"...\",\"sourceIds\":[\"id\"]}],")
    appendLine(" \"nodes\":[{\"key\":\"local-key\",\"kind\":\"Context|NounTag|VerbTag|Phrase|Summary|Category\",\"text\":\"...\",\"sourceIds\":[\"id\"],\"salience\":0.5,\"confidence\":1.0}],")
    appendLine(" \"links\":[{\"from\":\"local-key-or-visible-node-id\",\"to\":\"local-key-or-visible-node-id\",\"relation\":\"${MODEL_WRITABLE_RELATIONS.joinToString("|") { it.name }}\",\"weight\":1.0}]}")
    appendLine("Use only IDs visible in this packet as sourceIds or link endpoints, except local keys created in this same response.")
    appendLine("Write only in the words of the supplied text. Add no labels, comments or facts of your own, leave nothing out as unimportant, and never infer contradiction, truth, falsity or preference.")
}

private fun StringBuilder.appendMicroWorkItem(item: MemoryWorkItem) {
    append("- ID=").append(item.id).append(" KIND=").append(item.kind).appendLine()
    if (item.metadata.isNotEmpty()) {
        append("  META=")
        append(item.metadata.entries.joinToString(" | ") { (key, value) -> "$key=$value" })
        appendLine()
    }
    appendLine(item.text)
}

private fun MemoryWorkItem.microSourceEpisodeIds(): List<MemoryEpisodeId> = metadata["sourceEpisodeIds"]
    .orEmpty().split(',').map(String::trim).filter(String::isNotEmpty).map(::MemoryEpisodeId)

private fun MemoryWorkItem.microSourceSectionIds(): List<MemorySectionId> = metadata["sourceSectionIds"]
    .orEmpty().split(',').map(String::trim).filter(String::isNotEmpty).map(::MemorySectionId)

private val PROPOSAL_KEYS = setOf("sections", "nodes", "links")

private val LITERAL_KINDS = setOf(MemoryNodeKind.NounTag.name, MemoryNodeKind.VerbTag.name, MemoryNodeKind.Category.name)

private fun MicroNodeDraft.isLiteral(items: Map<String, MemoryWorkItem>): Boolean =
    isInTheWordsOf(text, sourceIds.map { items[it]?.text.orEmpty() })

private val WORD = Regex("[\\p{L}\\p{N}]+")

/** Whether every word of [text] is a word of one of [sources]: what a model writes for the chat is the chat's own words, or it is not kept. */
private fun isInTheWordsOf(text: String, sources: Collection<String>): Boolean {
    fun words(of: String) = MemoryWords.of(of.lowercase(), WORD).map { it.text }
    val said = sources.flatMapTo(hashSetOf(), ::words)
    // A run too short to be cut into pieces, in a script without spaces, is a word of a longer run that holds it.
    return words(text).all { word -> word in said || (MemoryWords.hasUnspaced(word) && sources.any { word in it.lowercase() }) }
}

private fun String.extractMicroAgentJson(): String {
    val cleaned = trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
    val start = cleaned.indexOf('{')
    val end = cleaned.lastIndexOf('}')
    require(start >= 0 && end > start) { "Memory micro-agent did not return JSON" }
    return cleaned.substring(start, end + 1)
}

private fun String.microSafeIdPart(): String = buildString {
    this@microSafeIdPart.forEach { char ->
        when {
            char.isLetterOrDigit() -> append(char.lowercaseChar())
            char == '-' || char == '_' -> append(char)
            else -> append('-')
        }
    }
}.trim('-').take(48).ifBlank { "node" }

@OptIn(ExperimentalTime::class)
private fun microAgentNowEpochMillis(): Long = Clock.System.now().toEpochMilliseconds()
