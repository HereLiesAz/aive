package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.DesktopMcpCredentialStore
import com.hereliesaz.geministrator.ProviderCatalog
import com.hereliesaz.geministrator.a2a.A2aAgentConnections
import com.hereliesaz.geministrator.commands.CommandDecision
import com.hereliesaz.geministrator.commands.CommandGate
import com.hereliesaz.geministrator.commands.CommandRequest
import com.hereliesaz.geministrator.mcp.AgentSecrets
import com.hereliesaz.geministrator.mcp.KeptSecrets
import com.hereliesaz.geministrator.mcp.McpConsentDecision
import com.hereliesaz.geministrator.mcp.McpConsentGate
import com.hereliesaz.geministrator.mcp.McpConsentRequest
import com.hereliesaz.geministrator.mcp.McpServerStore
import com.hereliesaz.geministrator.mcp.SecretHolder
import com.hereliesaz.geministrator.providers.cli.CliAgentSpecs
import java.io.Console
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The keeper's secrets as the command line uses them: the same store and protected values as the desktop app (docs/architecture/MCP_HOST.md, "Secrets"). */
internal object HeadlessSecrets {
    fun kept(): KeptSecrets = KeptSecrets(McpServerStore(), DesktopMcpCredentialStore())

    /** [credentials] (by provider or service id) with each one that is only a reference, `{{secret:NAME}}`, replaced by the value. */
    suspend fun resolve(credentials: Map<String, String>, secrets: AgentSecrets): Map<String, String> = credentials.mapValues { (id, setting) ->
        checkNotNull(secrets.resolve(SecretHolder(id, id, "its own service"), setting, "Sign in to $id")) {
            "The key for $id is a secret it may not have. Keep it with 'aive secrets keep', then run 'aive secrets allow <NAME> $id'."
        }
    }

    /** The remote agents the keeper gave a secret, which is their token: they need no key in the environment. */
    fun remoteAgents(secrets: KeptSecrets): Map<String, String> =
        A2aAgentConnections.all().filter { agent -> secrets.all.value.any { it.goesTo(agent.providerId) } }
            .associate { it.providerId to ProviderCatalog.ANONYMOUS_CREDENTIAL }

    /** What a secret can be given to here: a command-line agent, a connected remote agent, or a source or repository service whose key it is. */
    fun holders(): Set<String> = CliAgentSpecs.all.map { it.id }.toSet() + A2aAgentConnections.all().map { it.providerId } + HeadlessCredentials.ids
}

/** The question whether an agent may have a secret, asked of the person at the terminal. Anything but YES or ALWAYS refuses. */
internal class TerminalConsentGate(private val console: KeeperConsole, private val output: Appendable) : McpConsentGate {
    override suspend fun decide(request: McpConsentRequest): McpConsentDecision = withContext(Dispatchers.IO) {
        val what = request.secret?.let { "have the secret $it" } ?: "run ${plain(request.toolName)}"
        output.append("${plain(request.serverName)} (${plain(request.serverLocation)}) asks to $what, for:\n  ${plain(request.argumentsPreview)}\n")
        when (console.readLine("Type YES for this run, ALWAYS from now on, or press Enter to refuse: ")?.trim()) {
            "YES" -> McpConsentDecision.AllowForRun
            "ALWAYS" -> McpConsentDecision.AllowAlways
            else -> McpConsentDecision.Deny
        }
    }

    /** One line with no control characters, so nothing in it can move the cursor or hide the question. */
    private fun plain(text: String) = text.map { if (it.isISOControl()) ' ' else it }.joinToString("").trim()
}

/** The question whether an agent's command may run, asked at the terminal. Anything but YES, or ALL where offered, refuses. */
internal class TerminalCommandGate(private val console: KeeperConsole, private val output: Appendable) : CommandGate {
    private val one = Mutex()

    override suspend fun decide(request: CommandRequest): CommandDecision = one.withLock {
        withContext(Dispatchers.IO) {
            if (request.hiveName.isNotEmpty()) output.append("Hive: ${plain(request.hiveName)}\n")
            output.append("${plain(request.roleName)} asks to run a command in ${plain(request.folder)}:\n")
            // Line by line, indented; what could hide part of it was already written out by the core.
            request.command.split('\n').forEach { output.append("  ").append(plain(it)).append('\n') }
            output.append("It runs as you, and what it prints goes to the agent.\n")
            val all = if (request.mayAllowRole) " ALL for every command from this role in this hive," else ""
            when (console.readLine("Type YES to run it once,$all or press Enter to refuse: ")?.trim()) {
                "YES" -> CommandDecision.Once
                "ALL" -> if (request.mayAllowRole) CommandDecision.RoleForHive else CommandDecision.Deny
                else -> CommandDecision.Deny
            }
        }
    }

    /** No control character reaches the terminal; a tab stays a space, so nothing is joined that was apart. */
    private fun plain(text: String) = text.map { if (it.isISOControl()) ' ' else it }.joinToString("")
}

/** A terminal that can also read a line without showing it. */
internal interface SecretsTerminal : LocalTerminal {
    fun readHidden(prompt: String): String?
}

internal class ConsoleSecretsTerminal(private val console: Console) : SecretsTerminal {
    override fun readLine(prompt: String): String? = console.readLine("%s", prompt)

    override fun readHidden(prompt: String): String? = console.readPassword("%s", prompt)?.let { typed -> String(typed).also { typed.fill(' ') } }
}

/**
 * `aive secrets`: like [LocalManagement], it runs in this process and is never offered over the control API, MCP or HTTP. Everything but
 * `list` needs a person at a terminal, so an agent with a shell cannot give itself a secret. A value is typed hidden: it is never an
 * argument (which other programs can read) and never printed.
 */
internal class SecretsCommand(
    private val terminal: SecretsTerminal?,
    private val secrets: () -> KeptSecrets = HeadlessSecrets::kept,
    private val holders: () -> Set<String> = HeadlessSecrets::holders,
) {
    fun run(args: List<String>, output: Appendable, errors: Appendable): Int {
        if (args.isEmpty() || args == listOf("--help") || args == listOf("-h")) {
            output.append(USAGE)
            return if (args.isEmpty()) 2 else 0
        }
        return try {
            runBlocking { execute(args.first(), args.drop(1), output) }
            0
        } catch (refused: IllegalArgumentException) {
            errors.append("aive: ${refused.message}\n")
            2
        }
    }

    private suspend fun execute(verb: String, rest: List<String>, output: Appendable) {
        if (verb == "list") {
            require(rest.isEmpty()) { "Usage: aive secrets list" }
            val kept = secrets().all.value
            if (kept.isEmpty()) output.append("No secrets kept.\n")
            kept.forEach { secret ->
                output.append(secret.name)
                if (secret.note.isNotEmpty()) output.append("  ${secret.note}")
                output.append("\n  may be given to: ${secret.grants.sorted().joinToString().ifEmpty { "nobody without asking" }}\n")
            }
            return
        }
        require(verb in setOf("keep", "allow", "deny", "remove")) { "Unknown secrets command: $verb\n$USAGE" }
        val person = requireNotNull(terminal) { "'aive secrets $verb' needs a person at a terminal. Nothing was changed." }
        val name = requireNotNull(rest.firstOrNull()) { USAGE }
        require(KeptSecrets.validName(name)) { "Name the secret with capital letters, digits and _ (GITHUB_TOKEN)" }
        val store = secrets()
        if (verb == "keep") {
            val value = requireNotNull(person.readHidden("Value of $name (not shown): ")?.takeIf(String::isNotBlank)) { "Nothing was typed; nothing was changed." }
            store.put(name, value, rest.drop(1).joinToString(" "))
            output.append("Kept $name\n")
            return
        }
        require(store.all.value.any { it.name == name }) { "No secret named $name is kept" }
        if (verb == "remove") {
            require(rest.size == 1) { "Usage: aive secrets remove <NAME>" }
            confirm(person, "Remove $name", name)
            store.remove(name)
            output.append("Removed $name\n")
            return
        }
        require(rest.size == 2) { "Usage: aive secrets $verb <NAME> <agent or source id>" }
        val holder = rest[1]
        if (verb == "allow") {
            require(holder in holders()) { "Nothing here has the id $holder. See 'aive agents' and 'aive sources'." }
            confirm(person, "Give $name to $holder with no further question", name)
        }
        store.allow(name, holder, verb == "allow")
        output.append(if (verb == "allow") "$holder may have $name\n" else "$holder must ask for $name\n")
    }

    private fun confirm(person: SecretsTerminal, what: String, name: String) =
        require(person.readLine("$what: type $name to confirm: ")?.trim() == name) { "Not confirmed; nothing was changed" }

    private companion object {
        const val USAGE = "aive secrets: passwords and keys your agents use by name ({{secret:NAME}}) and never see\n" +
            "  aive secrets list\n" +
            "  aive secrets keep <NAME> [what it is for]   the value is typed, not shown\n" +
            "  aive secrets allow <NAME> <agent or source id>\n" +
            "  aive secrets deny <NAME> <agent or source id>\n" +
            "  aive secrets remove <NAME>\n"
    }
}
