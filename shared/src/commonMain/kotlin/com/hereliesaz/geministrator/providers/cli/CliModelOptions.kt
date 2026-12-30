package com.hereliesaz.geministrator.providers.cli

import com.hereliesaz.geministrator.ListedModel
import com.hereliesaz.geministrator.ModelChoice
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** How a CLI prints its models. */
enum class CliModelListFormat {
    /** One model id at the start of each line; bullets, names in brackets and "(default)" beside it are left out. */
    Lines,

    /** `codex debug models`: a JSON object whose `models` carry `slug`, `display_name` and `supported_reasoning_levels`. */
    CodexJson,
}

/** The command that lists a CLI's models, after the program's name. It runs no model. */
data class CliModelList(val arguments: List<String>, val format: CliModelListFormat = CliModelListFormat.Lines)

/**
 * How one CLI is told which model to use and how much to think. The flags were read from each program's own `--help` (December 2026;
 * Antigravity's from its documentation), and no run was made with a signed-in account: the Test button shows a flag a version does not take.
 */
class CliModelOptions(
    val modelFlag: String = "--model",
    /** The option that takes the amount of thinking, or null where the program has none. */
    val thinkingFlag: String? = null,
    val thinkingWords: List<String> = emptyList(),
    /** The program takes an amount only beside a model it was given. */
    val thinkingNeedsModel: Boolean = false,
    /** The amount is written into the model's name (`model[effort=high]`) and not in an option of its own. */
    val thinkingInModel: Boolean = false,
    val list: CliModelList? = null,
) {
    /** The arguments that carry [choice]; none when nothing was chosen. */
    fun arguments(choice: ModelChoice): List<String> {
        val model = choice.model
        val thinking = choice.thinking?.takeIf { it in thinkingWords && (model != null || !thinkingNeedsModel) }
        return buildList {
            if (model != null) {
                add(modelFlag)
                add(if (thinkingInModel && thinking != null) "$model[effort=$thinking]" else model)
            }
            if (thinking != null && thinkingFlag != null) {
                add(thinkingFlag)
                add(thinking)
            }
        }
    }

    companion object {
        val LOW_TO_MAX: List<String> = listOf("low", "medium", "high", "xhigh", "max")
        val NONE_TO_MAX: List<String> = listOf("none", "minimal") + LOW_TO_MAX
    }
}

/** Reads what a CLI's list command printed. A line that is not a model (a heading, a warning) is left out. */
object CliModelLists {
    private const val MAX_MODELS = 5_000
    private val BULLET = Regex("^[*\\-•>✓]\\s+")
    private val COLOR = Regex("\u001B\\[[0-9;]*[A-Za-z]")
    private val ID = Regex("[A-Za-z0-9@~][A-Za-z0-9@~._:/+-]*")

    fun parse(format: CliModelListFormat, text: String): List<ListedModel> = when (format) {
        CliModelListFormat.Lines -> text.lineSequence().mapNotNull(::line).distinctBy(ListedModel::id).take(MAX_MODELS).toList()
        CliModelListFormat.CodexJson -> codex(text)
    }

    /** An id has a digit, a dash or a slash in it; a word that has none ("Available", "Models") is a heading. */
    private fun line(raw: String): ListedModel? {
        val text = raw.replace(COLOR, "").trim().replace(BULLET, "")
        val id = text.takeWhile { !it.isWhitespace() }
        if (!ID.matches(id) || id.endsWith(":") || id.none { it.isDigit() || it == '-' || it == '/' }) return null
        val rest = text.removePrefix(id).trim()
        // Only a name in brackets, or a note after a dash, may follow: anything else is a sentence.
        if (rest.isNotEmpty() && !rest.startsWith("(") && !rest.startsWith("-") && !rest.startsWith("–")) return null
        val name = rest.takeIf { it.startsWith("(") && it.endsWith(")") }?.substring(1, rest.length - 1)?.takeUnless { it.equals("default", true) || it.equals("current", true) }
        return ListedModel(id, name ?: id)
    }

    private fun codex(text: String): List<ListedModel> {
        val start = text.indexOf('{')
        val root = if (start < 0) null else runCatching { Json.parseToJsonElement(text.substring(start)) as? JsonObject }.getOrNull()
        return (root?.get("models") as? JsonArray).orEmpty().mapNotNull { entry ->
            val model = entry as? JsonObject ?: return@mapNotNull null
            fun text(name: String) = (model[name] as? JsonPrimitive)?.contentOrNull
            val id = text("slug")?.takeIf(ID::matches) ?: return@mapNotNull null
            if (text("visibility") == "hide") return@mapNotNull null
            val levels = (model["supported_reasoning_levels"] as? JsonArray)?.mapNotNull { level ->
                ((level as? JsonObject)?.get("effort") as? JsonPrimitive)?.contentOrNull
            }
            ListedModel(id, text("display_name") ?: id, levels)
        }
    }
}
