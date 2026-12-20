package com.hereliesaz.geministrator.memory

import com.hereliesaz.otherwise.PairLine
import com.hereliesaz.otherwise.PairRecord
import com.hereliesaz.otherwise.SynthesisMode
import com.hereliesaz.otherwise.synthesisInstruction
import com.hereliesaz.otherwise.synthesisPrompt
import com.russhwolf.settings.Settings

/** How many unlinked pairs a keeper's Bisociate action offers (docs/Bisociation.md). */
enum class BisociationReach(val pairs: Int) { Near(1), Usual(BisociationSource.DEFAULT_PAIRS), Wide(6) }

/** The keeper's choice of [BisociationReach], kept on this device. [settings] is null where none is available (the default is used). */
class BisociationReachStore(private val settings: Settings?) {
    var reach: BisociationReach
        get() = runCatching { settings?.getStringOrNull(KEY) }.getOrNull()
            ?.let { name -> BisociationReach.entries.firstOrNull { it.name == name } } ?: BisociationReach.Usual
        set(value) { runCatching { settings?.putString(KEY, value.name) } }

    companion object {
        const val KEY = "aive.bisociation.reach.v1"
        /** The device's own store; null settings where the platform has none. */
        val device: BisociationReachStore by lazy { BisociationReachStore(runCatching { Settings() }.getOrNull()) }
    }
}

/**
 * The keeper-facing Bisociate action on a note or goal: the unlinked memory pairs for its text ([BisociationSource.candidatesFor], the
 * existing search) and, for each, the engine's own synthesis prompt (`hereliesaz/otherwise`: [PairLine], [synthesisPrompt]). Nothing of the
 * search or the prompt is written here; pair text is memory text.
 */
object BisociateAction {
    fun pairLines(snapshot: MemorySnapshot, text: String, reach: BisociationReach, embed: ((String) -> List<Double>?)? = null): List<String> =
        BisociationSource.candidatesFor(snapshot, text, reach.pairs, embed)

    /**
     * The pairs the planner is given for a goal: from the banks of the runs the plan continues, or, when it continues none, from every bank
     * there is (one collective memory; a fresh goal is not a goal with nothing to associate). As many as the keeper's [reach] allows.
     */
    fun plannerPairs(continued: List<MemorySnapshot>, everyBank: List<MemorySnapshot>, goal: String, reach: BisociationReach): List<String> =
        continued.ifEmpty { everyBank }.flatMap { BisociationSource.candidatesFor(it, goal, reach.pairs) }.distinct().take(reach.pairs)

    /** [plannerPairs] reading one source at a time ([snapshotOf]) so no more than one snapshot is held. Same pairs, same order. */
    suspend fun plannerPairsOf(sources: List<String>, goal: String, reach: BisociationReach, snapshotOf: suspend (String) -> MemorySnapshot): List<String> {
        val found = LinkedHashSet<String>()
        for (source in sources) found += BisociationSource.candidatesFor(snapshotOf(source), goal, reach.pairs)
        return found.toList().take(reach.pairs)
    }

    /** The engine's prompt for one pair line (`anchor × remote via hub`); a line it cannot parse is passed on as it is. */
    fun promptFor(line: String, mode: SynthesisMode = SynthesisMode.CREATIVE_WRITING): String =
        when (val parsed = PairLine.parse(line)) {
            is PairRecord -> synthesisPrompt(parsed, mode)
            else -> synthesisInstruction(mode) + "\nPair: " + line
        }

    fun prompts(
        snapshot: MemorySnapshot,
        text: String,
        reach: BisociationReach,
        mode: SynthesisMode = SynthesisMode.CREATIVE_WRITING,
        embed: ((String) -> List<Double>?)? = null,
    ): List<String> = pairLines(snapshot, text, reach, embed).map { promptFor(it, mode) }
}
