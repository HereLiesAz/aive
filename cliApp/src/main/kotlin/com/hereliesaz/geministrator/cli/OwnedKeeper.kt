package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.DesktopProviderCredentialStore
import com.hereliesaz.geministrator.DesktopRepositoryCredentialStore
import com.hereliesaz.geministrator.LiveWorkflowPresentation
import com.hereliesaz.geministrator.ProviderCatalog
import com.hereliesaz.geministrator.ProviderEnablement
import com.hereliesaz.geministrator.RepositoryServiceCatalog
import com.hereliesaz.geministrator.TerminalPassphrase
import com.hereliesaz.geministrator.commands.CommandDecision
import com.hereliesaz.geministrator.commands.CommandGate
import com.hereliesaz.geministrator.commands.CommandRequest
import com.hereliesaz.geministrator.commands.PromptingCommandGate
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.mcp.McpCommandLine
import com.hereliesaz.geministrator.mcp.McpConsentDecision
import com.hereliesaz.geministrator.mcp.McpConsentGate
import com.hereliesaz.geministrator.mcp.McpConsentRequest
import com.hereliesaz.geministrator.mcp.McpProtocolException
import com.hereliesaz.geministrator.mcp.PromptingMcpConsentGate
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/**
 * What only the keeper may do from `aive-cli`, over the input of the engine it started (docs/THREAT_MODEL.md). Nothing here is a route:
 * only the holder of that pipe can ask, and only with the desk key the terminal passphrase makes. `show` answers with everything an
 * approval is about and a stamp of it; `approve` must carry that stamp, so what is approved is what was shown. `source` switches a Source
 * on or off and keeps or forgets its key, which providers take up when the engine next starts. `consent` reads, and with an answer and
 * its stamp answers, what an MCP server's call (or a kept secret) asks. `mcp` adds a server or lets one run unasked. `devices` shows
 * and changes the paired app and the compute pool ([HeadlessDevices]). `console` is the menus over swarms ([OwnedConsole]).
 */
internal class OwnedKeeper(
    private val engine: HeadlessEngine,
    private val passphrase: TerminalPassphrase,
    private val questions: OwnedConsent? = null,
    /** Drops the relay link of a pairing that no longer stands. */
    private val unlink: () -> Unit = {},
) {
    private class Refused(message: String) : Exception(message)

    private val console = OwnedConsole(engine, ::describe, ::stamp)

    /** One line from the owner, answered; null for a line that is not a request. */
    suspend fun answer(line: String): JsonObject? {
        val message = runCatching { Json.parseToJsonElement(line) as? JsonObject }.getOrNull() ?: return null
        val id = (message["id"] as? JsonPrimitive)?.longOrNull ?: return null
        val reply = try {
            if (!passphrase.opens(message.text("key"))) throw Refused("That is not the terminal passphrase's key.")
            val show = message["show"] as? JsonObject
            val approve = message["approve"] as? JsonObject
            val source = message["source"] as? JsonObject
            val consent = message["consent"] as? JsonObject
            val server = message["mcp"] as? JsonObject
            val devices = message["devices"] as? JsonObject
            val menu = message["console"] as? JsonObject
            when {
                show != null -> shown(show)
                approve != null -> approved(approve, message.text("stamp"))
                source != null -> changed(source)
                consent != null -> asked(consent, message.text("stamp"))
                server != null -> served(server)
                devices != null -> paired(devices)
                menu != null -> console.handle(menu, message.text("text"), message.text("stamp"))
                else -> throw Refused("Nothing was asked for.")
            }
        } catch (refused: Refused) {
            no(refused.message)
        } catch (refused: McpProtocolException) {
            no(refused.message)
        } catch (refused: IllegalArgumentException) {
            no(refused.message)
        } catch (refused: IllegalStateException) {
            // A cancellation is one of these on the JVM and must go on.
            if (refused is CancellationException) throw refused
            no(refused.message)
        } catch (failure: Exception) {
            no("It could not be done (${failure.javaClass.simpleName}).")
        }
        return JsonObject(reply + ("id" to JsonPrimitive(id)))
    }

    private fun JsonObject.text(key: String): String = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

    private fun changed(named: JsonObject): Map<String, JsonElement> {
        val id = named.text("id")
        val provider = ProviderCatalog.entry(id) != null
        if (!provider && RepositoryServiceCatalog.entry(id) == null) throw Refused("There is no such Source.")
        val secret = named.text("secret").trim()
        when {
            secret.isNotEmpty() ->
                if (provider) DesktopProviderCredentialStore().write(id, secret) else DesktopRepositoryCredentialStore().write(id, secret)
            (named["forget"] as? JsonPrimitive)?.booleanOrNull == true ->
                if (provider) DesktopProviderCredentialStore().clear(id) else DesktopRepositoryCredentialStore().clear(id)
            else -> {
                val on = (named["on"] as? JsonPrimitive)?.booleanOrNull ?: throw Refused("Nothing was asked for.")
                if (!provider) throw Refused("A repository service is not switched on and off.")
                ProviderEnablement.set(id, on)
            }
        }
        return mapOf("ok" to JsonPrimitive(true), "said" to JsonPrimitive("Saved."))
    }

    private suspend fun paired(named: JsonObject): Map<String, JsonElement> {
        val devices = engine.devices ?: throw Refused("This engine keeps no devices.")
        if (named.isEmpty()) return devices.view(engine.pool, engine.poolTrouble) + ("ok" to JsonPrimitive(true))
        val said = devices.change(named, engine.pool)
        val remote = (named["remote"] as? JsonPrimitive)?.booleanOrNull
        if (remote == false || (named["newCode"] as? JsonPrimitive)?.booleanOrNull == true) unlink()
        return mapOf("ok" to JsonPrimitive(true), "said" to JsonPrimitive(said))
    }

    private fun asked(named: JsonObject, stamp: String): Map<String, JsonElement> {
        val gate = questions ?: throw Refused("This engine asks nothing here.")
        gate.attended = true
        val pending = gate.pending
        val answer = named.text("answer")
        if (answer.isEmpty()) {
            val news = console.news()?.let { mapOf("notice" to JsonPrimitive(it)) }.orEmpty()
            val waiting = pending?.let(::question) ?: gate.pendingCommand?.let(::commandQuestion) ?: JsonNull
            return mapOf("ok" to JsonPrimitive(true), "waiting" to waiting) + news
        }
        val decision = when (answer) {
            "run" -> McpConsentDecision.AllowForRun
            "always" -> McpConsentDecision.AllowAlways
            "deny" -> McpConsentDecision.Deny
            else -> throw Refused("Nothing was asked for.")
        }
        val shown = pending?.takeIf { (question(it)["stamp"] as? JsonPrimitive)?.contentOrNull == stamp }
        val command = gate.pendingCommand?.takeIf { (commandQuestion(it)["stamp"] as? JsonPrimitive)?.contentOrNull == stamp }
        val taken = when {
            shown != null -> gate.answer(shown, decision)
            command != null -> gate.answer(
                command,
                when (decision) {
                    McpConsentDecision.AllowForRun -> CommandDecision.Once
                    McpConsentDecision.AllowAlways -> CommandDecision.RoleForHive
                    McpConsentDecision.Deny -> CommandDecision.Deny
                },
            )
            else -> false
        }
        if (!taken) throw Refused("That is no longer what is asked.")
        return mapOf("ok" to JsonPrimitive(true), "said" to JsonPrimitive("Answered."))
    }

    /** One question as the terminal shows it, with the stamp an answer to it must carry. */
    private fun question(request: McpConsentRequest): JsonObject {
        val lines = listOf(
            "${request.serverName} (${request.serverLocation})",
            request.secret?.let { "Asks to give ${request.toolName} the secret $it." } ?: "Asks to run ${request.toolName}.",
            "For swarm ${request.runKey}.",
            "",
            "With:",
            request.argumentsPreview,
        )
        return JsonObject(
            mapOf(
                "title" to JsonPrimitive("${request.serverName}: ${request.toolName}"),
                "lines" to JsonArray(lines.map { JsonPrimitive(it) }),
                "stamp" to JsonPrimitive(stamp(lines)),
            ),
        )
    }

    /** An agent's command as the terminal shows it: all of it, which the screen wraps and asks you to read to the end. */
    private fun commandQuestion(request: CommandRequest): JsonObject {
        val lines = listOfNotNull(
            "${request.roleName} asks to run a command.",
            request.hiveName.takeIf { it.isNotEmpty() }?.let { "Hive: $it" },
            "In ${request.folder}",
            "It runs as you: it can read and change whatever you can. What it prints goes to the agent.",
            "",
        ) + request.command.split('\n')
        val keys = if (request.mayAllowRole) "y run it once   a all from this role, this hive   n refuse" else "y run it once   n refuse"
        return JsonObject(
            mapOf(
                "title" to JsonPrimitive("A command from ${request.roleName}"),
                "lines" to JsonArray(lines.map { JsonPrimitive(it) }),
                "keys" to JsonPrimitive(keys),
                "stamp" to JsonPrimitive(stamp(lines + request.serial.toString())),
            ),
        )
    }

    private suspend fun served(named: JsonObject): Map<String, JsonElement> {
        val host = engine.mcp ?: throw Refused("This engine has no MCP servers.")
        val add = named["add"] as? JsonObject
        if (add != null) {
            val name = add.text("name").trim()
            val at = add.text("at").trim()
            val token = add.text("token").trim()
            if (at.startsWith("https://") || at.startsWith("http://")) {
                host.addHttpServer(name, at, token.ifEmpty { null })
            } else {
                if (token.isNotEmpty()) throw Refused("A token goes only with a web address.")
                host.addStdioServer(name, McpCommandLine.split(at))
            }
            return mapOf("ok" to JsonPrimitive(true), "said" to JsonPrimitive("Added."))
        }
        val id = named.text("id")
        if (host.servers.value.none { it.id == id }) throw Refused("There is no such MCP server.")
        val unasked = (named["unasked"] as? JsonPrimitive)?.booleanOrNull ?: throw Refused("Nothing was asked for.")
        host.setAlwaysAllowed(id, unasked)
        return mapOf("ok" to JsonPrimitive(true), "said" to JsonPrimitive(if (unasked) "It runs unasked now." else "It asks now."))
    }

    private fun no(why: String?): Map<String, JsonElement> =
        mapOf("ok" to JsonPrimitive(false), "said" to JsonPrimitive(why ?: "Refused."))

    /** The live run and the step that waits in it for a person. */
    private suspend fun waiting(named: JsonObject): Pair<LiveWorkflowPresentation, TaskRun> {
        val runId = WorkflowRunId(named.text("run"))
        val swarm = engine.runtime.liveSwarms.value.firstOrNull { it.run.id == runId }
            ?: throw Refused(
                if (engine.runtime.persistence.runs.get(runId) == null) "There is no such swarm."
                else "This swarm is not live here. One that waits inside a nested workflow is decided in the app.",
            )
        val task = swarm.run.taskRuns[TaskDefinitionId(named.text("creature"))] ?: throw Refused("There is no such creature in it.")
        if (task.status != TaskRunStatus.AwaitingApproval) throw Refused("It no longer waits for approval.")
        return swarm to task
    }

    private suspend fun shown(named: JsonObject): Map<String, JsonElement> {
        val (swarm, task) = waiting(named)
        val lines = describe(swarm, task)
        return mapOf(
            "ok" to JsonPrimitive(true),
            "lines" to JsonArray(lines.map { JsonPrimitive(it) }),
            "stamp" to JsonPrimitive(stamp(lines)),
        )
    }

    private suspend fun approved(named: JsonObject, stamp: String): Map<String, JsonElement> {
        val (swarm, task) = waiting(named)
        if (stamp(describe(swarm, task)) != stamp) throw Refused("It changed while you read it. Open it again.")
        engine.runtime.approveTask(task.taskDefinitionId, swarm.run.id)
        return mapOf("ok" to JsonPrimitive(true), "said" to JsonPrimitive("Approved."))
    }

    /** Everything the approval is about, uncut: the terminal allows it only once all of this has been on screen. */
    private suspend fun describe(swarm: LiveWorkflowPresentation, task: TaskRun): List<String> {
        val id = task.taskDefinitionId
        val definition = swarm.definition.tasks.firstOrNull { it.id == id }
        val gates = engine.runtime.persistence.approvalGates.unresolved(swarm.run.id).filter { it.taskDefinitionId == id }
        return buildList {
            add("Approve this creature?")
            add("")
            add("Swarm: ${swarm.run.objective}")
            add("Run: ${swarm.run.id.value}")
            add("Creature: ${definition?.name ?: id.value} (${id.value}), attempt ${task.attempt}")
            task.assignedRoleId?.let { add("Role: ${it.value}") }
            task.assignedProviderId?.let { add("Source: ${it.value}") }
            swarm.project.repository?.let { add("Repository: ${it.localPath ?: it.remoteUrl ?: "${it.owner}/${it.name}"}") }
            val executor = task.executor ?: definition?.executor
            if (executor != null && executor !is TaskExecutor.RoleAgent) add("Runs: $executor")
            definition?.let {
                add("")
                add("Objective:")
                add(it.objective)
                it.acceptanceCriteria.forEach { done -> add("Done when: ${done.description}") }
                if (it.resources.isNotEmpty()) add("Given: ${it.resources}")
                it.contract?.let { contract -> add("Contract: $contract") }
            }
            if (task.blockingReason != null || gates.isNotEmpty()) add("")
            task.blockingReason?.let { add("Why it waits: ${it.message}") }
            gates.forEach { add("Gate (${it.kind.name}): ${it.reason}") }
            task.providerPlan?.let {
                add("")
                add("Proposed plan:")
                add(it)
            }
            // What it would work from: what the steps before it left.
            definition?.dependsOn?.forEach { before ->
                swarm.run.taskRuns[before]?.artifacts?.forEach { artifact ->
                    add("")
                    add("From ${before.value}: ${artifact.label}" + artifact.uri?.let { " ($it)" }.orEmpty())
                    artifact.textContent?.let { text -> add(text) }
                }
            }
        }
    }

    private fun stamp(lines: List<String>): String =
        MessageDigest.getInstance("SHA-256").digest(lines.joinToString("\n").encodeToByteArray()).joinToString("") { "%02x".format(it) }
}

/**
 * The MCP and secret questions of an engine `aive-cli` started, answered down the keeper's line. Nothing is held until the terminal has
 * looked once with the passphrase's key: a question with no one to see it is refused, not left waiting.
 */
internal class OwnedConsent(
    private val gate: PromptingMcpConsentGate = PromptingMcpConsentGate(),
    private val commands: PromptingCommandGate = PromptingCommandGate(),
) : McpConsentGate, CommandGate {
    @Volatile
    var attended = false

    /** An agent's command waiting, answered down the same line. */
    val pendingCommand: CommandRequest? get() = commands.pending.value

    fun answer(request: CommandRequest, decision: CommandDecision): Boolean = commands.answer(request, decision)

    override suspend fun decide(request: CommandRequest): CommandDecision =
        if (attended) commands.decide(request) else CommandDecision.Deny

    val pending: McpConsentRequest? get() = gate.pending.value

    fun answer(request: McpConsentRequest, decision: McpConsentDecision): Boolean = gate.answer(request, decision)

    override suspend fun decide(request: McpConsentRequest): McpConsentDecision =
        if (attended) gate.decide(request) else McpConsentDecision.Deny
}
