package com.hereliesaz.geministrator.retrieval

import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.domain.RepositorySource
import com.hereliesaz.geministrator.domain.displayName
import com.hereliesaz.geministrator.net.ResponseTooLargeException
import com.hereliesaz.geministrator.net.boundedBodyText
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.vector.BuiltInTextEmbedder
import com.hereliesaz.geministrator.workflow.RepositoryServiceTokenProvider
import com.hereliesaz.geministrator.workflow.gitLabApiBase
import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.HttpResponse
import io.ktor.http.encodeURLPathPart
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Chunks of a gitlab.com repository's files, read through the REST API for requests that name a GitLab repository; the
 * counterpart of [GitHubRepositoryChunkSource], with the same file choice ([GitHubRepositoryChunkSource.pathScore] and
 * [GitHubRepositoryChunkSource.isReadable]).
 *
 * The tree is read page by page, at most [maxTreePages] pages (GitLab lists it alphabetically, so a larger repository loses
 * its last directories), at most every [treeRefresh]; only the chosen files are fetched, cached by blob id. GitLab's tree
 * gives no sizes, so a file over [maxFileBytes] is found when its blob is read, and contributes nothing.
 */
class GitLabRepositoryChunkSource(
    private val tokenProvider: RepositoryServiceTokenProvider,
    private val httpClient: HttpClient,
    private val maxFiles: Int = 24,
    private val maxFileBytes: Int = 48_000,
    private val treeRefresh: Duration = 5.minutes,
    private val maxTreePages: Int = 50,
    private val maxCachedFiles: Int = 512,
    private val timeSource: TimeSource = TimeSource.Monotonic,
) : ContextChunkSource {
    private val json = Json { ignoreUnknownKeys = true }
    private val trees = LruCache<String, Pair<TimeMark, List<TreeEntry>>>(MAX_CACHED_TREES)
    private val files = LruCache<String, List<String>>(maxCachedFiles)

    override suspend fun chunks(request: AgentTaskRequest): List<TextChunk> {
        val repository = request.repository?.takeIf { it.source == RepositorySource.GitLab } ?: return emptyList()
        val token = tokenProvider.getToken().trim()
        if (token.isEmpty()) return emptyList()
        val projectUrl = "${repository.gitLabApiBase()}/projects/${repository.displayName().encodeURLPathPart()}"
        val queryWords = BuiltInTextEmbedder.tokens(request.retrievalQuery()).toSet()
        val named = request.namedPaths()
        // GitLab's tree gives no sizes: an oversized file is found when its blob is read.
        val choice = chooseRepositoryFiles(
            tree(repository, projectUrl, token), named, queryWords, maxFiles, maxFileBytes.toLong(), { it.path }, { 0L },
        )
        val idPrefix = "repo:gitlab:${repository.displayName()}"
        return choice.read.flatMap { entry ->
            val chunks = fileChunks(entry, projectUrl, token)
            if (chunks.isEmpty() && named != null) {
                return@flatMap listOf(
                    notIncludedChunk(idPrefix, entry.path, "it is empty, binary or larger than $maxFileBytes bytes"),
                )
            }
            chunks.mapIndexed { i, text ->
                TextChunk(
                    id = "$idPrefix:${entry.path}#$i",
                    label = "Repository file ${entry.path}" + if (i > 0) " (part ${i + 1})" else "",
                    text = text,
                )
            }
        } + choice.refused.map { (path, why) -> notIncludedChunk(idPrefix, path, why) }
    }

    /** The files on the default branch (the project's own when the reference names none). */
    private suspend fun tree(repository: RepositoryRef, projectUrl: String, token: String): List<TreeEntry> {
        val ref = repository.defaultBranch?.takeIf(String::isNotBlank)
        val key = "${repository.displayName()}@${ref.orEmpty()}"
        trees.get(key)?.let { (fetchedAt, entries) -> if (fetchedAt.elapsedNow() < treeRefresh) return entries }
        val entries = mutableListOf<TreeEntry>()
        for (page in 1..maxTreePages) {
            val body = httpClient.get("$projectUrl/repository/tree") {
                if (ref != null) parameter("ref", ref)
                parameter("recursive", true)
                parameter("per_page", PAGE_SIZE)
                parameter("page", page)
                gitLabHeaders(token)
            }.requireSuccessBody("read the file tree of $key")
            val items = json.decodeFromString<List<TreeEntry>>(body)
            entries += items.filter { it.type == "blob" }
            if (items.size < PAGE_SIZE) break
        }
        trees.put(key, timeSource.markNow() to entries)
        return entries
    }

    private suspend fun fileChunks(entry: TreeEntry, projectUrl: String, token: String): List<String> {
        files.get(entry.id)?.let { return it }
        val chunks = try {
            val text = httpClient.get("$projectUrl/repository/blobs/${entry.id.encodeURLPathPart()}/raw") {
                gitLabHeaders(token)
            }.requireSuccessBody("read ${entry.path}", maxFileBytes)
            if ('\u0000' in text) emptyList() else chunkText(text)
        } catch (_: ResponseTooLargeException) {
            emptyList()
        }
        files.put(entry.id, chunks)
        return chunks
    }

    private fun HttpRequestBuilder.gitLabHeaders(token: String) {
        header("PRIVATE-TOKEN", token)
    }

    private suspend fun HttpResponse.requireSuccessBody(operation: String, maxBytes: Int? = null): String {
        val body = if (maxBytes == null) boundedBodyText() else boundedBodyText(maxBytes)
        if (status.value !in 200..299) error("Unable to $operation: HTTP ${status.value}")
        return body
    }

    @Serializable
    internal data class TreeEntry(val id: String, val path: String, val type: String)

    private companion object {
        const val PAGE_SIZE = 100
    }
}
