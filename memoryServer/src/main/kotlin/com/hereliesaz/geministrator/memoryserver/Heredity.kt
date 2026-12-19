package com.hereliesaz.geministrator.memoryserver

import java.io.File

/**
 * Where a run sits (the owner's design): a host session is a **run** with its own bank (`session:<id>`; a session outside any workflow
 * is its own root, docs/Memory-layer.md "Workflow banks and lineage"); a run that belongs to a **project** continues the project's
 * collective bank; a project that belongs to a **repository** continues that repository's collective bank. There is no other bank.
 * [workflows] lists the run first, then its ancestors, nearest first; recall reads along exactly that line (`LineageMemoryStore`:
 * a run's own records plus every ancestor's, nothing copied). A run with neither is an unparented root and reads only its own bank.
 */
data class Chain(val run: String, val project: String?, val repository: String?) {
    val workflows: List<String> get() = listOfNotNull(run, project, repository)
}

/** A git repository as the app names it: `repository:<host>/<owner>/<name>`, taken from the remote's address (never the address itself). */
data class RepoId(val workflowId: String, val ownerName: String)

object RepoIdentity {
    const val PREFIX = "repository:"
    const val PROJECT_PREFIX = "project:"

    /** The repository of [cwd] by its `origin` (else its first) remote, read from the git folder's config; no process is run. Null when there is none. */
    fun of(cwd: String): RepoId? {
        val config = gitConfig(File(cwd)) ?: return null
        val url = remoteUrl(runCatching { config.readText() }.getOrDefault("")) ?: return null
        return normalize(url)
    }

    private fun gitConfig(start: File): File? {
        var dir: File? = runCatching { start.canonicalFile }.getOrNull()
        var steps = 0
        while (dir != null && steps++ < 40) {
            val git = File(dir, ".git")
            if (git.isDirectory) return File(git, "config").takeIf(File::isFile)
            if (git.isFile) {
                // A linked worktree: `.git` is a file naming the git folder, whose `commondir` names the shared one.
                val base = dir
                val target = runCatching { git.readText().trim().removePrefix("gitdir:").trim() }.getOrNull()?.let { File(it).let { f -> if (f.isAbsolute) f else File(base, it) } }
                val common = target?.let { t -> runCatching { File(t, "commondir").readText().trim() }.getOrNull()?.let { c -> File(c).let { f -> if (f.isAbsolute) f else File(t, c) } } }
                return (common ?: target)?.let { File(it, "config") }?.takeIf(File::isFile)
            }
            dir = dir.parentFile
        }
        return null
    }

    /** The `url` of `[remote "origin"]`, else of the first remote section. */
    internal fun remoteUrl(config: String): String? {
        var section = ""
        val urls = linkedMapOf<String, String>()
        for (raw in config.lineSequence()) {
            val line = raw.trim()
            if (line.startsWith("[")) section = line
            else if (section.startsWith("[remote ") && line.startsWith("url") && '=' in line) urls.putIfAbsent(section, line.substringAfter('=').trim())
        }
        return urls["[remote \"origin\"]"] ?: urls.values.firstOrNull()
    }

    /** `host/<every path component>`, lowercase, from https, ssh and scp-style addresses; credentials in the address are dropped, never kept. */
    internal fun normalize(url: String): RepoId? {
        var u = url.trim()
        u = u.substringAfter("://", u)
        u = u.substringAfter('@', u)
        u = u.replace(':', '/').trimEnd('/').removeSuffix(".git")
        val parts = u.split('/').filter(String::isNotBlank).map(String::lowercase)
        if (parts.size < 3) return null
        if (parts.any { s -> s.any { !(it.isLetterOrDigit() || it in "-_.") } || s == ".." || s == "." }) return null
        // The whole path is the identity (a GitLab subgroup is part of it): team-a/common/service and team-b/common/service are two repositories.
        return RepoId("$PREFIX${parts.joinToString("/")}", parts.takeLast(2).joinToString("/"))
    }
}
