package com.hereliesaz.geministrator.memory

import com.hereliesaz.otherwise.ConceptRows
import com.hereliesaz.otherwise.MechanismSuggester
import com.hereliesaz.otherwise.PromptContext

/*
 * The seed pack (docs/Bisociation.md): the engine's `azp/seed` files (system archetypes as mechanism rows with definitions, rhetorical
 * devices), read from the text of an installed package, and the extraction of mechanisms from a new note. Parsing is the engine's
 * (`ConceptRows`), the prompt meaning is the engine's (`PromptContext`), the suggestion is the engine's (`MechanismSuggester`); nothing of
 * them is rewritten here. No file of the pack is bundled in the app: the text comes from a package the person installed.
 */

/** One rhetorical device of the pack: an id valid for the engine's `rhetoricalDevice`, its name and its definition. */
data class RhetoricalDevice(val id: String, val name: String, val definition: String)

/** The pack as read from an installed package's three files; [archetypes] are mechanism ids (hubs), [definitions] feed a prompt. */
class BisociationSeedPack private constructor(
    val archetypes: List<String>,
    val definitionsTsv: String,
    val devices: List<RhetoricalDevice>,
) {
    /** The engine's prompt context carrying the archetype meanings, for `synthesisPrompt(..., context = ...)`. */
    fun promptContext(): PromptContext = PromptContext(definitions = definitionsTsv)

    companion object {
        /** Reads the seed pack from an installed text package's files (by file name, wherever the package put them); null if any is missing or malformed. */
        fun fromInstalled(files: Map<String, String>): BisociationSeedPack? {
            fun find(name: String) = files.entries.firstOrNull { it.key.substringAfterLast('/') == name }?.value
            return parse(find("system-archetypes.rows.tsv") ?: return null, find("system-archetypes.definitions.tsv") ?: return null, find("rhetorical-devices.tsv") ?: return null)
        }

        /** Null when any file is malformed: a half-read pack is never used. */
        fun parse(rowsTsv: String, definitionsTsv: String, devicesTsv: String): BisociationSeedPack? = runCatching {
            val archetypes = ConceptRows.parse(rowsTsv).map { it.split('\t')[0] }
            val devices = devicesTsv.lines().filter { it.isNotBlank() && !it.startsWith("#") }.map { line ->
                val f = line.split('\t')
                require(f.size == 3 && f.all { it.isNotBlank() }) { "device row: $line" }
                RhetoricalDevice(f[0], f[1], f[2])
            }
            require(devices.map { it.id }.toSet().size == devices.size) { "duplicate device id" }
            val defined = definitionsTsv.lines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split('\t')[0] }.toSet()
            require(archetypes.all { it in defined }) { "an archetype has no definition" }
            BisociationSeedPack(archetypes, definitionsTsv, devices)
        }.getOrNull()
    }
}

/** Mechanism extraction for a new note: the engine's lexical suggester, bounded and limited to hubs the memory or the pack already has. */
object BisociationMechanisms {
    /** The engine's suggester from an installed package's `lexicon.tsv` (wherever the package put it); null when none is installed or it is malformed. */
    fun suggesterFromInstalled(files: Map<String, String>): MechanismSuggester? {
        val text = files.entries.firstOrNull { it.key.substringAfterLast('/') == "lexicon.tsv" }?.value ?: return null
        return runCatching { MechanismSuggester.fromLexicon(text) }.getOrNull()
    }

    /** As [suggest], with a suggester already built (the lexicon is large: build it once). */
    fun suggestWith(suggester: MechanismSuggester, text: String, only: Set<String>? = null): List<com.hereliesaz.otherwise.MechanismSuggestion> =
        suggester.suggest(text.take(MAX_NOTE_CHARS), topK = MAX_SUGGESTIONS, only = only)

    const val MAX_NOTE_CHARS = 4_000
    const val MAX_SUGGESTIONS = 3

    /**
     * Up to [MAX_SUGGESTIONS] mechanism ids [text] may express (each with at least two matched words from [vocabulary], the caller's word
     * list per mechanism), limited to [only]. A suggestion is never a link: the caller shows or confirms it. Pure, no model, no network.
     */
    fun suggest(text: String, vocabulary: Map<String, List<String>>, only: Set<String>? = null): List<String> =
        if (vocabulary.isEmpty()) emptyList()
        else MechanismSuggester(vocabulary).suggest(text.take(MAX_NOTE_CHARS), topK = MAX_SUGGESTIONS, only = only).map { it.mechanism }
}
