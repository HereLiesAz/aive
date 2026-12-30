package com.hereliesaz.geministrator.mcp

import com.hereliesaz.geministrator.net.ChildProcessEnvironment
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** An agent outside The Aive that may be given secrets: a vendor's command-line agent or a remote agent. [id] is its provider id, which grants name. */
data class SecretHolder(val id: String, val name: String, val location: String)

/** What a run was given: [environment] holds the values by name, [refused] the names the task asked for and did not get. */
class GivenSecrets(val environment: Map<String, String>, val refused: Set<String>) {
    /** [text] with these values put back as their references. */
    fun mask(text: String): String = KeptSecrets.masked(text, environment)

    companion object {
        val None = GivenSecrets(emptyMap(), emptySet())
    }
}

/**
 * The keeper's secrets for agents The Aive does not run itself (docs/architecture/MCP_HOST.md, "Secrets").
 *
 * A vendor's command-line agent gets the secrets its **task** names (`{{secret:GITHUB_TOKEN}}`), and no other, as environment variables of its
 * process. The keeper is asked for each one, as for a tool, unless they gave it to that agent. The prompt holds the reference alone. A remote
 * agent gets one secret at most, as the bearer token of its connection, and only when the keeper gave it. What either sends back is [mask]ed.
 */
class AgentSecrets(private val secrets: KeptSecrets, private val consent: McpConsentGate) {
    /** Held from looking for an earlier answer to recording the new one, so steps started side by side ask once. */
    private val asking = Mutex()
    private val allowedRuns = LinkedHashMap<String, MutableSet<String>>()

    /** The secrets [request]'s task names, for a run of [holder]. */
    suspend fun forRun(holder: SecretHolder, request: AgentTaskRequest): GivenSecrets {
        val named = namedBy(request)
        if (named.isEmpty()) return GivenSecrets.None
        val runKey = request.orchestrationContext.workflowRunId?.value ?: request.taskRunId.value
        val allowed = named.filterTo(linkedSetOf()) { mayHave(it, holder, runKey, request.objective) }
        val values = secrets.handTo(holder.id, allowed)
        return GivenSecrets(values, named - values.keys)
    }

    private suspend fun mayHave(name: String, holder: SecretHolder, runKey: String, task: String): Boolean = asking.withLock {
        val kept = secrets.all.value.firstOrNull { it.name == name }
        if (kept == null || reserved(name)) return@withLock false
        val consentKey = "$name>${holder.id}"
        if (kept.goesTo(holder.id) || allowedRuns[runKey]?.contains(consentKey) == true) return@withLock true
        val decision = consent.decide(
            McpConsentRequest(
                serverId = holder.id,
                serverName = holder.name,
                serverLocation = holder.location,
                toolName = holder.name,
                argumentsPreview = task.trim().take(MAX_PREVIEW_CHARS),
                runKey = runKey,
                secret = name,
            ),
        )
        when (decision) {
            McpConsentDecision.Deny -> false
            McpConsentDecision.AllowForRun -> {
                allowedRuns.getOrPut(runKey) { mutableSetOf() } += consentKey
                while (allowedRuns.size > MAX_RUNS) allowedRuns.remove(allowedRuns.keys.first())
                true
            }
            McpConsentDecision.AllowAlways -> {
                secrets.allow(name, holder.id, true)
                true
            }
        }
    }

    /** The value [setting] stands for when it is nothing but a reference: null when the keeper does not let [holder] have it. Any other text is itself. */
    suspend fun resolve(holder: SecretHolder, setting: String, purpose: String): String? {
        val name = KeptSecrets.namesIn(JsonPrimitive(setting)).singleOrNull()?.takeIf { KeptSecrets.reference(it) == setting.trim() } ?: return setting
        if (!mayHave(name, holder, purpose, purpose)) return null
        return secrets.handTo(holder.id, setOf(name))[name]
    }

    /** The secret the keeper gave the remote agent [holderId], as its bearer token; null when there is none. More than one is a mistake only they can settle. */
    suspend fun tokenFor(holderId: String): String? {
        val given = secrets.all.value.filter { it.goesTo(holderId) }.map(KeptSecret::name)
        if (given.isEmpty()) return null
        check(given.size == 1) { "More than one secret is given to this agent (${given.joinToString()}). Leave one in Evolve › Tools › Secrets." }
        return checkNotNull(secrets.handTo(holderId, given.toSet())[given.single()]) { "The secret ${given.single()} could not be read" }
    }

    /** [text] from [holderId] with every secret it was given put back as its reference. */
    suspend fun mask(text: String, holderId: String): String = secrets.mask(text, holderId)

    /** [input] with the same done to every text in it. */
    suspend fun mask(input: JsonObject, holderId: String): JsonObject = JsonObject(input.entries.associate { (key, value) -> key to masked(value, holderId) })

    private suspend fun masked(element: JsonElement, holderId: String): JsonElement = when (element) {
        is JsonObject -> mask(element, holderId)
        is JsonArray -> JsonArray(element.map { masked(it, holderId) })
        is JsonPrimitive -> if (element.isString) JsonPrimitive(mask(element.content, holderId)) else element
    }

    companion object {
        private const val MAX_PREVIEW_CHARS = 600
        private const val MAX_RUNS = 50

        /** The secrets [request]'s own words name. Its context is data from elsewhere, so a reference in it asks for nothing. */
        fun namedBy(request: AgentTaskRequest): Set<String> =
            (listOf(request.objective, request.roleInstructions) + request.acceptanceCriteria.map { it.description })
                .flatMap { KeptSecrets.namesIn(JsonPrimitive(it)) }.toSet()

        private val STEERING = setOf("ENV", "IFS", "SHELL", "SHELLOPTS", "BASHOPTS", "BASH_ENV", "CLASSPATH", "JAVA_TOOL_OPTIONS", "PERL5OPT", "PERL5LIB", "RUBYOPT")
        private val STEERING_PREFIXES = listOf("LD_", "DYLD_", "GIT_", "NODE_", "NPM_", "PYTHON", "AIVE_")

        /** A name that decides how programs start, or that a program is given anyway: a secret under it is not handed to one. */
        internal fun reserved(name: String): Boolean =
            name in STEERING || STEERING_PREFIXES.any(name::startsWith) || ChildProcessEnvironment.BASE.any { it.equals(name, ignoreCase = true) }
    }
}
