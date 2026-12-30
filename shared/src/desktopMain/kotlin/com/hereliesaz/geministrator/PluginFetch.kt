package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.net.ChildProcessEnvironment
import java.io.File
import java.net.URI
import java.nio.file.Files

/** The text files of one plugin folder at one commit, and the names of everything else in it. */
class PluginFetched(val files: Map<String, String>, val otherPaths: List<String>)

/**
 * Fetches one commit of a git repository read-only, to look inside a plugin (docs/Local-CLI-Agents.md, "Role kits"). The commit must be
 * named by its full 40-character id (pinned: a branch name is refused), the address must be https with no user name or password, and nothing
 * is checked out: the objects are fetched into a throwaway repository with hooks, filters, symbolic links and submodules out of reach, and
 * only `.md`, `.json` and `.toml` blobs of at most 64 KB are read, by `git cat-file blob` (no filter is applied). Nothing in it is run.
 */
class PluginFetch(private val schemes: Set<String> = setOf("https")) {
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
        val work = Files.createTempDirectory("aive-plugin-").toFile()
        val noHooks = File(work, "nohooks").apply { mkdirs() }
        val repo = File(work, "repo").apply { mkdirs() }
        val env = ChildProcessEnvironment.allowed(System.getenv()) + mapOf("GIT_TERMINAL_PROMPT" to "0", "GIT_CONFIG_NOSYSTEM" to "1")
        suspend fun git(vararg args: String) = runBoundedProcess(
            command = listOf("git", "-c", "core.hooksPath=${noHooks.absolutePath}", "-c", "core.fsmonitor=false", "-c", "core.symlinks=false", "-c", "protocol.allow=never") +
                schemes.flatMap { listOf("-c", "protocol.$it.allow=always") } + args,
            directory = repo, environment = env, timeoutMillis = 120_000, maxChars = 2_000_000,
        )
        try {
            check(git("init", "-q").exitCode == 0) { "Could not make a scratch repository." }
            val fetched = git("fetch", "-q", "--depth", "1", "--no-tags", "--no-recurse-submodules", "--no-write-fetch-head", url.trim(), sha)
            check(fetched.exitCode == 0) { "Could not fetch that commit: ${fetched.stderr.text.trim().take(300)}" }
            val listing = git("ls-tree", "-r", "-z", "--long", sha)
            check(listing.exitCode == 0) { "Could not list that commit." }
            val files = linkedMapOf<String, String>()
            val others = mutableListOf<String>()
            for (entry in listing.stdout.text.split('\u0000').filter { it.isNotBlank() }) {
                val meta = entry.substringBefore('\t').trim().split(Regex("\\s+"))
                val path = entry.substringAfter('\t')
                if (meta.size < 4 || (prefix.isNotEmpty() && !path.startsWith("$prefix/"))) continue
                val rel = if (prefix.isEmpty()) path else path.removePrefix("$prefix/")
                val mode = meta[0]; val size = meta[3].toLongOrNull() ?: Long.MAX_VALUE
                val text = (mode == "100644" || mode == "100755") && wanted(rel, size) && files.size < MAX_FILES
                if (text) {
                    val blob = git("cat-file", "blob", "$sha:$path")
                    if (blob.exitCode == 0 && !blob.stdout.truncated) files[rel] = blob.stdout.text else if (others.size < MAX_OTHERS) others += rel
                } else if (others.size < MAX_OTHERS) others += rel
            }
            return PluginFetched(files, others)
        } finally {
            runCatching { work.deleteRecursively() }
        }
    }

    private companion object { const val MAX_BLOB = 64 * 1024L; const val MAX_LIST = 1024 * 1024L; const val MAX_FILES = 300; const val MAX_OTHERS = 300 }
}
