package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.domain.RepositorySource
import com.hereliesaz.geministrator.memory.memoryRepositoryKey
import java.io.File
import java.security.MessageDigest

/**
 * Finds the memory store of a project folder. Every checkout and worktree of one repository shares one store; a folder with no repository
 * gets a bare local one of its own in the store's folder, and nothing is created in the user's folder.
 */
internal class GitBankPlaces(
    private val seeds: BankSeeds,
    val root: File = File(System.getProperty("user.home"), ".aive/memory-git"),
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    /** The store of the project in [folder]; [stateDir] puts it somewhere else (the workflow's runner does). */
    fun of(folder: File, stateDir: File? = null): GitBankStore {
        val project = folder.canonicalFile
        if (!project.isDirectory) throw MemoryRefused("No such project folder: $folder")
        val own = stateDir?.absoluteFile ?: File(root, short(project.path))
        // A project that began with no repository keeps the one it was given, also when it becomes a repository later.
        val given = File(own, LOCAL_REPOSITORY)
        if (given.isDirectory) return open(own, given, "local:${project.path}")
        val common = BankGit.execute(listOf("rev-parse", "--path-format=absolute", "--git-common-dir"), project)
        if (common.ok) {
            val gitDir = File(common.out.trim()).canonicalFile
            return open(stateDir?.absoluteFile ?: File(root, short(gitDir.path)), gitDir, identityOf(gitDir, project))
        }
        own.mkdirs()
        val made = BankGit.execute(listOf("init", "-q", "--bare", given.path), own)
        if (!made.ok) throw MemoryRefused("A local repository for memory could not be made: ${made.err.trim().take(300)}")
        return open(own, given, "local:${project.path}")
    }

    /** Every store of this device whose repository is still there. */
    fun all(): List<GitBankStore> = root.listFiles { f -> File(f, WHERE).isFile }.orEmpty().sortedBy { it.name }.mapNotNull { dir ->
        val lines = File(dir, WHERE).readLines()
        val gitDir = lines.getOrNull(0)?.let(::File)?.takeIf { it.isDirectory } ?: return@mapNotNull null
        GitBankStore(dir, gitDir, seeds, lines.getOrNull(1) ?: return@mapNotNull null, nowMillis = nowMillis)
    }

    /** This device's own copies of the neighbours of [store], in the order they were added; a bank is in one of them at most. */
    fun neighbours(store: GitBankStore): List<Pair<String, GitBankStore>> {
        val before = mutableListOf(store.banksDir)
        return store.state.neighbours.map { address ->
            val dir = File(store.dir, "neighbours/${short(address)}")
            val repository = File(dir, LOCAL_REPOSITORY)
            if (!repository.isDirectory) {
                dir.mkdirs()
                val made = BankGit.execute(listOf("init", "-q", "--bare", repository.path), dir)
                if (!made.ok) throw MemoryRefused("A local copy of a neighbour could not be made: ${made.err.trim().take(300)}")
            }
            val copy = GitBankStore(dir, repository, seeds, address, mirror = true, alsoHeldIn = before.toList(), nowMillis = nowMillis)
            if (copy.state.remote != address) copy.change { it.copy(remote = address) }
            before += copy.banksDir
            address to copy
        }
    }

    private fun open(dir: File, gitDir: File, identity: String): GitBankStore {
        root.mkdirs()
        GitBankStore.ownerOnly(root)
        val store = GitBankStore(dir, gitDir, seeds, identity, nowMillis = nowMillis)
        val where = File(dir, WHERE)
        val text = "${gitDir.path}\n$identity\n"
        if (!where.isFile || where.readText() != text) where.writeText(text)
        return store
    }

    private fun identityOf(gitDir: File, project: File): String {
        val origin = BankGit.execute(listOf("--git-dir=${gitDir.path}", "config", "--get", "remote.origin.url"), project)
        return origin.out.trim().takeIf { origin.ok && it.isNotEmpty() }?.let(::identityOfAddress) ?: "local:${gitDir.path}"
    }

    companion object {
        private const val LOCAL_REPOSITORY = "repo.git"
        private const val WHERE = "repository"
        private val REMOTE = Regex("""^(?:https?://|ssh://|git://)?(?:[^@/\s]+@)?([A-Za-z0-9.-]+)(?::\d+)?[/:](.+?)(?:\.git)?/?$""")

        /** The same key the app gives a repository ([memoryRepositoryKey]) for GitHub and GitLab; `git:host/path` for another host; null for a path. */
        fun identityOfAddress(address: String): String? {
            if (address.startsWith("/") || address.startsWith(".") || address.startsWith("file:") || address.getOrNull(1) == ':') return null
            val match = REMOTE.matchEntire(address) ?: return null
            val host = match.groupValues[1].lowercase()
            val path = match.groupValues[2].trim('/')
            val source = when (host) {
                "github.com" -> RepositorySource.GitHub
                "gitlab.com" -> RepositorySource.GitLab
                else -> return "git:$host/$path"
            }
            return memoryRepositoryKey(RepositoryRef(owner = path.substringBeforeLast('/', ""), name = path.substringAfterLast('/'), source = source))
        }

        private fun short(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).take(12).joinToString("") { "%02x".format(it) }
    }
}
