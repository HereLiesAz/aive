package com.hereliesaz.geministrator.retrieval

import com.hereliesaz.geministrator.domain.RepositorySource
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.vector.BuiltInTextEmbedder
import com.hereliesaz.geministrator.workflow.RepositoryFileProposal

/** A file in a local repository: committed ([blob] set) or read from disk ([blob] null). */
data class LocalRepositoryFile(val path: String, val size: Long, val blob: String? = null)

/**
 * Platform access to a local repository: the git command line on desktop, JGit on Android
 * (over the copy imported into app storage). Every method returns null when the folder is not a
 * Git repository or the object does not exist, never throws for that.
 */
interface LocalRepositoryReader {
    /** The commit [ref] names in the repository at [root]. */
    suspend fun resolveCommit(root: String, ref: String): String?

    /** Every file in [commit]'s tree. */
    suspend fun committedFiles(root: String, commit: String): List<LocalRepositoryFile>?

    suspend fun readBlob(root: String, blob: String): String?

    /** Strict, bounded read of literal paths at HEAD; never falls back to disk or treats a failed read as absence. */
    suspend fun snapshot(root: String, paths: List<String>): RepositoryFileProposal =
        error("Committed file snapshots are unsupported by this repository reader")

    /** Commit approved replacements to a new branch without changing the working tree or index. */
    suspend fun commitProposal(root: String, branch: String, proposal: RepositoryFileProposal): String =
        error("Host-owned commits are unsupported by this repository reader")

    /** Files on disk under [root], for a folder that is not a Git repository. */
    suspend fun diskFiles(root: String): List<LocalRepositoryFile>

    suspend fun readDisk(root: String, path: String): String?
}

/**
 * Chunks of a local repository's files, for requests whose repository is a local folder, on
 * desktop and Android alike.
 *
 * Files are read at the commit an agent's worktree branch starts from, not from the working copy:
 * the latest `headCommit` an upstream artifact carries (a previous task's branch), else HEAD, as
 * the local workspace agent resolves it. Uncommitted edits are therefore never shown as if they
 * were the code being changed. Selection mirrors [GitHubRepositoryChunkSource]: the files a task names, else
 * the [maxFiles] text files whose paths share the most words with the request (READMEs always qualify); each
 * committed file's chunks are cached by blob SHA. A folder that is not a Git repository is read from disk.
 */
class LocalRepositoryChunkSource(
    private val reader: LocalRepositoryReader,
    private val maxFiles: Int = 24,
    private val maxFileBytes: Long = 48_000,
    private val maxCachedFiles: Int = 512,
) : ContextChunkSource {
    private val trees = LruCache<String, List<LocalRepositoryFile>>(MAX_CACHED_TREES)
    private val files = LruCache<String, List<String>>(maxCachedFiles)

    override suspend fun chunks(request: AgentTaskRequest): List<TextChunk> {
        val repository = request.repository?.takeIf { it.source == RepositorySource.Local } ?: return emptyList()
        val root = repository.localPath?.takeIf(String::isNotBlank) ?: return emptyList()
        val queryWords = BuiltInTextEmbedder.tokens(request.retrievalQuery()).toSet()
        val upstream = request.contextArtifacts.mapNotNull { it.metadata["headCommit"]?.takeIf(String::isNotBlank) }.lastOrNull()
        val commit = listOfNotNull(upstream, "HEAD").firstNotNullOfOrNull { reader.resolveCommit(root, it) }
        val tree = if (commit != null) {
            val key = "$root@$commit"
            // A failed read is not cached: the next request tries again.
            trees.get(key) ?: reader.committedFiles(root, commit)?.also { trees.put(key, it) } ?: return emptyList()
        } else {
            reader.diskFiles(root)
        }
        val named = request.namedPaths()
        val choice = chooseRepositoryFiles(tree, named, queryWords, maxFiles, maxFileBytes, { it.path }, { it.size })
        val idPrefix = "local:$root@${commit ?: "disk"}"
        return choice.read.flatMap { file ->
            val chunks = fileChunks(root, file)
            if (chunks.isEmpty() && named != null) {
                return@flatMap listOf(notIncludedChunk(idPrefix, file.path, "it is empty, binary or could not be read"))
            }
            chunks.mapIndexed { i, text ->
                TextChunk(
                    id = "$idPrefix:${file.path}#$i",
                    label = "Repository file ${file.path}" + if (i > 0) " (part ${i + 1})" else "",
                    text = text,
                )
            }
        } + choice.refused.map { (path, why) -> notIncludedChunk(idPrefix, path, why) }
    }

    private suspend fun fileChunks(root: String, file: LocalRepositoryFile): List<String> {
        // A committed blob never changes, so its chunks are kept. A file on disk is read every time: an edit can leave
        // its path and size as they were.
        val blob = file.blob
        if (blob != null) files.get(blob)?.let { return it }
        val text = if (blob != null) reader.readBlob(root, blob) else reader.readDisk(root, file.path)
        if (text == null) return emptyList()
        val chunks = if ('\u0000' in text) emptyList() else chunkText(text)
        if (blob != null) files.put(blob, chunks)
        return chunks
    }
}
