package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.sanitizeGitEnvironment
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** One finished git command. */
internal class GitAnswer(val exitCode: Int, val out: String, val err: String) {
    val ok: Boolean get() = exitCode == 0
}

/**
 * Runs `git` for the memory branch: fixed argument lists, no inherited `GIT_*`, no prompts, no hooks of the repository (a push is the
 * exception: the user's own pre-push check stays in force), and only the file, https and ssh transports.
 */
internal class BankGit(private val gitDir: File, private val scratch: File) {
    fun run(
        vararg args: String,
        stdin: String? = null,
        stdoutTo: File? = null,
        index: File? = null,
        author: Boolean = false,
        repositoryHooks: Boolean = false,
    ): GitAnswer = execute(listOf("--git-dir=${gitDir.path}") + args, scratch, stdin, stdoutTo, index, author, repositoryHooks, noHooks())

    /** [run] in the memory branch's own worktree. */
    fun inWorktree(worktree: File, vararg args: String): GitAnswer = execute(args.toList(), worktree, hooksPath = noHooks())

    /** The first line a command that must succeed prints. */
    fun need(vararg args: String, stdin: String? = null, index: File? = null, author: Boolean = false): String {
        val answer = run(*args, stdin = stdin, index = index, author = author)
        if (!answer.ok) throw MemoryRefused("git ${args.first()} failed: ${answer.err.trim().take(300)}")
        return answer.out.trim()
    }

    private fun noHooks(): File = File(scratch, "no-hooks").apply { mkdirs() }

    companion object {
        private const val TIMEOUT_MINUTES = 15L

        fun execute(
            args: List<String>,
            directory: File,
            stdin: String? = null,
            stdoutTo: File? = null,
            index: File? = null,
            author: Boolean = false,
            repositoryHooks: Boolean = false,
            hooksPath: File? = null,
        ): GitAnswer {
            val settings = mutableListOf("git", "-c", "core.fsmonitor=false", "-c", "core.autocrlf=false")
            if (!repositoryHooks && hooksPath != null) settings += listOf("-c", "core.hooksPath=${hooksPath.path}")
            val builder = ProcessBuilder(settings + args).directory(directory)
            sanitizeGitEnvironment(builder)
            builder.environment().apply {
                put("GIT_ALLOW_PROTOCOL", "file:https:ssh")
                put("GIT_OPTIONAL_LOCKS", "0")
                put("LC_ALL", "C")
                index?.let { put("GIT_INDEX_FILE", it.path) }
                if (author) {
                    // Not the user's name or address: a memory commit says nothing about who made it.
                    for (who in listOf("AUTHOR", "COMMITTER")) {
                        put("GIT_${who}_NAME", "memory")
                        put("GIT_${who}_EMAIL", "memory@localhost")
                    }
                }
            }
            if (stdoutTo != null) builder.redirectOutput(stdoutTo)
            val process = try {
                builder.start()
            } catch (missing: java.io.IOException) {
                throw MemoryRefused("git could not be started: it is needed for memory kept as commits.")
            }
            var err = ""
            val errors = thread(isDaemon = true) { err = runCatching { process.errorStream.bufferedReader().readText() }.getOrDefault("") }
            val feeding = thread(isDaemon = true) { runCatching { process.outputStream.bufferedWriter().use { if (stdin != null) it.write(stdin) } } }
            val watchdog = thread(isDaemon = true) {
                runCatching {
                    if (!process.waitFor(TIMEOUT_MINUTES, TimeUnit.MINUTES)) {
                        process.descendants().forEach { it.destroyForcibly() }
                        process.destroyForcibly()
                    }
                }
            }
            val out = if (stdoutTo == null) process.inputStream.bufferedReader().readText() else ""
            val code = process.waitFor()
            errors.join()
            feeding.join()
            watchdog.join()
            return GitAnswer(code, out, err)
        }
    }
}
