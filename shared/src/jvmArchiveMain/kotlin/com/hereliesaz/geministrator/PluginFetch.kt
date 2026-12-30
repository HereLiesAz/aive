package com.hereliesaz.geministrator

import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The text files of one plugin folder at one commit, and the names of everything else in it. */
class PluginFetched(val files: Map<String, String>, val otherPaths: List<String>)

/**
 * A throwaway git repository to look at one commit in. Nothing is checked out: the objects are fetched with hooks, filters, symbolic links and
 * submodules out of reach and every protocol but the one asked for refused, and are read by `git cat-file blob` (no filter is applied).
 */
interface PluginRepository {
    /** Fetches [commit] of [url] and returns `git ls-tree -r -z --long` of it. The text of what went wrong is thrown. */
    suspend fun listing(url: String, commit: String): String

    /** The text of each blob in [ids] that could be read, by its id. */
    suspend fun texts(ids: List<String>): Map<String, String>

    /** Deletes it. */
    fun close()

    companion object {
        /** What git is told on every call, after `git`; [noHooks] is an empty folder. */
        fun options(noHooks: String, schemes: Set<String>): List<String> =
            listOf("-c", "core.hooksPath=$noHooks", "-c", "core.fsmonitor=false", "-c", "core.symlinks=false", "-c", "protocol.allow=never") +
                schemes.flatMap { listOf("-c", "protocol.$it.allow=always") }

        fun fetch(url: String, commit: String): List<String> =
            listOf("fetch", "-q", "--depth", "1", "--no-tags", "--no-recurse-submodules", "--no-write-fetch-head", url, commit)

        val ENVIRONMENT: Map<String, String> = mapOf("GIT_TERMINAL_PROMPT" to "0", "GIT_CONFIG_NOSYSTEM" to "1")
    }
}

/**
 * Fetches one commit of a git repository read-only, to look inside a plugin (docs/Local-CLI-Agents.md, "Role kits"). The commit must be
 * named by its full 40-character id (pinned: a branch name is refused), the address must be https with no user name or password, and
 * only `.md`, `.json` and `.toml` blobs of at most 64 KB are read, out of a [PluginRepository]. Nothing in it is run.
 */
class PluginFetch(private val schemes: Set<String> = setOf("https"), private val repositories: (schemes: Set<String>) -> PluginRepository) {
    suspend fun fetch(url: String, commit: String, folder: String): PluginFetched =
        read(url, commit, folder) { path, size -> size <= MAX_BLOB && listOf(".md", ".json", ".toml").any(path::endsWith) }

    /** Reads only the files at [paths] of [commit], such as a marketplace's list, which may be longer than a plugin's own files. */
    suspend fun fetchOnly(url: String, commit: String, paths: Set<String>): PluginFetched =
        read(url, commit, "") { path, size -> size <= MAX_LIST && path in paths }

    private suspend fun read(url: String, commit: String, folder: String, wanted: (path: String, size: Long) -> Boolean): PluginFetched {
        val uri = runCatching { URI(url.trim()) }.getOrNull()
        require(uri != null && uri.scheme?.lowercase() in schemes) { "The address must start with ${schemes.joinToString(" or ") { "$it://" }}." }
        require(uri.userInfo == null && uri.rawQuery == null && uri.rawFragment == null) { "The address may not hold a user name, password or query." }
        require(uri.scheme.lowercase() == "file" || !uri.host.isNullOrBlank()) { "The address has no host." }
        require(Regex("[0-9a-f]{40}").matches(commit.trim())) { "Pin it to a full 40-character commit id; a branch or tag name is not accepted." }
        val prefix = folder.trim().trim('/')
        require(prefix.isEmpty() || prefix.split('/').all { it.isNotEmpty() && it != "." && it != ".." && Regex("[A-Za-z0-9._-]+").matches(it) }) { "The folder is not a plain path inside the repository." }
        val sha = commit.trim()
        return withContext(Dispatchers.IO) {
            val repository = repositories(schemes)
            try {
                val chosen = linkedMapOf<String, String>()
                val others = mutableListOf<String>()
                for (entry in repository.listing(url.trim(), sha).split('\u0000').filter { it.isNotBlank() }) {
                    val meta = entry.substringBefore('\t').trim().split(Regex("\\s+"))
                    val path = entry.substringAfter('\t')
                    if (meta.size < 4 || (prefix.isNotEmpty() && !path.startsWith("$prefix/"))) continue
                    val rel = if (prefix.isEmpty()) path else path.removePrefix("$prefix/")
                    val mode = meta[0]; val size = meta[3].toLongOrNull() ?: Long.MAX_VALUE
                    if ((mode == "100644" || mode == "100755") && wanted(rel, size) && chosen.size < MAX_FILES) chosen[rel] = meta[2]
                    else if (others.size < MAX_OTHERS) others += rel
                }
                val texts = repository.texts(chosen.values.distinct())
                PluginFetched(chosen.filterValues { it in texts }.mapValues { texts.getValue(it.value) }, others + chosen.filterValues { it !in texts }.keys)
            } finally {
                runCatching { repository.close() }
            }
        }
    }

    private companion object { const val MAX_BLOB = 64 * 1024L; const val MAX_LIST = 1024 * 1024L; const val MAX_FILES = 300; const val MAX_OTHERS = 300 }
}
