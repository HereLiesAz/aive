package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.providers.ActionGate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * The action-frame fold (docs/architecture/HABITS_AS_MEMORY.md, section 10): repeated actions of one frame whose arguments vary
 * become one memory in which the varying arguments are **slots**, not a contrast. Deterministic code in the consolidation engine, the
 * same for every clerk engine; it judges nothing and removes nothing.
 *
 * - **A step** is an action as a memory states it: the operation, ok or error, the gate and the declared effect, and each argument
 *   either as a value (a constant) or as an open slot (`_`). A banked action ([ActionFrameText], read only from a section whose source
 *   kind is `Action`) is a step with no slots; a folded memory is a step with some.
 * - **The frame** is the operation, the sorted argument names and ok or error. The gate and the declared effect are facts about the
 *   operation and the keeper's consent setting, not about what was done, so they are not in the frame: when they differ between folded
 *   members they become slots too. A frame that differs (another argument name, ok against error) is another frame and never folds
 *   with this one: a failure is not blurred into the successes.
 * - **Folding** members of one frame: an argument is a constant when every member states the same value and a slot otherwise,
 *   whatever its type (a number, free text, a list). Nothing here asks whether a variation matters; the register keeps every value.
 * - **The folded text** is the skeleton: the header, one line per argument with `_` for a slot, no result. The values each slot took
 *   are the variant register's: one `Variant` node per value (`slot = value`), attested by every member that stated it
 *   ([register]), so the memory holds the slot and the register holds the values. Results are evidence and stay in the sources.
 * - **Contrast** between actions is only the same operation with the same values and the same names, ok against error: same question,
 *   different answer ([contrast]). Different values are variation (a slot); different results of one call are not a contrast.
 *
 * It reads a folded memory only when the engine wrote it (the `action-fold` source), never from text alone. Its id is not asked: an import
 * gives every record a new one.
 */
internal object ActionFold {
    const val SOURCE: String = "action-fold"
    const val FRAME: String = "actionFrame"
    const val SLOTS: String = "slots"
    const val ID_PREFIX: String = "action:"

    /** An open slot, as it is written in a folded memory's text. */
    const val SLOT: String = "_"

    /** The register's slot names for the two header facts that can vary. */
    const val GATE: String = "gate"
    const val EFFECT: String = "effect"

    /**
     * An action as a memory states it. [args] holds each argument's value, or null for an open slot; [gate] and [effect] are the
     * header's facts, or [SLOT]. Two steps are equal when they state the same.
     */
    data class Step(
        val operation: String,
        val isError: Boolean,
        val gate: String,
        val effect: String,
        val args: Map<String, JsonElement?>,
    ) {
        /** The frame: operation, sorted argument names, ok or error. Two steps of one frame can fold. */
        val frame: String
            get() = listOf(operation, args.keys.sorted().joinToString("\u001f"), if (isError) "error" else "ok").joinToString("\u001e")

        /** Names of the open slots: an argument's name, or [GATE] and [EFFECT] for the header's. */
        val slots: List<String>
            get() = args.entries.filter { it.value == null }.map { it.key }.sorted() +
                listOfNotNull(GATE.takeIf { gate == SLOT }, EFFECT.takeIf { effect == SLOT })

        /** What this step states for the slot [name], as text, or null when the slot is open in it. */
        fun valueOf(name: String): String? = when (name) {
            GATE -> gate.takeIf { it != SLOT }
            EFFECT -> effect.takeIf { it != SLOT }
            else -> args[name]?.toString()
        }
    }

    /** What a fold of [members] makes: the folded [step], its [text], and each member's step by node id. */
    class Plan(val step: Step, val text: String, val members: List<Pair<MemoryNode, Step>>) {
        val frame: String get() = step.frame
    }

    fun raw(action: ActionFrameText.Parsed): Step = Step(
        operation = action.operation,
        isError = action.isError,
        gate = action.gate.name,
        effect = action.effectHint.toString(),
        args = action.args.entries.sortedBy { it.key }.associate { it.key to it.value },
    )

    /** The folded text of [step]: the header and one line per argument (`_` for a slot), no result. */
    fun render(step: Step): String = buildString {
        append(ActionFrameText.MARKER).append(' ').append(step.operation)
        append(' ').append(if (step.isError) "error" else "ok")
        append(" gate=").append(step.gate)
        append(" effect=").append(step.effect)
        step.args.entries.sortedBy { it.key }.forEach { (name, value) ->
            append("\n ").append(ActionFrameText.nameText(name)).append(" = ").append(value?.toString() ?: SLOT)
        }
    }

    private val HEADER = Regex("""ACTION (\S+) (ok|error) gate=(\w+) effect=(\w+)""")

    /** A folded text read back, or null when [text] is not exactly [render]'s form. A raw action (it has a `RESULT` line) is not one. */
    fun readFolded(text: String): Step? {
        val lines = text.trimEnd().split('\n')
        val header = HEADER.matchEntire(lines.first()) ?: return null
        val gate = header.groupValues[3].takeIf { it == SLOT || ActionGate.entries.any { g -> g.name == it } } ?: return null
        val effect = header.groupValues[4].takeIf { it == SLOT || it == "true" || it == "false" } ?: return null
        val args = LinkedHashMap<String, JsonElement?>()
        for (line in lines.drop(1)) {
            if (!line.startsWith(' ')) return null
            val (name, value) = ActionFrameText.splitArgument(line.substring(1)) ?: return null
            val element = if (value == SLOT) null else try {
                Json.parseToJsonElement(value)
            } catch (_: Exception) {
                return null
            }
            if (args.put(name, element) != null) return null
        }
        return Step(header.groupValues[1], header.groupValues[2] == "error", gate, effect, args.entries.sortedBy { it.key }.associate { it.key to it.value })
    }

    /**
     * Folds [steps] of one frame into one: an argument stays a value when every step states the same value and is a slot otherwise
     * (an open slot stays open); the gate and the effect likewise. Null for no steps or steps of more than one frame.
     */
    fun fold(steps: List<Step>): Step? {
        val first = steps.firstOrNull() ?: return null
        if (steps.any { it.frame != first.frame }) return null
        fun <T> merged(values: List<T?>): T? = values.first().takeIf { head -> head != null && values.all { it == head } }
        return Step(
            operation = first.operation,
            isError = first.isError,
            gate = merged(steps.map { it.gate.takeIf { g -> g != SLOT } }) ?: SLOT,
            effect = merged(steps.map { it.effect.takeIf { e -> e != SLOT } }) ?: SLOT,
            args = first.args.keys.sorted().associateWith { name -> merged(steps.map { it.args[name] }) },
        )
    }

    /** The plan for folding [members] (nodes with their steps), or null when they do not share one frame or are fewer than two. */
    fun plan(members: List<Pair<MemoryNode, Step>>): Plan? {
        if (members.size < 2) return null
        val step = fold(members.map { it.second }) ?: return null
        return Plan(step, render(step), members)
    }

    /** The sections of the snapshot whose source kind is `Action`: only a part banked from an action event has one. */
    fun actionSections(snapshot: MemorySnapshot): Set<MemorySectionId> =
        snapshot.sections.filter { it.metadata["sourceKind"] == MemorySourceKind.Action.name }.mapTo(hashSetOf()) { it.id }

    /** True when every section [node] comes from is an action's: its text is an action's or about one, never a typed message. */
    fun derivedFromAction(node: MemoryNode, sections: Set<MemorySectionId>): Boolean =
        sections.isNotEmpty() && node.sourceSectionIds.isNotEmpty() && node.sourceSectionIds.all { it in sections }

    /**
     * The step of each Context memory that states an action: a memory made from an action's own section whose text is the canonical
     * action, or one this engine folded. A message that types the same words makes neither.
     */
    fun stepsOf(snapshot: MemorySnapshot, sections: Set<MemorySectionId> = actionSections(snapshot)): Map<MemoryNodeId, Step> {
        val steps = LinkedHashMap<MemoryNodeId, Step>()
        for (node in snapshot.nodes) {
            if (node.kind != MemoryNodeKind.Context) continue
            val step = when {
                node.metadata["semanticSource"] == SOURCE -> readFolded(node.text)
                derivedFromAction(node, sections) -> ActionFrameText.parse(node.text)?.let(::raw)
                else -> null
            }
            if (step != null) steps[node.id] = step
        }
        return steps
    }

    /**
     * The contrast between two actions: the same operation, the same argument names and values, ok against error. Null for anything
     * else (different values fold into slots; a different result of one call is evidence, not a contrast; a slot has no value to compare).
     */
    fun contrast(left: Step, right: Step): MemoryContrast.Contrast? {
        if (left.operation != right.operation || left.isError == right.isError || left.args != right.args) return null
        if (left.args.values.any { it == null }) return null
        val skeleton = left.operation + left.args.entries.sortedBy { it.key }.joinToString("") { " ${it.key} ${it.value}" }
        // The frame key is words (the bridge reads it as words); the outcome is its one slot.
        val frameKey = MemoryContrast.tokens(skeleton).joinToString(" ") { it.norm } + " _"
        fun outcome(step: Step) = if (step.isError) "error" else "ok"
        return MemoryContrast.Contrast(
            frameKey = frameKey,
            frameText = "$skeleton _",
            subject = left.operation,
            slots = listOf(MemoryContrast.Slot(listOf(outcome(left)), listOf(outcome(right)))),
            leftFiller = outcome(left),
            rightFiller = outcome(right),
            leftFillerText = outcome(left),
            rightFillerText = outcome(right),
        )
    }

    /**
     * The variant register of a fold ([plan] made [version] from the memories [sourceIds]): a `Frame` for the folded frame and a
     * `Variant` per value each slot took, with an `Attests` edge from every member that stated the value (carrying age and context
     * as the contrast step's do) and from the version where the sources' own attestations will not already be inherited. Add-only
     * and keyed by content, so what the snapshot holds is not written twice.
     */
    fun register(
        snapshot: MemorySnapshot,
        plan: Plan,
        version: MemoryNode,
        sourceIds: Set<MemoryNodeId>,
        nowEpochMillis: Long,
    ): MemoryStoreMutation {
        val slots = plan.step.slots
        if (slots.isEmpty()) return MemoryStoreMutation()
        val existingNodes = snapshot.nodes.mapTo(hashSetOf()) { it.id }
        val existingEdges = snapshot.edges.mapTo(hashSetOf()) { it.id }
        // The generic condensation edges copy the sources' attestations to the version; those variants need no edge of ours.
        val inherited = snapshot.edges.filter { it.relation == MemoryRelationKind.Attests && it.from in sourceIds }.mapTo(hashSetOf()) { it.to }
        val episodesById = snapshot.episodes.associateBy(MemoryEpisode::id)
        val nodes = LinkedHashMap<MemoryNodeId, MemoryNode>()
        val edges = LinkedHashMap<MemoryEdgeId, MemoryEdge>()
        fun addNode(node: MemoryNode) { if (node.id !in existingNodes) nodes.putIfAbsent(node.id, node) }
        fun addEdge(edge: MemoryEdge) { if (edge.id !in existingEdges) edges.putIfAbsent(edge.id, edge) }

        val frameKey = plan.frame
        val frameId = MemoryNodeId("frame:" + MemoryVariantRegister.stableHash(frameKey))
        addNode(
            MemoryNode(
                id = frameId,
                kind = MemoryNodeKind.Frame,
                text = render(plan.step.copy(gate = SLOT, effect = SLOT, args = plan.step.args.mapValues<String, JsonElement?, JsonElement?> { null })),
                createdAtEpochMillis = nowEpochMillis,
                metadata = mapOf(MemoryVariantRegister.FRAME_KEY to frameKey, MemoryVariantRegister.SUBJECT to plan.step.operation),
            ),
        )
        val attestedByVersion = linkedSetOf<MemoryNodeId>()
        plan.members.forEach { (member, step) ->
            slots.forEach { slot ->
                val value = step.valueOf(slot) ?: return@forEach // an open slot in the member is attested already
                val key = "$slot = $value"
                val variantId = MemoryNodeId("variant:" + MemoryVariantRegister.stableHash(frameKey + "\u0000" + key))
                addNode(
                    MemoryNode(
                        id = variantId,
                        kind = MemoryNodeKind.Variant,
                        text = key,
                        createdAtEpochMillis = nowEpochMillis,
                        metadata = mapOf(MemoryVariantRegister.FRAME_KEY to frameKey, MemoryVariantRegister.FILLER_KEY to key),
                    ),
                )
                addEdge(
                    MemoryEdge(
                        id = MemoryEdgeId("variantof:${variantId.value}"),
                        from = variantId, to = frameId, relation = MemoryRelationKind.VariantOf, createdAtEpochMillis = nowEpochMillis,
                    ),
                )
                addEdge(
                    MemoryEdge(
                        id = MemoryEdgeId("attests:${member.id.value}|${variantId.value}"),
                        from = member.id, to = variantId, relation = MemoryRelationKind.Attests, createdAtEpochMillis = nowEpochMillis,
                        metadata = MemoryVariantRegister.attestation(member, plan.step.operation, episodesById),
                    ),
                )
                if (variantId !in inherited) attestedByVersion += variantId
            }
        }
        attestedByVersion.forEach { variantId ->
            addEdge(
                MemoryEdge(
                    id = MemoryEdgeId("attests:${version.id.value}|${variantId.value}"),
                    from = version.id, to = variantId, relation = MemoryRelationKind.Attests, createdAtEpochMillis = nowEpochMillis,
                    metadata = MemoryVariantRegister.attestation(version, plan.step.operation, episodesById),
                ),
            )
        }
        return MemoryStoreMutation(nodesToAdd = nodes.values.toList(), edgesToAdd = edges.values.toList())
    }
}
