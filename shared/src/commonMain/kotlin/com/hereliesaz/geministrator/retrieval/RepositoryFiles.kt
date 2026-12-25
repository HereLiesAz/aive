package com.hereliesaz.geministrator.retrieval

import com.hereliesaz.geministrator.domain.TaskResource
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/*
 * What the three repository sources share: which files a request reads, and a cache that sessions starting in parallel
 * can share.
 */

/** A bounded least-recently-used map. The lock is never held while a value is being loaded. */
internal class LruCache<K : Any, V : Any>(private val capacity: Int) {
    private val mutex = Mutex()
    private val entries = LinkedHashMap<K, V>()

    suspend fun get(key: K): V? = mutex.withLock {
        entries.remove(key)?.also { entries[key] = it }
    }

    suspend fun put(key: K, value: V) {
        mutex.withLock {
            entries.remove(key)
            entries[key] = value
            while (entries.size > capacity) entries.remove(entries.keys.first())
        }
    }
}

/** How many repository trees a source holds at once. */
internal const val MAX_CACHED_TREES = 8

/** The patterns of the request's [TaskResource.RepositoryFiles], or null when it names no files. */
internal fun AgentTaskRequest.namedPaths(): List<String>? =
    resources.filterIsInstance<TaskResource.RepositoryFiles>().firstOrNull()?.paths

internal fun isNamed(path: String, named: List<String>?): Boolean =
    named != null && named.any { RepositoryFilesNarrowedSource.pathMatches(it, path) }

/** The files to read, and the named files that will not be read, each with why. */
internal class FileChoice<T>(val read: List<T>, val refused: List<Pair<String, String>>)

/**
 * The [maxFiles] of [entries] a request reads. A request that names files gets those, whatever else its words resemble,
 * best path match first; a named file that cannot be read is reported in [FileChoice.refused]. Otherwise the text files
 * whose paths share the most words with the request.
 */
internal fun <T> chooseRepositoryFiles(
    entries: List<T>,
    named: List<String>?,
    queryWords: Set<String>,
    maxFiles: Int,
    maxFileBytes: Long,
    pathOf: (T) -> String,
    sizeOf: (T) -> Long,
): FileChoice<T> {
    val refused = mutableListOf<Pair<String, String>>()
    val candidates = entries.filter { entry ->
        val path = pathOf(entry)
        if (named != null && !isNamed(path, named)) return@filter false
        val why = when {
            !GitHubRepositoryChunkSource.isReadable(path) -> "not a kind of text file that is read"
            sizeOf(entry) > maxFileBytes -> "larger than $maxFileBytes bytes"
            else -> null
        }
        if (why != null && named != null) refused += path to why
        why == null
    }
    val read = candidates
        .map { entry -> entry to GitHubRepositoryChunkSource.pathScore(pathOf(entry), queryWords) }
        .filter { (_, score) -> named != null || score > 0 }
        .sortedWith(compareByDescending<Pair<T, Int>> { it.second }.thenBy { pathOf(it.first) })
        .take(maxFiles)
        .map { it.first }
    if (named != null && candidates.size > read.size) {
        val kept = read.mapTo(HashSet(), pathOf)
        candidates.map(pathOf).filter { it !in kept }.forEach { refused += it to "past the limit of $maxFiles files" }
    }
    return FileChoice(read, refused.take(maxFiles))
}

/** Says, in place of a named file's text, why the agent does not have it. */
internal fun notIncludedChunk(idPrefix: String, path: String, why: String): TextChunk =
    TextChunk(id = "$idPrefix:$path#refused", label = "Repository file $path", text = "$path was not included: $why.")
