package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.DesktopProviderCredentialStore
import com.hereliesaz.geministrator.DesktopRepositoryCredentialStore
import com.hereliesaz.geministrator.LiveWorkflowPresentation
import com.hereliesaz.geministrator.ProviderCatalog
import com.hereliesaz.geministrator.ProviderEnablement
import com.hereliesaz.geministrator.RepositoryServiceCatalog
import com.hereliesaz.geministrator.TerminalPassphrase
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowRunId
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/**
 * What only the keeper may do from `aive-cli`, over the input of the engine it started (docs/THREAT_MODEL.md). Nothing here is a route:
 * only the holder of that pipe can ask, and only with the desk key the terminal passphrase makes. `show` answers with everything an
 * approval is about and a stamp of it; `approve` must carry that stamp, so what is approved is what was shown. `source` switches a Source
 * on or off and keeps or forgets its key, which providers take up when the engine next starts.
 */
internal class OwnedKeeper(private val engine: HeadlessEngine, private val passphrase: TerminalPassphrase) {
    private class Refused(message: String) : Exception(message)

    /** One line from the owner, answered; null for a line that is not a request. */
    suspend fun answer(line: String): JsonObject? {
        val message = runCatching { Json.parseToJsonElement(line) as? JsonObject }.getOrNull() ?: return null
        val id = (message["id"] as? JsonPrimitive)?.longOrNull ?: return null
        val reply = try {
            if (!passphrase.opens(message.text("key"))) throw Refused("That is not the terminal passphrase's key.")
            val show = message["show"] as? JsonObject
            val approve = message["approve"] as? JsonObject
            val source = message["source"] as? JsonObject
            when {
                show != null -> shown(show)
                approve != null -> approved(approve, message.text("stamp"))
                source != null -> changed(source)
                else -> throw Refused("Nothing was asked for.")
            }
        } catch (refused: Refused) {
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
