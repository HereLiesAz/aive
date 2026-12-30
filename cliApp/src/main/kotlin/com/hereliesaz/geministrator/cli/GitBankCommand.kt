package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.CredentialTool
import com.hereliesaz.geministrator.memory.MemoryBankSeed
import com.hereliesaz.geministrator.memory.MemoryReach
import java.io.File
import java.io.InputStream
import java.io.PrintStream
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions

/** `aive memory git ...`: the banks of a project as sealed commits on an orphan branch (docs/architecture/MEMORY_GIT_BANKS.md). */
internal class GitBankCommand(
    private val seeds: BankSeeds = DeviceBankSeeds(),
    private val places: GitBankPlaces = GitBankPlaces(seeds),
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    private class Given(val words: List<String>, val single: Map<String, String>, val parents: List<String>, val on: Set<String>) {
        operator fun get(name: String): String? = single[name]
        fun need(name: String): String = single[name]?.takeIf(String::isNotBlank) ?: throw MemoryUsageError("$name is required")

        /** Refuses a word or an option this command does not take. */
        fun only(words: Int, vararg options: String) {
            this.words.getOrNull(words)?.let { throw MemoryUsageError("Unexpected '$it'") }
            val used = single.keys + on + if (parents.isEmpty()) emptySet() else setOf("--parent")
            (used - options.toSet() - setOf("--dir", "--state-dir")).firstOrNull()?.let { throw MemoryUsageError("$it does not belong to this command") }
        }
    }

    private fun parse(args: List<String>): Given {
        val words = mutableListOf<String>()
        val single = HashMap<String, String>()
        val parents = mutableListOf<String>()
        val on = HashSet<String>()
        var i = 0
        while (i < args.size) {
            val arg = args[i]
            when {
                arg in FLAGS -> on += arg
                arg in VALUED -> {
                    val value = args.getOrNull(i + 1)?.takeUnless { it in VALUED + FLAGS } ?: throw MemoryUsageError("$arg needs a value")
                    if (arg == "--parent") parents += value
                    else if (single.put(arg, value) != null) throw MemoryUsageError("$arg was given twice")
                    i++
                }
                arg.startsWith("--") -> throw MemoryUsageError("Unknown option '$arg'")
                else -> words += arg
            }
            i++
        }
        return Given(words, single, parents, on)
    }

    suspend fun run(args: List<String>, stdin: InputStream, out: PrintStream, err: PrintStream): Int {
        if (args.isEmpty() || args.first() in setOf("--help", "-h", "help")) {
            out.println(USAGE)
            return if (args.isEmpty()) MemoryExit.USAGE else MemoryExit.OK
        }
        val given = parse(args.drop(1))
        val folder = File(given["--dir"] ?: ".")
        fun store() = places.of(folder, given["--state-dir"]?.let(::File))
        return when (args.first()) {
            "bank" -> bank(given, store(), stdin, out, err)
            "cues" -> cues(given, store(), stdin, out)
            "sync" -> { given.only(0); sync(store(), out, err) }
            "status" -> { given.only(0); status(store(), out) }
            "open" -> {
                given.only(0)
                val opened = store()
                val settled = opened.exclusively { opened.settle(consolidate = false) }
                settled?.notes?.forEach { err.println(it) }
                out.println(opened.banksDir.path)
                MemoryExit.OK
            }
            "seal" -> seal(given, store(), out, err)
            "remote" -> remote(given, store(), out, err)
            "reach" -> reach(given, store(), out)
            "neighbour" -> neighbour(given, store(), out, err)
            "workflow" -> workflow(given, store(), out, err)
            "key" -> key(given, folder, stdin, out)
            else -> throw MemoryUsageError("Unknown memory git command '${args.first()}'")
        }
    }

    // ---- banking and reading ------------------------------------------------------------------------

    private suspend fun bank(given: Given, store: GitBankStore, stdin: InputStream, out: PrintStream, err: PrintStream): Int {
        given.only(0, "--run", "--parent", "--session", "--prompt", "--closed-at")
        val run = given.need("--run")
        val closedAt = given["--closed-at"]?.let { it.toLongOrNull() ?: throw MemoryUsageError("--closed-at is epoch milliseconds") }
        val chat = ChatLines.parse(stdin.readBytes().toString(Charsets.UTF_8), shard = 1)
        val prompt = given["--prompt"] ?: chat.prompt
            ?: throw MemoryInputError("No user prompt: add a {\"kind\":\"UserPrompt\",...} line or pass --prompt")
        val finished = FinishedChat(
            run = run,
            parents = given.parents,
            session = given["--session"] ?: run,
            sequence = 0,
            prompt = prompt,
            parts = if (given["--prompt"] == null) chat.partsWithoutPrompt else chat.allParts,
            closedAt = closedAt ?: nowMillis(),
        )
        val added = store.exclusively { store.archive(finished) }
        if (added != true) {
            out.println("Run $run already holds session ${finished.session}; nothing was changed.")
            return MemoryExit.ALREADY_BANKED
        }
        return sync(store, out, err)
    }

    private suspend fun cues(given: Given, store: GitBankStore, stdin: InputStream, out: PrintStream): Int {
        given.only(0, "--run", "--parent", "--attention")
        val attention = given["--attention"]?.let { it.toFloatOrNull()?.takeIf { v -> v in 0f..1f } ?: throw MemoryUsageError("--attention is a number from 0 to 1") }
        cuesFor(places, store, given.need("--run"), given.parents, stdin.readBytes().toString(Charsets.UTF_8), attention, nowMillis)?.let { out.println(it) }
        return MemoryExit.OK
    }

    // ---- git ------------------------------------------------------------------------------------------

    private suspend fun sync(store: GitBankStore, out: PrintStream, err: PrintStream): Int {
        val settled = syncStore(places, store) ?: return MemoryExit.OK
        settled.notes.forEach { err.println(it) }
        out.println(settled.commit?.let { "Memory is at ${it.take(12)} on ${GitBankStore.BRANCH}." } ?: "There is no memory here yet.")
        return if ((settled.queued ?: 0) > 0) MemoryExit.WORK_LEFT else MemoryExit.OK
    }

    private suspend fun seal(given: Given, store: GitBankStore, out: PrintStream, err: PrintStream): Int {
        given.only(0, "--push", "--drained")
        val to = given["--push"]
        val drained = "--drained" in given.on
        store.exclusively {
            val settled = store.settle(consolidate = false, drained = drained)
            settled.notes.forEach { err.println(it) }
            if (to != null && settled.commit != null) say(store.push(checked(to), drained), out)
        }
        return MemoryExit.OK
    }

    private suspend fun remote(given: Given, store: GitBankStore, out: PrintStream, err: PrintStream): Int {
        given.only(0, "--use", "--off")
        val use = given["--use"]
        when {
            use != null && "--off" in given.on -> throw MemoryUsageError("--use and --off exclude each other")
            "--off" in given.on -> {
                store.exclusively { store.change { it.copy(remote = null) } }
                out.println("Memory stays on this device from now on. What was pushed before is still at the remote.")
            }
            use != null -> store.exclusively {
                val remote = checked(use)
                out.println(
                    "Sending the branch ${GitBankStore.BRANCH} to ${GitBankStore.redactAddress(store.addressOf(remote))}: every sealed bank and whole chat of this " +
                        "project, now and after each session. Whoever can read that repository sees how many chats there are, how large, when each was " +
                        "saved and which continues which. The words open only with your seed.",
                )
                val before = store.state.remote
                store.change { it.copy(remote = remote) }
                try {
                    val settled = store.settle(fetch = true)
                    settled.notes.forEach { err.println(it) }
                    if (settled.commit != null) say(store.push(remote), out) else out.println("There is no memory to send yet.")
                } catch (failure: MemoryRefused) {
                    store.change { it.copy(remote = before) }
                    throw failure
                }
            }
            else -> out.println(store.state.remote?.let { "Memory is pushed to ${GitBankStore.redactAddress(store.addressOf(it))}." } ?: "Memory stays on this device; nothing is pushed.")
        }
        return MemoryExit.OK
    }

    private fun say(sent: Sent, out: PrintStream) = out.println("Pushed ${sent.files} file(s) to ${sent.address} (${sent.commit.take(12)}).")

    private fun status(store: GitBankStore, out: PrintStream): Int {
        val state = store.state
        out.println("Project     ${store.project}")
        out.println("Branch      ${GitBankStore.BRANCH} at ${state.cursor?.take(12) ?: "nothing yet"}")
        out.println("Worktree    ${store.worktree.path}")
        out.println("Banks       ${state.entries.keys.count { it.startsWith("banks/") }} in ${store.banksDir.path}")
        out.println("Chats       ${state.entries.keys.count { it.startsWith("chats/") && it.endsWith(".jsonl.sealed") }}, ${state.unbanked.size} still to bank")
        out.println("Pushed to   ${state.remote?.let { GitBankStore.redactAddress(store.addressOf(it)) } ?: "nowhere; this device only"}")
        out.println("Drained by  ${if (store.workflowConsolidates()) "the workflow" else "this device"}")
        out.println("Reach       ${spoken(store.reach())}")
        state.neighbours.forEach { out.println("Neighbour   ${GitBankStore.redactAddress(it)}") }
        return MemoryExit.OK
    }

    private fun spoken(reach: MemoryReach) = "${reach.back ?: "all"} generation(s) back, ${reach.forward ?: "all"} forward"

    private suspend fun reach(given: Given, store: GitBankStore, out: PrintStream): Int {
        given.only(0, "--back", "--forward")
        fun generations(name: String, now: Int?): Int? = when (val text = given[name]) {
            null -> now
            "all" -> null
            else -> text.toIntOrNull()?.takeIf { it >= 0 } ?: throw MemoryUsageError("$name is a number of generations, 0 or more, or all")
        }
        val wanted = MemoryReach(generations("--back", store.state.back), generations("--forward", store.state.forward))
        if (wanted != store.reach()) store.exclusively { store.change { it.copy(back = wanted.back, forward = wanted.forward) } }
        out.println("Recall reaches ${spoken(wanted)}. Nothing beyond that is removed.")
        return MemoryExit.OK
    }

    private suspend fun neighbour(given: Given, store: GitBankStore, out: PrintStream, err: PrintStream): Int {
        val action = given.words.firstOrNull() ?: "list"
        given.only(if (action == "list") 1 else 2)
        if (action != "list") {
            val named = given.words.getOrNull(1) ?: throw MemoryUsageError("neighbour $action needs a repository: a folder or an address")
            val folder = File(named)
            val address = if (folder.isDirectory) folder.canonicalPath else checked(named)
            when (action) {
                "add" -> {
                    store.exclusively { store.change { it.copy(neighbours = (it.neighbours + address).distinct()) } }
                    refreshNeighbours(places, store).forEach { err.println(it) }
                    out.println("Recall here also searches the memory of ${GitBankStore.redactAddress(address)}.")
                }
                "remove" -> {
                    if (address !in store.state.neighbours) throw MemoryRefused("${GitBankStore.redactAddress(address)} is not a neighbour.")
                    store.exclusively { store.change { it.copy(neighbours = it.neighbours - address) } }
                    out.println("Recall here no longer searches ${GitBankStore.redactAddress(address)}. Its memory is untouched.")
                }
                else -> throw MemoryUsageError("neighbour add, remove or list")
            }
        } else store.state.neighbours.forEach { out.println(GitBankStore.redactAddress(it)) }
        return MemoryExit.OK
    }

    private suspend fun workflow(given: Given, store: GitBankStore, out: PrintStream, err: PrintStream): Int {
        given.only(0, "--install")
        val template = File(given.need("--install"))
        if (!template.isFile) throw MemoryRefused("No such workflow file: $template")
        val settled = store.exclusively {
            store.putText(GitBankStore.WORKFLOW, template.readText())
            store.settle(consolidate = false)
        }
        settled?.notes?.forEach { err.println(it) }
        out.println(
            "The workflow is on the memory branch at ${GitBankStore.WORKFLOW}; your code branches are unchanged. It runs once the branch is pushed " +
                "(aive memory git remote --use <name>, or aive memory git sync) and the repository has the secret ${DeviceBankSeeds.VARIABLE} " +
                "(aive memory git key secret). From then on it consolidates, not this device.",
        )
        return MemoryExit.OK
    }

    // ---- the seed ---------------------------------------------------------------------------------------

    private suspend fun key(given: Given, folder: File, stdin: InputStream, out: PrintStream): Int {
        when (given.words.firstOrNull() ?: "status") {
            "status" -> {
                given.only(1)
                out.println(if (seeds.current() == null) "This device has no memory seed yet; the first session makes one." else "This device has a memory seed.")
            }
            "import" -> {
                given.only(1)
                val console = if (stdin === System.`in`) System.console() else null
                val typed = console?.readPassword("Memory seed (not shown): ")?.concatToString() ?: stdin.readBytes().toString(Charsets.UTF_8)
                val seed = MemoryBankSeed.parse(typed) ?: throw MemoryInputError("That is not a memory seed. A seed is made by aive, never chosen.")
                val resealed = bringIn(seed)
                out.println("This device now uses that memory seed." + if (resealed > 0) " The memory of $resealed project(s) was sealed again with it." else "")
            }
            "save" -> {
                given.only(1, "--file")
                val file = File(given.need("--file")).absoluteFile
                val parent = file.parentFile?.takeIf { it.isDirectory } ?: throw MemoryRefused("No such folder: ${file.parent}")
                if (BankGit.execute(listOf("rev-parse", "--git-dir"), parent).ok) throw MemoryRefused("$parent is in a git repository; the seed must never be committed. Choose another folder.")
                val seed = seeds.current() ?: throw MemoryRefused("This device has no memory seed yet.")
                val path = file.toPath()
                try {
                    val posix = "posix" in path.fileSystem.supportedFileAttributeViews()
                    if (posix) Files.createFile(path, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))) else Files.createFile(path)
                } catch (exists: FileAlreadyExistsException) {
                    throw MemoryRefused("$file already exists; nothing was written.")
                }
                Files.write(path, (seed.secretText() + "\n").toByteArray(Charsets.UTF_8), StandardOpenOption.WRITE)
                out.println("The memory seed is in $file. Anyone with that file can read your memory: keep it somewhere safe, then remove it from here.")
            }
            "secret" -> {
                given.only(1)
                val store = places.of(folder, given["--state-dir"]?.let(::File))
                val address = store.addressOf(store.state.remote ?: "origin")
                val repository = GitBankPlaces.identityOfAddress(address)?.takeIf { it.startsWith("github:") }?.removePrefix("github:")
                    ?: throw MemoryRefused("The memory remote is not a GitHub repository. Save the seed to a file (key save) and add it to your host's secrets as ${DeviceBankSeeds.VARIABLE}.")
                val seed = seeds.current() ?: throw MemoryRefused("This device has no memory seed yet.")
                out.println(
                    "Saving the memory seed as the secret ${DeviceBankSeeds.VARIABLE} of github.com/$repository. Whoever can change a workflow there can use it to read " +
                        "this memory, and any other memory sealed with this device's seed.",
                )
                val done = CredentialTool.run(listOf("gh", "secret", "set", DeviceBankSeeds.VARIABLE, "--repo", "github.com/$repository"), stdin = seed.secretText(), timeoutSeconds = 60)
                if (done == null || !done.ok) throw MemoryRefused("The secret was not saved: the gh command is missing, not signed in, or was refused.")
                out.println("Saved.")
            }
            else -> throw MemoryUsageError("key status, import, save or secret")
        }
        return MemoryExit.OK
    }

    /** Brings [seed] in, and seals what this device already saved under its present one again. All of it is made ready before anything changes. */
    private suspend fun bringIn(seed: MemoryBankSeed): Int {
        val present = listOfNotNull(seeds.current(), seeds.previous())
        val steps = mutableListOf<() -> Unit>()
        suspend fun holding(stores: List<GitBankStore>) {
            val store = stores.firstOrNull()
            if (store == null) {
                seeds.keep(seed)
                steps.forEach { it() }
                return
            }
            store.exclusively {
                store.resealed(present, seed)?.let { steps.add(it) }
                holding(stores.drop(1))
            }
        }
        holding(places.all())
        return steps.size
    }

    companion object {
        private val VALUED = setOf(
            "--dir", "--state-dir", "--run", "--parent", "--session", "--prompt", "--closed-at", "--attention", "--use", "--back", "--forward",
            "--push", "--install", "--file",
        )
        private val FLAGS = setOf("--off", "--drained")

        /** A remote's name or address the user gave: never an option, and never one with a password in it, as it would be kept in plain text. */
        private fun checked(remote: String): String {
            if (remote.isBlank() || remote.startsWith("-")) throw MemoryUsageError("'$remote' is not a remote")
            if (GitBankStore.redactAddress(remote).length < remote.length && Regex("""://[^/@]*:[^/@]*@""").containsMatchIn(remote)) {
                throw MemoryRefused("The address holds a password. Use git's credential helper and an address without one.")
            }
            return remote
        }

        /** Settles [store], pushes when the user chose a remote, and brings the copies of its neighbours up to date. Null when another command is doing it. */
        suspend fun syncStore(places: GitBankPlaces, store: GitBankStore, wait: Boolean = true): Settled? {
            val settled = store.exclusively(wait) {
                val done = store.settle()
                val remote = store.state.remote
                if (remote == null || done.commit == null) done else try {
                    store.push(remote)
                    done
                } catch (kept: MemoryRefused) {
                    Settled(done.commit, done.queued, done.notes + kept.message.orEmpty())
                }
            } ?: return null
            return Settled(settled.commit, settled.queued, settled.notes + refreshNeighbours(places, store))
        }

        /** Reads what each neighbour of [store] has beyond this device's copy. A neighbour that does not answer is a note; its copy stays. */
        suspend fun refreshNeighbours(places: GitBankPlaces, store: GitBankStore): List<String> = places.neighbours(store).flatMap { (address, copy) ->
            val notes = try {
                copy.exclusively(wait = false) { copy.settle(fetch = true).notes }.orEmpty()
            } catch (refused: MemoryRefused) {
                listOf(refused.message.orEmpty())
            }
            notes.map { "Neighbour ${GitBankStore.redactAddress(address)}: $it" }
        }

        /** The cue cloud for [text] in [run], from this project's banks and its neighbours', within the user's reach. Read-only; null when nothing surfaces. */
        suspend fun cuesFor(
            places: GitBankPlaces, store: GitBankStore, run: String, parents: List<String>, text: String, attention: Float?, nowMillis: () -> Long,
        ): String? {
            val neighbours = places.neighbours(store).map { it.second.banksDir }
            val view = RecallView(run, parents, store.project, store.reach(), neighbours)
            return HeadlessMemoryEngine(store.banksDir, readOnly = true, nowEpochMillis = nowMillis, view = view).use { engine ->
                engine.cues(run, parents, store.project, text, attention, store.repository)
            }
        }

        const val USAGE: String = """aive memory git <command> [--dir <project folder>] [--state-dir <dir>]
The memory of a project, encrypted, as commits on the branch aive-banks. That branch shares no history with the code and has its own
worktree outside the project. Nothing leaves this device until you choose a remote.
  bank --run <id> [--parent <id> ...] [--session <id>] [--prompt <text>] [--closed-at <epoch-ms>]   bank a finished chat (JSON lines on stdin)
  cues --run <id> [--parent <id> ...] [--attention <0..1>]   the cue cloud for the text on stdin, read-only
  sync                              bank what waits, take in what is new, commit, and push if you chose a remote
  status                            where the memory is, what it holds and where it is pushed
  remote [--use <name or address> | --off]   push to a remote from now on (says what and where), or stop
  reach [--back <n|all>] [--forward <n|all>]   how many generations of a run recall reaches; removes nothing
  neighbour [list | add <repository> | remove <repository>]   also search another repository's memory
  key [status | import | save --file <new file> | secret]   the seed; import reads it from stdin, secret saves it as a GitHub secret
  workflow --install <file>         put the plugin's workflow on the memory branch, to consolidate there
  open                              open the banks and print their directory (for the workflow)
  seal [--push <remote>] [--drained]   seal and commit what changed in that directory"""
    }
}
