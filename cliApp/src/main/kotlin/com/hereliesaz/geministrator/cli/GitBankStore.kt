package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.memory.MemoryBankSealer
import com.hereliesaz.geministrator.memory.MemoryBankSeed
import com.hereliesaz.geministrator.memory.MemoryLineage
import com.hereliesaz.geministrator.memory.MemoryReach
import com.hereliesaz.geministrator.memory.MemorySessionPart
import com.hereliesaz.geministrator.memory.SettingsMemoryBankRegistry
import com.hereliesaz.geministrator.memory.memoryBankFileStem
import java.io.File
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.DigestInputStream
import java.security.MessageDigest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put

/** A chat to bank: one session of [run], or the next piece of it ([sequence]). [prompt] is not repeated in [parts]. */
internal class FinishedChat(
    val run: String,
    val parents: List<String>,
    val session: String,
    val sequence: Int,
    val prompt: String,
    val parts: List<MemorySessionPart>,
    val closedAt: Long,
    /** The host's own record of this chat, archived as it is beside the lines made from it. */
    val source: File? = null,
)

/** What [GitBankStore.settle] did. */
internal class Settled(val commit: String?, val queued: Int?, val notes: List<String>)

/** What a push sent: [files] sealed or plain-header files that the remote did not hold. */
internal class Sent(val address: String, val files: Int, val commit: String)

/**
 * The memory of one repository as an orphan branch of it, sealed (docs/architecture/MEMORY_GIT_BANKS.md).
 *
 * [dir] is this device's folder for it, outside the user's checkout: `banks/` (the plain bank directory `aive memory` works on),
 * `worktree/` (the branch's own linked worktree, sealed files only), `store.json` ([BankState]) and `neighbours/`. The branch is written
 * with git's plumbing and an index file of its own, so the user's working tree, index, HEAD and history are never touched.
 *
 * The branch's own commits are a line of whole trees: that line is the cursor a searcher follows. Each bank also has commits of its own,
 * holding that bank alone, whose parents are the bank's earlier commit and the commits of the banks its run continues: the run lineage,
 * and nothing else. A branch commit has the bank commits it brought in as further parents, so one push carries both.
 */
internal class GitBankStore(
    val dir: File,
    private val gitDir: File,
    private val seeds: BankSeeds,
    private val identity: String,
    /** A neighbour's memory: read into its own cache, never written. */
    private val mirror: Boolean = false,
    /** Bank directories that already hold some banks; those are not cached here again. */
    private val alsoHeldIn: List<File> = emptyList(),
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    val banksDir = File(dir, "banks")
    val worktree = File(dir, "worktree")
    private val stateFile = File(dir, "store.json")
    private val git = BankGit(gitDir, dir)
    private val notes = mutableListOf<String>()

    var state: BankState = BankState()
        private set

    private lateinit var sealer: MemoryBankSealer

    init {
        ownerOnly(dir.apply { mkdirs() })
        ownerOnly(banksDir.apply { mkdirs() })
        state = BankState.read(stateFile)
    }

    val repository: String get() = identity
    val project: String get() = state.project ?: identity

    fun change(update: (BankState) -> BankState) {
        state = update(state)
        state.write(stateFile)
    }

    /** Runs [block] as the one writer of this store, waiting for another to finish; null when [wait] is false and another is at work. */
    suspend fun <T : Any> exclusively(wait: Boolean = true, block: suspend () -> T): T? {
        val channel = FileChannel.open(File(dir, ".store.lock").toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE)
        try {
            val until = System.nanoTime() + LOCK_WAIT_NANOS
            var held = lockNow(channel)
            while (held == null) {
                if (!wait) return null
                if (System.nanoTime() > until) throw MemoryRefused("Another memory command has been at work on this repository for too long; try again.")
                Thread.sleep(200)
                held = lockNow(channel)
            }
            // Another process may have written since this one started.
            state = BankState.read(stateFile)
            // What a process that died was opening: plain text that must not lie about.
            dir.listFiles { f -> f.isFile && ((f.name.startsWith("part-") && f.name.endsWith(".tmp")) || f.name.endsWith(".next")) }.orEmpty().forEach { it.delete() }
            return block()
        } finally {
            // Closing the channel gives the lock back.
            channel.close()
        }
    }

    private fun lockNow(channel: FileChannel): FileLock? = try {
        channel.tryLock()
    } catch (sameProcess: OverlappingFileLockException) {
        null
    }

    // ---- the seed ---------------------------------------------------------------------------------

    /** Makes ready to seal and open. A seed is made here the first time, but never when a branch sealed with another one is in sight. */
    suspend fun unlock() {
        if (::sealer.isInitialized) return
        // A mirror is what the neighbour has now; this device's own line comes first here.
        val lines = if (mirror) listOf(ref(REMOTE_REF), state.cursor) else listOf(state.cursor, ref(BRANCH_REF), ref(REMOTE_REF))
        val cloned = if (state.entries.isEmpty() && !mirror) clonedBranches() else emptyList()
        val sealedWith = (lines.filterNotNull() + cloned).firstNotNullOfOrNull { fingerprintAt(it) }
        // No seed is made when a branch is there already: a new one would not open it.
        val seed = if (sealedWith == null && !mirror) seeds.currentOrNew() else seeds.current() ?: throw MemoryRefused(OTHER_SEED)
        val ours = MemoryBankSealer.of(seed)
        if (sealedWith != null && sealedWith != ours.fingerprint) throw MemoryRefused(OTHER_SEED)
        sealer = ours
    }

    /** Memory branches a clone brought along, seen before the user chose any remote. */
    private fun clonedBranches(): List<String> =
        git.run("for-each-ref", "--format=%(refname)", "refs/remotes/").out.lines().filter { it.endsWith("/$BRANCH") }.mapNotNull { ref(it) }

    private fun fingerprintAt(commit: String): String? {
        val header = git.run("cat-file", "blob", "$commit:$HEADER")
        if (!header.ok) return null
        val root = runCatching { Json.parseToJsonElement(header.out).jsonObject }.getOrNull()
        if (root?.get("format")?.jsonPrimitive?.contentOrNull != FORMAT) throw MemoryRefused("The branch $BRANCH is not a memory branch of this version.")
        return root?.get("seed")?.jsonPrimitive?.contentOrNull
    }

    // ---- banking ----------------------------------------------------------------------------------

    /** Archives [chat] sealed, whole, and marks it to be banked; the next [settle] banks and commits it. False when it is archived already. */
    suspend fun archive(chat: FinishedChat): Boolean {
        unlock()
        val folder = "chats/${sealer.opaqueName(chat.run)}/"
        val path = folder + sealer.opaqueName(chat.session) + LINES
        if (path in state.entries) return false
        val header = buildJsonObject {
            put("run", chat.run)
            put("parents", JsonArray(chat.parents.map(::JsonPrimitive)))
            put("project", project)
            put("repository", repository)
            put("session", chat.session)
            put("sequence", chat.sequence)
            put("prompt", chat.prompt)
            put("closedAt", chat.closedAt)
        }
        val added = linkedMapOf<String, String>()
        inScratch { plain ->
            plain.bufferedWriter().use { out ->
                out.appendLine(Json.encodeToString(JsonObject.serializer(), header))
                chat.parts.forEach { out.appendLine(ChatLines.encode(it)) }
            }
            added[path] = sealedObject(plain, path)
        }
        chat.source?.let { source ->
            val sourcePath = path.removeSuffix(LINES) + SOURCE
            added[sourcePath] = sealedObject(source, sourcePath)
        }
        change { it.copy(entries = it.entries + added, dirty = it.dirty + added.keys, unbanked = it.unbanked + path) }
        return true
    }

    private class ArchivedChat(val header: JsonObject, val lines: String)

    private suspend fun readChat(path: String): ArchivedChat = inScratch { plain ->
        openObject(state.entries.getValue(path), path, plain)
        val text = plain.readText()
        ArchivedChat(Json.parseToJsonElement(text.substringBefore('\n')).jsonObject, text.substringAfter('\n', ""))
    }

    /** Banks the archived chats their runs do not hold yet, and with [consolidate] drains the queue. The entries left in it, or null when not drained. */
    private suspend fun bankPending(consolidate: Boolean): Int? {
        // Banks with nothing left to do are not opened at all: two devices would otherwise answer each other's commits for ever.
        if (state.unbanked.isEmpty() && !(consolidate && state.undrained)) return null
        change { it.copy(undrained = true) }
        val left = HeadlessMemoryEngine(banksDir, nowEpochMillis = nowMillis).use { engine ->
            for (path in state.unbanked) {
                val chat = readChat(path)
                fun text(key: String) = chat.header.getValue(key).jsonPrimitive.content
                if (!engine.alreadyBanked(text("run"), text("session"))) {
                    engine.bank(
                        run = text("run"),
                        parents = chat.header.getValue("parents").jsonArray.map { it.jsonPrimitive.content },
                        project = project,
                        repository = text("repository"),
                        sessionId = text("session"),
                        userPrompt = text("prompt"),
                        parts = ChatLines.parse(chat.lines, shard = 1).allParts,
                        closedAtEpochMillis = chat.header.getValue("closedAt").jsonPrimitive.long,
                        sequence = chat.header.getValue("sequence").jsonPrimitive.int,
                    )
                }
            }
            if (consolidate) engine.drain().queuedAfter else null
        }
        change { it.copy(unbanked = emptyList(), undrained = left != 0) }
        return left
    }

    // ---- settling: local files, the branch and what others committed become one ---------------------

    /**
     * Brings the bank directory and the branch together: seals and commits what changed here, takes in what the branch (and with [fetch] the
     * chosen remote's) holds beyond the cursor, banks what is waiting, and moves the branch. [consolidate] null decides by itself: a branch
     * that a workflow consolidates is left to it.
     */
    suspend fun settle(fetch: Boolean = state.remote != null, consolidate: Boolean? = null, drained: Boolean = false): Settled {
        notes.clear()
        // Before the seed: a branch already on the remote says which one it was sealed with.
        if (fetch) state.remote?.let { fetchFrom(it) }
        unlock()
        var queued: Int? = null
        repeat(ATTEMPTS) {
            val before = ref(BRANCH_REF)
            foldLogs()
            noteLocalChanges()
            val others = listOfNotNull(before, if (fetch) ref(REMOTE_REF) else null)
            // What changed here is committed first only when there is something to join it to; otherwise one commit holds it all.
            if (!mirror && others.any { it != state.cursor }) commit(drained)
            others.forEach { join(it) }
            if (!mirror) {
                if (state.project == null) change { it.copy(project = identity) }
                queued = bankPending(consolidate ?: !workflowConsolidates()) ?: queued
                noteLocalChanges()
                commit(drained)
            }
            if (mirror || state.cursor == null || state.cursor == before || moveBranch(before)) {
                if (!mirror) refreshWorktree()
                return Settled(state.cursor, queued, notes.toList())
            }
        }
        throw MemoryRefused("The branch $BRANCH kept changing; try again.")
    }

    /** True when the branch carries a workflow and is pushed, so that consolidation happens there and not on this device. */
    fun workflowConsolidates(): Boolean = state.remote != null && WORKFLOW in state.entries

    /** A bank left open by a process that died has rows only in its write-ahead log: opening and closing it folds them into the file. */
    private suspend fun foldLogs() {
        val logged = banksDir.listFiles { f -> f.name.endsWith(".db-wal") && f.length() > 0 }.orEmpty().map { it.name.removeSuffix(".db-wal") }.toSet()
        if (logged.isEmpty()) return
        HeadlessMemoryEngine(banksDir, nowEpochMillis = nowMillis).use { engine ->
            engine.banks.known().filter { memoryBankFileStem(it) in logged }.forEach { engine.banks.store(it).revision() }
        }
    }

    private suspend fun runsKnown(): Set<String> = SettingsMemoryBankRegistry(FileSettings(indexFile, readOnly = true)).known()

    private val indexFile get() = File(banksDir, HeadlessMemoryEngine.INDEX_FILE)

    /** Seals every bank, and the index, that changed since it was last sealed or opened. */
    private suspend fun noteLocalChanges() {
        if (mirror || !indexFile.isFile) return
        val paths = linkedMapOf<File, String>()
        runsKnown().forEach { run -> paths[File(banksDir, memoryBankFileStem(run) + ".db")] = bankPath(sealer.opaqueName(run)) }
        paths[indexFile] = INDEX
        if (state.project != null && PROJECT !in state.entries) {
            inScratch { plain -> plain.writeText(project); take(PROJECT, sealedObject(plain, PROJECT)) }
        }
        for ((file, path) in paths) {
            if (!file.isFile) continue
            val was = state.held[file.name]
            if (was != null && was.size == file.length() && was.modified == file.lastModified()) continue
            val now = stamp(file)
            if (was?.hash != now.hash || path !in state.entries) take(path, sealedObject(file, path))
            change { it.copy(held = it.held + (file.name to now)) }
        }
    }

    private fun take(path: String, objectId: String) {
        change { it.copy(entries = it.entries + (path to objectId), dirty = it.dirty + path) }
    }

    /** Takes in what [theirs] holds beyond the cursor. Nothing here is ever removed because it is missing there. */
    private suspend fun join(theirs: String?) {
        val ours = state.cursor
        if (theirs == null || theirs == ours || theirs in state.joined) return
        if (ours != null && isAncestor(theirs, ours)) return
        if (state.joined.any { isAncestor(theirs, it) }) return
        val seedThere = fingerprintAt(theirs)
        if (seedThere != sealer.fingerprint) throw MemoryRefused(OTHER_SEED)
        val incoming = treeOf(theirs)
        // Ahead of us on the same line, or the first we see: it is taken as it is. Otherwise both sides grew, and they are joined.
        val ahead = mirror || ours == null || isAncestor(ours, theirs)
        val base = if (ahead) state.entries else mergeBase(checkNotNull(ours), theirs)?.let(::treeOf).orEmpty()
        val changed = incoming.filter { (path, blob) -> base[path] != blob && state.entries[path] != blob }

        changed[INDEX]?.let { blob ->
            if (ahead || !indexFile.isFile) {
                openInto(blob, INDEX, indexFile)
                change { it.copy(entries = it.entries + (INDEX to blob)) }
            } else inScratch { plain ->
                openObject(blob, INDEX, plain)
                val theirIndex = FileSettings(plain, readOnly = true)
                val ourIndex = FileSettings(indexFile, readOnly = false)
                MemoryLineage(ourIndex).absorb(MemoryLineage(theirIndex).log())
                val registry = SettingsMemoryBankRegistry(ourIndex)
                SettingsMemoryBankRegistry(theirIndex).known().forEach { registry.add(it) }
            }
        }
        changed[PROJECT]?.let { blob -> joinProject(blob, ahead) }

        val runs = if (indexFile.isFile) runsKnown().associateBy { sealer.opaqueName(it) } else emptyMap()
        val theirHeads = incoming[HEADS]?.let(::headsIn).orEmpty()
        val waiting = mutableListOf<String>()
        val added = linkedMapOf<String, String>()
        for ((path, blob) in changed) {
            if (path == INDEX || path == PROJECT || path == HEADS) continue
            added[path] = blob
            if (!path.startsWith("banks/")) continue
            val name = path.removePrefix("banks/").removeSuffix(SEALED_BANK)
            val run = runs[name]
            if (run == null) {
                notes += "A bank the index does not name was left sealed: $name"
                continue
            }
            val file = File(banksDir, memoryBankFileStem(run) + ".db")
            if (alsoHeldIn.any { File(it, file.name).isFile }) continue
            // Both sides wrote this bank. A bank file cannot be merged, but every chat is archived: theirs is taken, and what it lacks of our
            // chats is banked into it again. Our own version stays in the branch's history.
            val bothWrote = !ahead && state.entries[path].let { it != null && it != base[path] }
            openInto(blob, path, file)
            if (bothWrote) waiting += (state.entries.keys + incoming.keys).filter { it.startsWith("chats/$name/") && it.endsWith(LINES) }
        }
        var heads = state.heads
        var alsoFrom = state.alsoFrom
        for ((name, commit) in theirHeads) {
            val mine = heads[name]
            when {
                mine == commit || (mine != null && isAncestor(commit, mine)) -> Unit
                mine == null || isAncestor(mine, commit) -> heads = heads + (name to commit)
                else -> {
                    heads = heads + (name to commit)
                    alsoFrom = alsoFrom + (name to (alsoFrom[name].orEmpty() + mine).distinct())
                }
            }
        }
        change {
            it.copy(
                cursor = if (ahead) theirs else ours,
                joined = if (ahead) emptyList() else it.joined + theirs,
                entries = it.entries + added,
                heads = heads,
                alsoFrom = alsoFrom,
                unbanked = (it.unbanked + waiting).distinct(),
            )
        }
    }

    /** The project all of a branch's runs belong to. Two branches begun apart may have named two: one is kept, and it takes in the other. */
    private suspend fun joinProject(blob: String, ahead: Boolean) {
        val theirs = inScratch { plain -> openObject(blob, PROJECT, plain); plain.readText() }
        val ours = state.project
        if (ahead || ours == null || ours == theirs) {
            change { it.copy(project = theirs, entries = it.entries + (PROJECT to blob)) }
            return
        }
        val (kept, other) = listOf(ours, theirs).sorted()
        MemoryLineage(FileSettings(indexFile, readOnly = false)).expandProject(kept, other, by = "sync", reason = "the same memory branch", atEpochMillis = nowMillis())
        if (kept == theirs) change { it.copy(project = theirs, entries = it.entries + (PROJECT to blob)) }
    }

    // ---- commits ------------------------------------------------------------------------------------

    private suspend fun commit(drained: Boolean) {
        if (state.dirty.isEmpty() && state.joined.isEmpty()) return
        for ((path, text) in headerFiles()) if (path !in state.entries) take(path, textObject(text))
        val changed = state.dirty.filter { it.startsWith("banks/") || it.startsWith("chats/") }.map { it.split('/')[1].removeSuffix(SEALED_BANK) }.toSet()
        val lineage = MemoryLineage(FileSettings(indexFile, readOnly = true))
        val runs = if (indexFile.isFile) runsKnown().associateBy { sealer.opaqueName(it) } else emptyMap()
        var heads = state.heads
        var alsoFrom = state.alsoFrom
        val made = mutableListOf<String>()
        // A run after the runs it continues, so that their commits are there to be its parents.
        val depths = changed.associateWith { name -> runs[name]?.let { lineage.ancestorsOf(it).size } ?: 0 }
        for (name in changed.sortedBy { depths.getValue(it) }) {
            val run = runs[name]
            val own = state.entries.filterKeys { it == bankPath(name) || it.startsWith("chats/$name/") }
            val continued = if (run == null) emptyList() else lineage.parentsOf(run).mapNotNull { heads[sealer.opaqueName(it)] }
            val commit = commitTree(own, listOfNotNull(heads[name]) + alsoFrom[name].orEmpty() + continued, "bank $name")
            heads = heads + (name to commit)
            alsoFrom = alsoFrom - name
            made += commit
        }
        val entries = state.entries + (HEADS to textObject(heads.toSortedMap().entries.joinToString("") { "${it.key} ${it.value}\n" }))
        val message = "memory: ${made.size} bank(s)" + if (drained) "\n\n$DRAINED" else ""
        val commit = commitTree(entries, listOfNotNull(state.cursor) + state.joined + made, message)
        change { it.copy(cursor = commit, joined = emptyList(), entries = entries, dirty = emptySet(), heads = heads, alsoFrom = alsoFrom) }
    }

    private fun commitTree(entries: Map<String, String>, parents: List<String>, message: String): String {
        val index = File(dir, "tree.index").apply { delete() }
        git.need("update-index", "--add", "--index-info", index = index, stdin = entries.toSortedMap().entries.joinToString("") { "100644 ${it.value}\t${it.key}\n" })
        val tree = git.need("write-tree", index = index)
        index.delete()
        val from = parents.distinct().flatMap { listOf("-p", it) }
        return git.need("commit-tree", *from.toTypedArray(), "-F", "-", tree, stdin = message + "\n", author = true)
    }

    private fun headerFiles(): Map<String, String> = mapOf(
        HEADER to Json.encodeToString(JsonObject.serializer(), buildJsonObject { put("format", FORMAT); put("seed", sealer.fingerprint) }) + "\n",
        ".gitattributes" to "*.sealed -text -diff -merge -filter\n",
        "README.md" to README,
    )

    private fun moveBranch(from: String?): Boolean =
        git.run("update-ref", "--no-deref", BRANCH_REF, checkNotNull(state.cursor), from ?: "0".repeat(checkNotNull(state.cursor).length)).ok

    /** The branch's own worktree shows its latest commit. It is a view of sealed files that nothing reads back, so a failure is only a note. */
    private fun refreshWorktree() {
        val tip = state.cursor ?: return
        val linked = File(worktree, ".git").isFile && git.inWorktree(worktree, "rev-parse", "--verify", "-q", tip).ok
        val shown = if (linked) git.inWorktree(worktree, "checkout", "-q", "--force", "--detach", tip) else {
            worktree.deleteRecursively()
            git.run("worktree", "add", "-q", "--force", "--detach", worktree.path, tip)
        }
        if (!shown.ok) notes += "The memory worktree could not be brought up to date: ${shown.err.trim().take(200)}"
    }

    // ---- the remote -----------------------------------------------------------------------------------

    /** The address of [remote], a remote's name or an address, as git would use it. */
    fun addressOf(remote: String): String =
        git.run("remote", "get-url", "--push", "--", remote).takeIf { it.ok }?.out?.trim() ?: remote

    /** Fetches the memory branch of [from]. One that has none is not an error; one that cannot be reached is a note, and work goes on here. */
    fun fetchFrom(from: String): Boolean {
        val answer = git.run("fetch", "-q", "--no-tags", "--no-write-fetch-head", "--no-recurse-submodules", "--", from, "+$BRANCH_REF:$REMOTE_REF")
        if (!answer.ok && !answer.err.contains("couldn't find remote ref")) notes += "Could not fetch memory: ${redactAddress(answer.err.trim().take(300))}"
        return answer.ok
    }

    /** Pushes the branch to [remote], joining what others pushed meanwhile. Never forced. */
    suspend fun push(remote: String, drained: Boolean = false): Sent {
        repeat(ATTEMPTS) {
            val tip = state.cursor ?: throw MemoryRefused("There is no memory to push yet.")
            val there = ref(REMOTE_REF)?.let(::treeOf).orEmpty()
            val answer = git.run("push", "-q", "--recurse-submodules=no", "--no-follow-tags", "--", remote, "$tip:$BRANCH_REF", repositoryHooks = true)
            if (answer.ok) {
                git.run("update-ref", REMOTE_REF, tip)
                return Sent(redactAddress(addressOf(remote)), treeOf(tip).count { (path, blob) -> there[path] != blob }, tip)
            }
            val behind = answer.err.contains("[rejected]") || answer.err.contains("fetch first") || answer.err.contains("non-fast-forward") || answer.err.contains("cannot lock ref")
            if (!behind || !fetchFrom(remote)) throw MemoryRefused("The memory was saved here but not pushed: ${redactAddress(answer.err.trim().take(300))}")
            settle(fetch = true, consolidate = false, drained = drained)
        }
        throw MemoryRefused("The memory was saved here but not pushed: the remote branch kept changing. Try again.")
    }

    /** Puts [text] at [path] of the branch with the next commit. */
    suspend fun putText(path: String, text: String) {
        unlock()
        take(path, textObject(text))
    }

    // ---- another seed -----------------------------------------------------------------------------------

    /**
     * Seals everything again under [to], for a device whose memory was begun under another seed than the one now brought in. Nothing is
     * decided until the returned step runs. The old branch is kept under another name; its memory is all in the new one.
     */
    suspend fun resealed(from: List<MemoryBankSeed>, to: MemoryBankSeed): (() -> Unit)? {
        if (state.entries.isEmpty()) return null
        // What was never committed was sealed with the seed in use.
        val sealedWith = state.cursor?.let { fingerprintAt(it) } ?: from.firstOrNull()?.let { MemoryBankSealer.of(it).fingerprint } ?: throw MemoryRefused(OTHER_SEED)
        val new = MemoryBankSealer.of(to)
        if (sealedWith == new.fingerprint) return null
        if (state.remote != null) throw MemoryRefused("The memory of $identity is saved to ${redactAddress(state.remote.orEmpty())} under this device's present seed. Stop that first (remote --off).")
        val old = from.map { MemoryBankSealer.of(it) }.firstOrNull { it.fingerprint == sealedWith } ?: throw MemoryRefused(OTHER_SEED)
        sealer = old
        settle(fetch = false, consolidate = false)
        val entries = linkedMapOf<String, String>()
        for ((path, blob) in state.entries) {
            if (path == WORKFLOW) entries[path] = blob
            if (!path.startsWith("chats/")) continue
            sealer = old
            inScratch { plain ->
                openObject(blob, path, plain)
                val lines = path.substringBeforeLast('/') + "/" + path.substringAfterLast('/').substringBefore('.') + LINES
                val header = readChat(lines).header
                sealer = new
                val moved = "chats/${new.opaqueName(header.getValue("run").jsonPrimitive.content)}/" +
                    new.opaqueName(header.getValue("session").jsonPrimitive.content) + "." + path.substringAfterLast('/').substringAfter('.')
                entries[moved] = sealedObject(plain, moved)
            }
        }
        sealer = new
        val before = checkNotNull(state.cursor)
        val next = state.copy(
            cursor = null, joined = emptyList(), entries = entries, dirty = entries.keys.toSet(), held = emptyMap(), heads = emptyMap(),
            alsoFrom = emptyMap(), unbanked = entries.keys.filter { it.endsWith(LINES) },
        )
        return {
            git.need("update-ref", "refs/heads/$BRANCH-before-${before.take(12)}", before)
            change { next }
            git.need("update-ref", "-d", BRANCH_REF)
            git.run("update-ref", "-d", REMOTE_REF)
        }
    }

    // ---- objects ------------------------------------------------------------------------------------------

    private suspend fun sealedObject(plain: File, name: String): String = inScratch { sealed ->
        plain.inputStream().buffered().use { from -> sealed.outputStream().buffered().use { to -> sealer.seal(from, to, name) } }
        git.need("hash-object", "-w", "--no-filters", "--", sealed.path)
    }

    private fun textObject(text: String): String = git.need("hash-object", "-w", "--no-filters", "--stdin", stdin = text)

    private suspend fun openObject(blob: String, name: String, to: File) {
        inScratch { sealed ->
            val read = git.run("cat-file", "blob", blob, stdoutTo = sealed)
            if (!read.ok) throw MemoryRefused("git could not read $name: ${read.err.trim().take(300)}")
            sealed.inputStream().buffered().use { from -> to.outputStream().buffered().use { out -> sealer.open(from, out, name) } }
        }
    }

    /** Opens [blob] into [file] of the bank directory, whole or not at all, and notes what it holds. */
    private suspend fun openInto(blob: String, name: String, file: File) {
        val log = File(file.path + "-wal")
        if (log.isFile && log.length() > 0) throw MemoryRefused("The bank ${file.name} is in use; try again.")
        val next = File(dir, file.name + ".next")
        openObject(blob, name, next)
        ownerOnly(next)
        Files.move(next.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        val now = stamp(file)
        change { it.copy(held = it.held + (file.name to now)) }
    }

    private fun treeOf(commit: String): Map<String, String> {
        val listing = git.run("ls-tree", "-r", "-z", commit)
        if (!listing.ok) throw MemoryRefused("git could not read the memory branch: ${listing.err.trim().take(300)}")
        return listing.out.split('\u0000').filter { it.isNotEmpty() }.associate { entry ->
            entry.substringAfter('\t') to entry.substringBefore('\t').split(' ')[2]
        }
    }

    private fun headsIn(blob: String): Map<String, String> =
        git.need("cat-file", "blob", blob).lines().filter { ' ' in it }.associate { it.substringBefore(' ') to it.substringAfter(' ') }

    private fun ref(name: String): String? = git.run("rev-parse", "--verify", "-q", "$name^{commit}").takeIf { it.ok }?.out?.trim()

    private fun isAncestor(old: String, new: String): Boolean = git.run("merge-base", "--is-ancestor", old, new).ok

    private fun mergeBase(one: String, other: String): String? = git.run("merge-base", one, other).takeIf { it.ok }?.out?.lineSequence()?.firstOrNull { it.isNotBlank() }

    private fun stamp(file: File): HeldFile {
        val size = file.length()
        val modified = file.lastModified()
        val digest = MessageDigest.getInstance("SHA-256")
        DigestInputStream(file.inputStream().buffered(), digest).use { input ->
            val buffer = ByteArray(1 shl 16)
            while (input.read(buffer) >= 0) Unit
        }
        return HeldFile(digest.digest().joinToString("") { "%02x".format(it) }, size, modified)
    }

    private suspend fun <T> inScratch(block: suspend (File) -> T): T {
        val file = Files.createTempFile(dir.toPath(), "part-", ".tmp").toFile()
        try {
            return block(file)
        } finally {
            file.delete()
        }
    }

    private fun bankPath(name: String) = "banks/$name$SEALED_BANK"

    fun reach(): MemoryReach = MemoryReach(state.back, state.forward)

    companion object {
        const val BRANCH = "aive-banks"
        const val BRANCH_REF = "refs/heads/$BRANCH"
        private const val REMOTE_REF = "refs/aive/remote-banks"
        const val WORKFLOW = ".github/workflows/aive-banks.yml"

        /** The line a workflow's own commit carries; the workflow does not run for a commit that has it. */
        const val DRAINED = "[aive-banks drained]"
        private const val HEADER = "aive-banks.json"
        private const val FORMAT = "aive-banks-v1"
        private const val INDEX = "memory-index.json.sealed"
        private const val PROJECT = "project.sealed"
        private const val HEADS = "heads"
        private const val SEALED_BANK = ".db.sealed"
        private const val LINES = ".jsonl.sealed"
        private const val SOURCE = ".source.sealed"
        private const val ATTEMPTS = 5
        private const val LOCK_WAIT_NANOS = 20L * 60 * 1_000_000_000
        private const val OTHER_SEED =
            "The memory branch was sealed with a seed this device does not have. Bring that seed in: aive memory git key --import (it is read from standard input)."
        private const val README =
            "# Memory\n\nSealed memory banks and chats, written by `aive memory git`. This branch shares no history with the code. " +
                "Its files open only with the seed they were sealed with.\n"

        /** [text] with any name or password inside an address removed. */
        fun redactAddress(text: String): String = text.replace(Regex("""(?<=://)[^/\s@]+@"""), "")

        internal fun ownerOnly(file: File) {
            runCatching { Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString(if (file.isDirectory) "rwx------" else "rw-------")) }
        }
    }
}
