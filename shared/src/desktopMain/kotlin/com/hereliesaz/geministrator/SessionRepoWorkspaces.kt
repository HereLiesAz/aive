package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.domain.RepositorySource
import com.hereliesaz.geministrator.hostbridge.AppliedChange
import com.hereliesaz.geministrator.hostbridge.ChangeRefusal
import com.hereliesaz.geministrator.hostbridge.FinishedWorkspace
import com.hereliesaz.geministrator.hostbridge.SessionWorkspaces
import com.hereliesaz.geministrator.hostbridge.ValidatedChange
import com.hereliesaz.geministrator.hostbridge.WorkspaceRead
import com.hereliesaz.geministrator.hostbridge.WorkspaceOpened
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Where the changes a joined session sends are applied (docs/MCP.md, "Two-way tie-in"; docs/Local-CLI-Agents.md, "What the app does when
 * one runs"). It reuses the command-line agents' machinery rather than a second copy: a fresh `git worktree` of the linked
 * **Local** repository, made from the finished work the step builds on or else the committed `HEAD`, on its own branch `aive/cli-session-<task>-<id>`, git run with hooks off and no inherited `GIT_*`
 * variables, a fixed commit identity, changes to Git's control files and links that leave the tree refused, and the worktree removed when
 * the step ends with the branch kept only when it holds a commit. The session never touches any of it; the app applies the change.
 *
 * The person's own checkout and its index are never touched, and nothing is merged or pushed.
 */
internal class SessionRepoWorkspaces(
    private val tempRoot: File = File(System.getProperty("java.io.tmpdir").orEmpty()),
    private val noHooks: File = CliAgentProvider.sharedNoHooksDir(tempRoot),
    private val gitTimeoutMillis: Long = 120_000L,
) : SessionWorkspaces {
    private class Space(val root: File, val worktree: File, val branch: String, val base: String, var commits: Int = 0)

    private val mutex = Mutex()
    private val spaces = HashMap<String, Space>()

    override suspend fun open(offerId: String, repository: RepositoryRef?, label: String, upstreamCommit: String?): WorkspaceOpened {
        val root = repository?.takeIf { it.source == RepositorySource.Local }?.localPath?.let(::File)?.takeIf { it.isDirectory }
            ?: throw IllegalStateException("This step changes a repository, which needs a linked Local Git repository on this computer")
        val base = worktreeBase(upstreamCommit) { git(root, "rev-parse", "--verify", "--quiet", it) }
            ?: throw IllegalStateException(noBaseReason(upstreamCommit))
        val slug = label.lowercase().filter { it.isLetterOrDigit() || it == '-' }.take(30).ifEmpty { "step" }
        val branch = "aive/cli-session-$slug-${UUID.randomUUID().toString().take(8)}"
        val worktree = File(Files.createTempDirectory(tempRoot.toPath(), "aive-session-").toFile(), "tree")
        try {
            val added = git(root, "worktree", "add", "-b", branch, worktree.absolutePath, base)
            if (added.exitCode != 0) throw IllegalStateException("Could not make a worktree: ${added.stderr.text.take(300)}")
            val tracked = git(worktree, "ls-files", "-z", "-s", maxChars = MAX_LISTING_CHARS)
            if (tracked.exitCode != 0) throw IllegalStateException("Could not list the worktree's files: ${tracked.stderr.text.take(300)}")
            // Only the end of a cut listing is kept, so a link that must be checked could be missing.
            if (tracked.stdout.truncated) throw IllegalStateException("This repository tracks too many files to check")
            val links = parseTrackedEntries(tracked.stdout.text).filter { it.isSymlink }.map { it.path }
            escapingSymlink(worktree, links)?.let { throw IllegalStateException("This repository tracks a symbolic link that points outside the worktree ($it)") }
        } catch (failure: Exception) {
            removeTree(root, worktree, branch, deleteBranch = true)
            throw failure
        }
        mutex.withLock { spaces[offerId] = Space(root, worktree, branch, base) }
        return WorkspaceOpened(branch, base)
    }

    override suspend fun apply(offerId: String, change: ValidatedChange): AppliedChange {
        val space = mutex.withLock { spaces[offerId] } ?: throw ChangeRefusal("This step has no working copy any more")
        // One change at a time per step: the worktree is a single place.
        return mutex.withLock {
            val tree = space.worktree
            try {
                if (change.patch != null) applyPatch(space, change.patch) else writeFiles(space, change)
                val changed = changedPaths(tree)
                if (changed.isEmpty()) throw ChangeRefusal("The change made no difference to the files")
                changed.firstOrNull(::isGitControlPath)?.let { throw ChangeRefusal("The change touches $it, which controls how Git behaves") }
                val allowed = change.paths.toSet()
                changed.firstOrNull { it !in allowed }?.let { throw ChangeRefusal("The change touched $it, which it did not name") }
                changed.firstOrNull { Files.isSymbolicLink(tree.toPath().resolve(it)) }?.let { throw ChangeRefusal("The change made $it a symbolic link, which is not accepted") }
                git(tree, "add", "-A")
                val title = change.message.ifBlank { "Changes from a joined session" }
                val commit = git(
                    tree, "-c", "user.name=Aive", "-c", "user.email=aive@localhost", "-c", "commit.gpgsign=false",
                    "commit", "--no-verify", "-m", "Joined session: ${title.take(72)}", "-m", "Aive-Provider: external-session\nAive-Offer: $offerId",
                )
                if (commit.exitCode != 0) throw ChangeRefusal("Could not commit the change: ${commit.stderr.text.take(200)}")
                space.commits += 1
                AppliedChange(git(tree, "rev-parse", "HEAD").stdout.text.trim(), changed)
            } catch (failure: Exception) {
                // Whatever went wrong, the worktree goes back to the last commit: nothing half-applied is left to be committed with the next change.
                runCatching { git(tree, "reset", "--hard", "HEAD"); git(tree, "clean", "-fdq") }
                throw failure
            }
        }
    }

    override suspend fun read(offerId: String, path: String, maxChars: Int, maxEntries: Int): WorkspaceRead {
        val space = mutex.withLock { spaces[offerId] } ?: throw ChangeRefusal("This step has no working copy any more")
        val root = space.worktree.toPath().toAbsolutePath().normalize()
        val target = root.resolve(path).normalize()
        if (!target.startsWith(root)) throw ChangeRefusal("The path leaves the working copy")
        // No part of the path may be a link: a tracked link could point at the person's own files.
        var cursor = target
        while (cursor != root) {
            if (Files.isSymbolicLink(cursor)) throw ChangeRefusal("The path goes through a symbolic link, which is not read")
            cursor = cursor.parent ?: throw ChangeRefusal("The path leaves the working copy")
        }
        return withContext(kotlinx.coroutines.Dispatchers.IO) {
            when {
                Files.isDirectory(target) -> {
                    val names = Files.list(target).use { stream ->
                        stream.map { it.fileName.toString() to Files.isDirectory(it, java.nio.file.LinkOption.NOFOLLOW_LINKS) }.collect(java.util.stream.Collectors.toList())
                    }.filter { it.first != ".git" && !Files.isSymbolicLink(target.resolve(it.first)) }
                        .sortedBy { it.first }.map { if (it.second) it.first + "/" else it.first }
                    WorkspaceRead(isFolder = true, text = "", entries = names.take(maxEntries), truncated = names.size > maxEntries)
                }
                Files.isRegularFile(target) -> {
                    val bytes = Files.newInputStream(target).use { it.readNBytes(maxChars * 4 + 4) }
                    if (bytes.any { it == 0.toByte() }) throw ChangeRefusal("That file is binary; only text is read")
                    val text = bytes.toString(Charsets.UTF_8)
                    val tooLong = text.length > maxChars || Files.size(target) > bytes.size
                    WorkspaceRead(isFolder = false, text = text.take(maxChars), entries = emptyList(), truncated = tooLong)
                }
                else -> throw ChangeRefusal("There is no such file or folder in the working copy")
            }
        }
    }

    override suspend fun finish(offerId: String): FinishedWorkspace? {
        val space = mutex.withLock { spaces.remove(offerId) } ?: return null
        return withContext(NonCancellable) {
            val head = git(space.worktree, "rev-parse", "HEAD").stdout.text.trim()
            val result = if (space.commits > 0 && head.isNotEmpty() && head != space.base) {
                val diff = git(space.worktree, "diff", "${space.base}..$head", maxChars = MAX_LISTING_CHARS).stdout
                FinishedWorkspace(space.branch, space.base, head, labelledDiff(diff, MAX_GIT_OUTPUT_CHARS).text)
            } else null
            removeTree(space.root, space.worktree, space.branch, deleteBranch = result == null)
            result
        }
    }

    override suspend fun discard(offerId: String) {
        val space = mutex.withLock { spaces.remove(offerId) } ?: return
        withContext(NonCancellable) { removeTree(space.root, space.worktree, space.branch, deleteBranch = true) }
    }

    override suspend fun discardAll() {
        val all = mutex.withLock { spaces.values.toList().also { spaces.clear() } }
        withContext(NonCancellable) { all.forEach { removeTree(it.root, it.worktree, it.branch, deleteBranch = true) } }
    }

    /** True while [offerId] has a worktree (for tests and the desk). */
    suspend fun isOpen(offerId: String): Boolean = mutex.withLock { offerId in spaces }

    // ---- Applying ------------------------------------------------------------------------

    private suspend fun applyPatch(space: Space, patch: String) {
        val file = File.createTempFile("aive-change-", ".patch", tempRoot)
        try {
            file.writeText(patch, Charsets.UTF_8)
            val check = git(space.worktree, "apply", "--check", "--whitespace=nowarn", file.absolutePath)
            if (check.exitCode != 0) throw ChangeRefusal("The patch does not apply to the files as they stand (base ${space.base.take(10)}, plus any earlier change): ${check.stderr.text.trim().take(240)}")
            val done = git(space.worktree, "apply", "--whitespace=nowarn", file.absolutePath)
            if (done.exitCode != 0) throw ChangeRefusal("The patch could not be applied: ${done.stderr.text.trim().take(240)}")
        } finally {
            runCatching { file.delete() }
        }
    }

    private fun writeFiles(space: Space, change: ValidatedChange) {
        val root = space.worktree.toPath().toAbsolutePath().normalize()
        // Check every target before writing any, so a refused file leaves nothing behind.
        val targets = change.files.map { f ->
            val target = root.resolve(f.path).normalize()
            if (!target.startsWith(root)) throw ChangeRefusal("The path ${f.path.take(80)} leaves the working copy")
            var cursor = target
            while (cursor != root) {
                if (Files.isSymbolicLink(cursor)) throw ChangeRefusal("The path ${f.path.take(80)} goes through a symbolic link")
                cursor = cursor.parent ?: throw ChangeRefusal("The path ${f.path.take(80)} leaves the working copy")
            }
            if (Files.isDirectory(target)) throw ChangeRefusal("${f.path.take(80)} is a folder, not a file")
            target to f.content
        }
        for ((target, content) in targets) {
            Files.createDirectories(target.parent)
            Files.write(target, content.toByteArray(Charsets.UTF_8))
        }
    }

    // ---- git -----------------------------------------------------------------------------

    private suspend fun changedPaths(worktree: File): List<String> {
        val status = git(worktree, "status", "--porcelain=v1", "-z", "--untracked-files=all", maxChars = MAX_LISTING_CHARS)
        if (status.stdout.truncated) throw ChangeRefusal("The change touches too many files to check")
        // Entries are "XY path"; a rename carries a second path, which a refused patch never has.
        return status.stdout.text.split('\u0000').filter { it.length > 3 }.map { it.substring(3) }
    }

    private suspend fun removeTree(root: File, worktree: File, branch: String, deleteBranch: Boolean) {
        runCatching { git(root, "worktree", "remove", "--force", worktree.absolutePath) }
        runCatching { worktree.parentFile?.deleteRecursively() }
        runCatching { git(root, "worktree", "prune") }
        if (deleteBranch) runCatching { git(root, "branch", "-D", branch) }
    }

    private suspend fun git(directory: File, vararg args: String, maxChars: Int = MAX_GIT_OUTPUT_CHARS): BoundedProcessResult = runBoundedProcess(
        command = listOf("git", "-c", "core.hooksPath=${noHooks.absolutePath}", "-c", "core.fsmonitor=false", "-c", "core.autocrlf=false") + args,
        directory = directory, environment = null, timeoutMillis = gitTimeoutMillis, maxChars = maxChars,
    )

    private companion object {
        const val MAX_GIT_OUTPUT_CHARS = 400_000
    }
}
