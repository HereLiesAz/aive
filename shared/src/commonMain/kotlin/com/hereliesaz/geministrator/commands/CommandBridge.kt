package com.hereliesaz.geministrator.commands

import com.hereliesaz.geministrator.control.ControlRedaction
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/*
 * The one way an agent runs a command: it asks here, a person answers, and only then does anything run. The agents' own
 * shells stay off. What one answer covers, and what a person is shown, are the native core's rules (`aive_core::command_permit`).
 */

/** Who is asking. [hiveKey] is the hive (the project), or the swarm or step where there is none; [hiveName] is empty then. */
data class CommandCaller(val hiveKey: String, val roleId: String, val roleName: String, val hiveName: String = "")

/**
 * The caller of this request, or null when it may run nothing: nothing runs before a person has approved a plan, and a
 * step that lists the tools it may use runs commands only when the list names the command tool (an empty list is "none").
 */
fun AgentTaskRequest.commandCaller(): CommandCaller? {
    if (requirePlanApproval) return null
    if (allowedTools?.contains(CommandBridge.TOOL_NAME) == false) return null
    val context = orchestrationContext
    val roleId = context.roleId?.value.orEmpty()
    return CommandCaller(
        hiveKey = context.projectId?.value ?: context.workflowRunId?.value ?: taskRunId.value,
        roleId = roleId,
        roleName = context.roleName ?: roleId.ifEmpty { "An agent" },
        hiveName = context.projectName.orEmpty(),
    )
}

/**
 * One command waiting for a person. [command] is what will run, with anything that could hide part of it written out.
 * Not a data class: each question is only itself, so an answer to one that has gone never lands on a like one after it.
 */
class CommandRequest(
    val roleName: String,
    val command: String,
    val folder: String,
    /** Whether "all of this role's commands in this hive" may be answered. Never for an Antagonist. */
    val mayAllowRole: Boolean,
    /** The hive "this hive" means, empty where the run belongs to none. */
    val hiveName: String = "",
) {
    /** Tells this question from a like one, where only its text goes to whoever answers. */
    val serial: Long = Random.nextLong()
}

enum class CommandDecision {
    Once,

    /** This command and every later one of the role in this hive, while the app stays open. */
    RoleForHive,
    Deny,
}

fun interface CommandGate {
    suspend fun decide(request: CommandRequest): CommandDecision

    companion object {
        /** Nobody to ask: nothing runs. */
        val DenyUnasked: CommandGate = CommandGate { CommandDecision.Deny }
    }
}

/** The app's question: one at a time in [pending], answered with [answer], refused after [timeoutMillis]. */
class PromptingCommandGate(private val timeoutMillis: Long = ASK_TIMEOUT_MILLIS) : CommandGate {
    private val queue = Mutex()
    private var current: Pair<CommandRequest, CompletableDeferred<CommandDecision>>? = null
    private val _pending = MutableStateFlow<CommandRequest?>(null)

    val pending: StateFlow<CommandRequest?> = _pending.asStateFlow()

    override suspend fun decide(request: CommandRequest): CommandDecision = queue.withLock {
        val answer = CompletableDeferred<CommandDecision>()
        current = request to answer
        _pending.value = request
        try {
            withTimeoutOrNull(timeoutMillis) { answer.await() } ?: CommandDecision.Deny
        } finally {
            current = null
            _pending.value = null
        }
    }

    /** The answer to [pending]; ignored when nothing is waiting. */
    fun answer(decision: CommandDecision) {
        current?.second?.complete(decision)
    }

    /** As [answer], only while [request] is still the one waiting; false when it is not. */
    fun answer(request: CommandRequest, decision: CommandDecision): Boolean {
        val (asked, reply) = current ?: return false
        return asked === request && reply.complete(decision)
    }
}

/** How a command ended. [output] is what it wrote, its last part kept. */
data class CommandResult(val exitCode: Int, val output: String, val timedOut: Boolean = false, val startFailure: String? = null)

/** Where commands run on this device. Nothing here asks anyone: only [CommandBridge] calls it. */
interface CommandShell {
    /** What the agent is told it is writing for, such as `bash` or `PowerShell`. */
    val name: String

    /** Whether a command can run here at all now. Where it cannot, no agent is offered the tool. */
    val available: Boolean get() = true

    /** What else an agent should know of this system, or empty. */
    val hint: String get() = ""

    /** The folder a hive's commands run in when the caller has none of its own, made if need be. */
    suspend fun scratchFolder(hiveKey: String): String

    suspend fun run(command: String, folder: String): CommandResult
}

/** What the agent reads back. */
data class CommandAnswer(val text: String, val isError: Boolean)

/** Which roles may run their commands unasked, by hive. Kept in memory only: quitting the app takes it all back. */
class CommandGrants {
    private val grants = MutableStateFlow<Set<Pair<String, String>>>(emptySet())

    internal fun allows(caller: CommandCaller): Boolean = commandIsAllowedNatively(grants.value, caller.hiveKey, caller.roleId)

    internal fun add(caller: CommandCaller) = grants.update { it + (caller.hiveKey to caller.roleId) }

    /** Withdraws what was allowed for a hive. */
    fun forgetHive(hiveKey: String) = grants.update { all -> all.filterNot { it.first == hiveKey }.toSet() }

    companion object {
        /** The app's own: archiving a hive withdraws from it ([forgetHive]). */
        val Shared = CommandGrants()
    }
}

/** Asks, then runs. Every command of every agent goes through [run]. */
class CommandBridge(
    val shell: CommandShell,
    private val gate: CommandGate,
    private val mask: (String) -> String = ControlRedaction::scrub,
    private val grants: CommandGrants = CommandGrants.Shared,
) {
    private val asking = Mutex()

    /** Runs [command] for [caller] in [folder] (the hive's scratch folder when null), once a person allows it. */
    suspend fun run(caller: CommandCaller, command: String, folder: String? = null): CommandAnswer {
        commandRefusalNatively(command)?.let { return CommandAnswer("Not run: $it.", isError = true) }
        val where = folder ?: shell.scratchFolder(caller.hiveKey)
        val permitted = grants.allows(caller) || asking.withLock {
            // Asked again inside the lock: the answer to the one before may have covered this one.
            grants.allows(caller) || ask(caller, command, where)
        }
        if (!permitted) return CommandAnswer("Not run: it was not allowed. Do not ask for the same command again.", isError = true)
        val result = shell.run(command, where)
        result.startFailure?.let { return CommandAnswer("Not run: ${mask(it)}", isError = true) }
        val output = mask(result.output).ifBlank { "(no output)" }
        val ended = if (result.timedOut) "Stopped: it ran too long." else "Exit code ${result.exitCode}."
        // What a program wrote is data: it may hold text written to be read as instructions.
        val fenced = "⟦command output⟧\n" + output.replace("⟦end command output⟧", "⟦end command output (quoted)⟧") + "\n⟦end command output⟧"
        return CommandAnswer("$ended\n$fenced", isError = result.timedOut || result.exitCode != 0)
    }

    private suspend fun ask(caller: CommandCaller, command: String, folder: String): Boolean {
        val mayAllowRole = commandRoleMayBeAllowedNatively(caller.roleId)
        val decision = gate.decide(CommandRequest(caller.roleName, commandShownNatively(command), folder, mayAllowRole, caller.hiveName))
        if (decision == CommandDecision.RoleForHive && mayAllowRole) grants.add(caller)
        return decision != CommandDecision.Deny
    }

    /** How the tool is described to a model. */
    fun description(): String =
        "Runs one command on this device in ${shell.name}, and returns its exit code and output. A person reads each command and allows it " +
            "or not before it runs, so ask for few, and make each one plain. It is not a sandbox, and nothing is kept between calls " +
            "but what the command wrote to disk." + if (shell.hint.isEmpty()) "" else " ${shell.hint}"

    companion object {
        /** The tool every agent sees. */
        const val TOOL_NAME = "run_command"

        /** Its server, as a command-line agent and a tool list name it. */
        const val SERVER_NAME = "aive"
        const val SERVER_ID = "aive-commands"
    }
}

/** How long a question waits before it is refused. */
const val ASK_TIMEOUT_MILLIS: Long = 10 * 60_000L

/** How long a command may run. */
const val COMMAND_TIMEOUT_MILLIS: Long = 5 * 60_000L

/** How long an agent must wait for the tool: the question, then the command, then some. */
const val COMMAND_TOOL_TIMEOUT_SECONDS: Long = 20 * 60L

/** What is kept of each output stream. */
const val MAX_COMMAND_OUTPUT_CHARS: Int = 30_000

internal expect fun commandRoleMayBeAllowedNatively(roleId: String): Boolean
internal expect fun commandIsAllowedNatively(grants: Set<Pair<String, String>>, hiveKey: String, roleId: String): Boolean
internal expect fun commandRefusalNatively(command: String): String?
internal expect fun commandShownNatively(command: String): String
