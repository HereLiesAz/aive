package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.commands.CommandGate
import java.io.File
import com.hereliesaz.geministrator.TerminalPassphrase
import com.hereliesaz.geministrator.DesktopControlApi
import com.hereliesaz.geministrator.mcp.McpConsentGate
import com.hereliesaz.geministrator.mcpbridge.ControlReply
import com.hereliesaz.geministrator.mcpbridge.ControlTransport
import com.hereliesaz.geministrator.mcpbridge.ControlUnreachable
import com.hereliesaz.geministrator.platform.LibraryTelemetry
import java.io.Console
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.runBlocking
import kotlin.system.exitProcess

/**
 * The Aive's headless entrypoint: either own an independent workflow runtime, or send ordinary
 * control commands to the running headless process. No desktop application ever needs to start.
 */
fun main(args: Array<String>) {
    LibraryTelemetry.switchOff()
    val exitCode = try {
        when (args.firstOrNull()) {
            "serve" -> if (args.size == 2 && args[1] in setOf("--help", "-h")) {
                println("aive serve: start the independent headless engine and authenticated loopback API\n" +
                    "  AIVE_COMPUTE=1 with AIVE_COMPUTE_RELAY_URL, AIVE_COMPUTE_POOL and AIVE_RELAY_TOKEN joins a compute pool (docs/CLI.md)\n" +
                    "  aive serve --owned [--look] is how aive-cli runs its own engine: it stops when its input closes")
                0
            } else {
                val owned = OwnedEngine.of(args.drop(1))
                runBlocking { serve(owned) }
            }
            "run" -> if (args.drop(1) == listOf("--help")) {
                println("aive run --objective <text> [--project <name>] [--repository <folder|address|owner/name>] | --hive <id> [--objective <text>] [--repository ...]")
                0
            } else runBlocking { runOnce(args.drop(1)) }
            // The memory layer on a directory of bank files: this process only, no control API (docs/architecture/HEADLESS_MEMORY_ENGINE.md).
            "memory" -> MemoryCommand.run(args.drop(1), System.`in`, System.out, System.err)
            "desk" -> runDesk(args.drop(1))
            // The same tasks done separately, with one model deciding, and together (docs/Collective-Evaluation.md). No engine is opened.
            "eval" -> EvalCommand(HeadlessCredentials.providers(System.getenv())).run(args.drop(1), System.out)
            "resume" -> {
                require(args.size == 1) { "Usage: aive resume" }
                runBlocking { resume() }
            }
            // The keeper's secrets: names, grants and values, at this terminal only (docs/CLI.md, "Secrets").
            "secrets" -> SecretsCommand(interactiveConsole()?.let(::ConsoleSecretsTerminal)).run(args.drop(1), System.out, System.err)
            // The pairing of the relay host: the code is shown at this terminal only (docs/Remote-API.md).
            "remote" -> RemoteCommand(atTerminal = interactiveConsole() != null).run(args.drop(1), System.out)
            "agents", "sources" -> {
                // Local-only management runs in this process, never through the control API; the read-only listings fall through.
                val terminal = interactiveConsole()?.let { console -> LocalTerminal { prompt -> console.readLine("%s", prompt) } }
                LocalManagement(terminal).run(args.asList(), System.out, System.err)
                    ?: AiveCli(HeadlessConnection.transport()).run(args.asList(), System.out, System.err)
            }
            else -> {
                // Help works even when no service is listening.
                val help = args.isEmpty() || args.first() in setOf("--help", "-h", "help")
                if (help) {
                    println("Engine commands (handled here, not by the control API):\n  aive serve               Start the daemon and local keeper console\n" +
                        "  aive desk [--once]       The keeper desk: answer what hosts asked of the running daemon\n" +
                        "  aive run --objective ...  Plan and run in this terminal\n" +
                        "  aive run --hive <id>      Run a saved hive in this terminal\n" +
                        "  aive resume              Resume an interrupted run in this terminal\n" +
                        "  aive secrets list|keep|allow|deny|remove  Passwords and keys your agents may use by name\n" +
                        "  aive remote code|pair-again|off  The pairing of your app with this engine, through the relay\n" +
                        "  aive memory bank|cues|drain  The memory layer on a bank directory (aive memory --help)\n" +
                        "  aive memory git ...  The same banks as encrypted commits of a project (aive memory git --help)\n" +
                        "  aive eval                Compare models working separately and together, at equal budgets (aive eval --help)\n" +
                        "Control commands follow; this is one help listing, printed once.\n")
                }
                val transport = if (help) {
                    ControlTransport { _, _, _ -> throw ControlUnreachable("Headless engine not started") }
                } else HeadlessConnection.transport()
                AiveCli(transport).run(args.asList(), System.out, System.err)
            }
        }
    } catch (failure: IllegalArgumentException) {
        System.err.println("aive: ${failure.message}")
        2
    } catch (failure: ControlUnreachable) {
        System.err.println("aive: ${failure.message}")
        3
    } catch (failure: IllegalStateException) {
        System.err.println("aive: ${failure.message}")
        1
    } catch (failure: Exception) {
        // No provider response or secret is emitted by the process-level exception handler.
        System.err.println("aive: headless runtime failed (${failure.javaClass.simpleName})")
        3
    }
    exitProcess(exitCode)
}

/**
 * `aive desk`: the screen for the headless engine (docs/MCP.md, "A desk for the headless engine"). It needs the engine running and this
 * user's two credential files; `--once` prints what waits and leaves (it does not count as a desk being there).
 */
private fun runDesk(args: List<String>): Int {
    if (args == listOf("--help") || args == listOf("-h")) {
        println("aive desk [--once]: show what waits for you in the running 'aive serve' and answer it with single keys (a allow, d decline, r remove, q quit)\n" +
            "aive desk --set-passphrase: set the terminal passphrase the desk asks for")
        return 0
    }
    require(args.isEmpty() || args == listOf("--once") || args == listOf("--set-passphrase")) { "Usage: aive desk [--once | --set-passphrase]" }
    if (args == listOf("--set-passphrase")) return setDeskPassphrase()
    require(args.isNotEmpty() || interactiveConsole() != null || System.getenv("AIVE_DESK_ALLOW_PIPE") == "1") {
        "The desk needs a terminal. Without one, 'aive desk --once' reads the passphrase from the first line of input and prints what waits."
    }
    val client = try {
        DeskClient(DeskConnection.transport(::typedPassphrase))
    } catch (refused: ControlUnreachable) {
        println("aive desk: ${refused.message}")
        return 1
    }
    if (args == listOf("--once")) {
        return try {
            println(DeskRender.render(DeskState(view = client.peek())))
            0
        } catch (refused: DeskRefused) {
            println("aive desk: ${refused.message}")
            1
        }
    }
    val terminal = DeskTerminal()
    val raw = terminal.enterRaw()
    val keys = DeskLoop.queue()
    Thread({ terminal.pump(keys, raw) }, "aive-desk-keys").apply { isDaemon = true }.start()
    return try {
        DeskLoop(client, keys, System.out, width = { System.getenv("COLUMNS")?.toIntOrNull() ?: 80 }).run()
    } finally {
        terminal.restore()
    }
}

/** Typed hidden at a terminal; where there is none, the first line of the input. */
private fun typedPassphrase(): String {
    interactiveConsole()?.let { console -> return console.readPassword("Terminal passphrase: ")?.concatToString().orEmpty() }
    // No console also when only the output is redirected: the typing is still at a terminal then, and must not show.
    val terminal = DeskTerminal()
    val hidden = terminal.hideTyping()
    if (hidden) System.err.print("Terminal passphrase: ")
    try {
        // One byte at a time: what follows the line is the desk's keys, and a buffered read would swallow them.
        val line = java.io.ByteArrayOutputStream()
        while (true) {
            val next = System.`in`.read()
            if (next < 0 || next == '\n'.code) break
            line.write(next)
        }
        return line.toString(Charsets.UTF_8).trimEnd('\r')
    } finally {
        if (hidden) {
            terminal.restore()
            System.err.println()
        }
    }
}

private fun setDeskPassphrase(): Int {
    val console = requireNotNull(interactiveConsole()) { "Setting the passphrase needs a terminal." }
    val typed = console.readPassword("New terminal passphrase (not shown, at least 8 characters): ")?.concatToString().orEmpty()
    val file = File(File(HeadlessEngine.defaultDirectory(), "control"), DesktopControlApi.DESK_CHECK_FILE)
    require(TerminalPassphrase(file).set(typed)) { "The passphrase needs at least ${TerminalPassphrase.MIN_LENGTH} characters." }
    println("Set. 'aive desk' and 'aive-cli' ask for it.")
    return 0
}

private fun keeperConsole(): KeeperConsole? =
    interactiveConsole()?.let { terminal -> KeeperConsole { prompt -> synchronized(terminal) { terminal.readLine("%s", prompt) } } }

/** Asks at the terminal, where there is one, whether an agent may have a secret. */
private fun terminalConsent(console: KeeperConsole?): McpConsentGate =
    console?.let { TerminalConsentGate(it, System.out) } ?: McpConsentGate.DenyUnasked

/** Asks at the terminal, where there is one, whether an agent's command may run. */
private fun terminalCommands(console: KeeperConsole?): CommandGate? = console?.let { TerminalCommandGate(it, System.out) }

private suspend fun runOnce(args: List<String>): Int {
    val options = HeadlessRunArguments.parse(args)
    if (options.hiveId == null && keeperConsole() == null) {
        throw IllegalStateException("Planning a new workflow requires a local interactive keeper terminal")
    }
    val console = keeperConsole()
    HeadlessEngine.open(consent = terminalConsent(console), commands = terminalCommands(console), appStart = true).use { engine ->
        val runner = HeadlessForeground(engine, console, System.out)
        runner.launch(options)
        return runner.follow()
    }
}

private suspend fun resume(): Int {
    val console = keeperConsole()
    return HeadlessEngine.open(consent = terminalConsent(console), commands = terminalCommands(console), appStart = true).use { engine ->
        HeadlessForeground(engine, console, System.out).follow()
    }
}

private suspend fun serve(
    owner: OwnedEngine?,
    // What an MCP server's call asks is answered down aive-cli's line; anywhere else it is refused.
    questions: OwnedConsent? = owner?.takeUnless { it.lookOnly }?.let { OwnedConsent() },
): Int = HeadlessEngine.open(
    poolSettings = if (owner?.lookOnly == true) null else HeadlessPoolSettings.fromEnvironment(System.getenv()),
    consent = questions ?: McpConsentGate.DenyUnasked,
    commands = questions,
    appStart = true,
    lookOnly = owner?.lookOnly == true,
    storedPool = owner?.lookOnly != true,
).use { engine ->
    HeadlessControlServer.start(engine).use { server ->
        // Only answering questions: nothing is scheduled, and no door is opened to anyone else.
        if (owner != null && owner.lookOnly) {
            owner.ready(server.address)
            owner.follow()
            return@use
        }
        val outside = java.util.concurrent.CopyOnWriteArrayList<AutoCloseable>()
        // Ctrl-C and SIGTERM end the JVM without unwinding these `use` blocks: the same close runs from a shutdown hook.
        val hook = Thread({
            outside.forEach { runCatching { it.close() } }
            runCatching { server.close() }
            runCatching { engine.close() }
        }, "aive-shutdown")
        Runtime.getRuntime().addShutdownHook(hook)
        println("The Aive headless engine listening at ${server.address}. State is independent of the desktop application.")
        println("Requests from other programs (Claude Code, Codex, Gemini) wait for a keeper desk: run 'aive desk' in a terminal on this computer to answer them.")
        if (!server.terminalPassphraseSet) println("No terminal passphrase yet: run 'aive desk --set-passphrase' before the desk can answer.")
        // Saved schedules start while this engine runs; a start still waits at every approval for a person.
        engine.startSchedules()
        engine.reportPool(::println)
        // Telegram and Discord bots, only when the environment switches them on (docs/Chat-Bots.md). They cannot approve.
        HeadlessChatBots.startIfEnabled(engine).use {
            // Other agents on this computer (A2A) and the keeper's paired app (the relay), each only when switched on (the relay from `aive-cli` too).
            // Both start runs through one door, and a reviewed plan waits there for `aive desk`.
            val launches = HeadlessLaunches(engine)
            HeadlessA2aServer.startIfEnabled(engine, launches).also { started -> if (started != null) outside.add(started) }.use {
                startRelay(engine, launches).also { started -> if (started != null) outside.add(started) }.use { relay ->
                    val terminal = interactiveConsole()
                    if (owner != null) {
                        // `aive-cli` started this engine and holds its input: the engine lives as long as that stays open.
                        owner.ready(server.address)
                        // What only the keeper may do comes over this same pipe, never over the API (docs/THREAT_MODEL.md).
                        val passphrase = TerminalPassphrase(File(File(HeadlessEngine.defaultDirectory(), "control"), DesktopControlApi.DESK_CHECK_FILE))
                        // A pairing switched off or replaced is dropped at once, not at the next start.
                        val keeper = OwnedKeeper(engine, passphrase, questions) { relay?.close() }
                        owner.follow(keeper::answer)
                    } else if (terminal == null) {
                        // Service/CI/SSH deployments may have no controlling TTY. The server stays alive,
                        // while owner decisions remain inaccessible to every HTTP or agent interface.
                        CountDownLatch(1).await()
                    } else {
                        serveKeeperConsole(engine, terminal)
                    }
                }
            }
        }
    }
    0
}

/** The relay host, where the environment or `aive-cli` switched it on. Only the environment's switch may stop the engine from starting. */
private fun startRelay(engine: HeadlessEngine, launches: HeadlessLaunches): HeadlessRelayHost? {
    val env = System.getenv()
    val on = engine.devices?.remoteOn ?: HeadlessRelaySettings.enabled(env)
    return try {
        HeadlessRelayHost.startIfEnabled(engine, launches, on = on)
    } catch (failure: IllegalStateException) {
        if (HeadlessRelaySettings.enabled(env)) throw failure
        println("Remote access: ${failure.message}")
        null
    }
}

/**
 * The console only when a person can be at it: null when input or output is redirected. Up to JDK 21 `System.console()` already says so;
 * from JDK 22 it is non-null either way, and `Console.isTerminal` (asked by name, as this is built for 21) is what tells.
 */
internal fun interactiveConsole(console: Console? = System.console()): Console? {
    if (console == null) return null
    val isTerminal = runCatching { Console::class.java.getMethod("isTerminal") }.getOrNull() ?: return console
    return console.takeIf { isTerminal.invoke(it) == true }
}

private suspend fun serveKeeperConsole(engine: HeadlessEngine, terminal: Console) {
    val keeper = KeeperConsole { prompt -> terminal.readLine("%s", prompt) }
    val foreground = HeadlessForeground(engine, keeper, System.out)
    println("Keeper commands: status, approvals, approve [run-id] <task-id>, quit")
    while (true) {
        val input = terminal.readLine("aive> ")?.trim() ?: return
        when {
            input == "quit" || input == "exit" -> return
            input == "status" -> println(engine.controlHost.status())
            input == "approvals" -> println(engine.controlHost.listApprovals())
            input.startsWith("approve ") -> {
                val id = input.removePrefix("approve ").trim()
                if (id.isEmpty()) {
                    println("Supply a task ID")
                } else {
                    try {
                        println(if (foreground.approve(id, keeper)) "Approved" else "Left pending")
                    } catch (e: IllegalArgumentException) {
                        println(e.message ?: "Invalid decision")
                    } catch (e: IllegalStateException) {
                        println(e.message ?: "Decision refused")
                    }
                }
            }
            input.isEmpty() -> Unit
            else -> println("Unknown keeper command: $input")
        }
    }
}
