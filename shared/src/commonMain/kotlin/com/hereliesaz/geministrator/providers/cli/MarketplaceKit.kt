package com.hereliesaz.geministrator.providers.cli

import com.hereliesaz.geministrator.control.ControlRedaction
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * One plugin a marketplace lists. [url], [commit] and [folder] are what looking inside it takes; [commit] is blank when the entry pins none, and
 * the person then gives one. [why] is plain words when it cannot be fetched from a git repository at all.
 */
data class MarketplaceEntry(val name: String, val description: String, val url: String, val commit: String, val folder: String, val why: String?)

/** What a marketplace holds; [problem] is plain words when nothing could be read. */
data class Marketplace(val name: String, val entries: List<MarketplaceEntry>, val problem: String? = null)

/**
 * Reads a vendor's `marketplace.json` (Claude Code, GitHub Copilot CLI and Codex document one, with the same `plugins[]` of `name`, `source` and
 * `description`). Pure: it says where each plugin is and fetches nothing. A plugin in the same repository is taken at the marketplace's own commit.
 */
object MarketplaceKit {
    /** Where the vendors keep it, in the order it is looked for. */
    val PATHS: List<String> = listOf(
        ".claude-plugin/marketplace.json", ".agents/plugins/marketplace.json", ".github/plugin/marketplace.json", ".plugin/marketplace.json", "marketplace.json",
    )
    private const val MAX_ENTRIES = 500
    private val fullCommit = Regex("[0-9a-f]{40}")
    private val shorthand = Regex("[A-Za-z0-9-]+/[A-Za-z0-9._-]+")

    /** [files] (path -> text) fetched from [url] at [commit]. */
    fun read(files: Map<String, String>, url: String, commit: String): Marketplace {
        val path = PATHS.firstOrNull { it in files } ?: return Marketplace("", emptyList(), "There is no marketplace.json in it.")
        val root = runCatching { Json.parseToJsonElement(files.getValue(path)).jsonObject }.getOrNull()
            ?: return Marketplace("", emptyList(), "Its $path could not be read.")
        val plugins = root["plugins"] as? JsonArray ?: return Marketplace("", emptyList(), "Its $path lists no plugins.")
        val pluginRoot = ((root["metadata"] as? JsonObject)?.get("pluginRoot") as? JsonPrimitive)?.contentOrNull.orEmpty()
        return Marketplace(
            name = text(root["name"], 80).ifBlank { path },
            entries = plugins.filterIsInstance<JsonObject>().take(MAX_ENTRIES).map { entry(it, pluginRoot, url.trim(), commit.trim()) },
        )
    }

    private fun entry(plugin: JsonObject, pluginRoot: String, url: String, commit: String): MarketplaceEntry {
        val name = text(plugin["name"], 80).ifBlank { "plugin" }
        val description = text(plugin["description"], 300)
        fun cannot(why: String) = MarketplaceEntry(name, description, "", "", "", why)
        fun at(address: String, pin: String, folder: String): MarketplaceEntry {
            val plain = folderOf(folder) ?: return cannot("its folder is not a plain path")
            return if (!address.startsWith("https://", ignoreCase = true)) cannot("its address is not https") else MarketplaceEntry(name, description, address, pin, plain, null)
        }
        return when (val source = plugin["source"]) {
            is JsonPrimitive -> {
                val given = source.contentOrNull.orEmpty()
                val folder = if (given == "." || given.startsWith("./") || pluginRoot.isBlank()) given else pluginRoot.trimEnd('/') + "/" + given
                if (given.isBlank()) cannot("it names no source") else at(url, commit, folder)
            }
            is JsonObject -> {
                fun field(key: String) = (source[key] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
                val pin = field("sha").takeIf(fullCommit::matches).orEmpty()
                when (val kind = field("source")) {
                    "local" -> at(url, commit, field("path"))
                    "github" -> if (shorthand.matches(field("repo"))) at("https://github.com/${field("repo")}.git", pin, field("path")) else cannot("its repository is not owner/name")
                    "url" -> at(field("url"), pin, field("path"))
                    "git-subdir" -> at(field("url").let { if (shorthand.matches(it)) "https://github.com/$it.git" else it }, pin, field("path"))
                    else -> cannot("it is not in a git repository (${ControlRedaction.scrub(kind).take(40).ifBlank { "no source" }})")
                }
            }
            else -> cannot("it names no source")
        }
    }

    /** [path] as a folder inside a repository, blank for the top, or null when it is not a plain one. */
    private fun folderOf(path: String): String? {
        val parts = path.split('/').filter { it.isNotEmpty() && it != "." }
        return parts.joinToString("/").takeIf { path.none { c -> c == '\\' } && !path.startsWith("/") && ".." !in parts }
    }

    private fun text(element: JsonElement?, max: Int): String =
        ControlRedaction.scrub((element as? JsonPrimitive)?.contentOrNull.orEmpty()).replace(Regex("\\s+"), " ").trim().take(max)
}
