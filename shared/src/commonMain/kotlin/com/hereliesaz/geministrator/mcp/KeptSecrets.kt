package com.hereliesaz.geministrator.mcp

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * One password or key the keeper gave The Aive to hold for the agents: its name and what is known about it, never its value, which lives
 * in the platform credential store ([McpCredentialVault]).
 */
@Serializable
data class KeptSecret(
    /** What an agent calls it, and the environment variable a local server finds it under: `GITHUB_TOKEN`. */
    val name: String,
    /** What it is for, in the keeper's words or the asking agent's. Agents are shown it. */
    val note: String = "",
    /**
     * Who may have it with no further question: a server's id (every tool of that server, and the environment of a local one when it
     * starts), `<server id>/<tool>` for one tool, or the provider id of a command-line or remote agent ([AgentSecrets]).
     */
    val grants: Set<String> = emptySet(),
) {
    fun goesTo(serverId: String): Boolean = serverId in grants

    fun goesTo(serverId: String, tool: String): Boolean = goesTo(serverId) || grantOf(serverId, tool) in grants

    companion object {
        fun grantOf(serverId: String, tool: String): String = "$serverId/$tool"
    }
}

/**
 * The keeper's secrets for the agents (docs/architecture/MCP_HOST.md, "Secrets"). An agent names a secret, `{{secret:GITHUB_TOKEN}}`, in a
 * tool call's arguments and never holds it: [McpHost] puts the value in as the call leaves, and only for a server the keeper lets have it,
 * and takes it out again ([mask]) of what comes back. So the prompt, the consent question, the story, memory and a habit's body hold the
 * reference alone.
 */
class KeptSecrets(
    private val store: McpServerStore,
    private val vault: McpCredentialVault,
) {
    private val mutex = Mutex()
    private val _all = MutableStateFlow(store.readSecrets())

    /** Values read from the vault since the app started, by name. A vault read starts a program on the desktop, so each is read once. */
    private val values = mutableMapOf<String, String>()

    /** Which secrets each server has been sent since the app started: what [mask] looks for beyond the standing grants. */
    private val sent = mutableMapOf<String, MutableSet<String>>()

    val all: StateFlow<List<KeptSecret>> = _all.asStateFlow()

    /** Keeps [value] as [name], replacing what that name held. A blank [note] keeps the note it had, and its grants stay. */
    suspend fun put(name: String, value: String, note: String = ""): KeptSecret = mutex.withLock { keep(name, value, note) }

    /**
     * Keeps [value] under a free name made from [wanted] (an agent's word for it), and answers the reference to give the agent. It never
     * replaces a secret: an agent chooses [wanted].
     */
    suspend fun keepNew(wanted: String, value: String, note: String): String = mutex.withLock {
        val base = nameFrom(wanted)
        val taken = _all.value.map(KeptSecret::name).toSet()
        val name = if (base !in taken) base else (2..Int.MAX_VALUE).asSequence().map { "${base.take(MAX_NAME - 6)}_$it" }.first { it !in taken }
        keep(name, value, note)
        reference(name)
    }

    private suspend fun keep(name: String, value: String, note: String): KeptSecret {
        require(NAME.matches(name)) { "Name the secret with capital letters, digits and _ (GITHUB_TOKEN)" }
        val clean = value.trim()
        require(clean.length in MIN_VALUE..MAX_VALUE) { "A secret has $MIN_VALUE to $MAX_VALUE characters" }
        require(clean.none { it.code < 32 || it.code == 127 }) { "A secret is one line" }
        val before = _all.value.firstOrNull { it.name == name }
        val kept = KeptSecret(name, noteOf(note).ifEmpty { before?.note.orEmpty() }, before?.grants.orEmpty())
        vault.write(accountOf(name), clean)
        values[name] = clean
        write(_all.value.filterNot { it.name == name } + kept)
        return kept
    }

    /** Lets [grant] (see [KeptSecret.grants]) have the secret [name] with no further question, or stops it. */
    suspend fun allow(name: String, grant: String, allowed: Boolean) = mutex.withLock {
        write(_all.value.map { if (it.name == name) it.copy(grants = if (allowed) it.grants + grant else it.grants - grant) else it })
    }

    suspend fun remove(name: String) = mutex.withLock {
        write(_all.value.filterNot { it.name == name })
        values.remove(name)
        vault.clear(accountOf(name))
    }

    /** A removed server's grants go with it. */
    internal suspend fun forgetServer(serverId: String) = mutex.withLock {
        sent.remove(serverId)
        if (_all.value.any { secret -> secret.grants.any { it.belongsTo(serverId) } }) {
            write(_all.value.map { secret -> secret.copy(grants = secret.grants.filterNot { it.belongsTo(serverId) }.toSet()) })
        }
    }

    /** What a local server finds in its environment: each secret granted to the whole server, under its own name. */
    internal suspend fun environmentFor(serverId: String): Map<String, String> = mutex.withLock {
        _all.value.filter { it.goesTo(serverId) }.mapNotNull { secret -> valueOf(secret.name)?.let { secret.name to it } }.toMap()
    }

    /** The values of [names], which [holderId] has from now on. A name that cannot be read is left out. */
    internal suspend fun handTo(holderId: String, names: Set<String>): Map<String, String> = mutex.withLock {
        names.mapNotNull { name -> valueOf(name)?.let { name to it } }.toMap()
            .also { if (it.isNotEmpty()) sent.getOrPut(holderId) { mutableSetOf() } += it.keys }
    }

    /** [arguments] with each reference replaced by its value, for [serverId], which now has them. Throws [McpProtocolException] when one cannot be read. */
    internal suspend fun fill(arguments: JsonObject, serverId: String): JsonObject {
        val names = namesIn(arguments)
        if (names.isEmpty()) return arguments
        val found = mutex.withLock {
            names.associateWith { valueOf(it) ?: throw McpProtocolException("The secret $it could not be read") }
                .also { sent.getOrPut(serverId) { mutableSetOf() } += names }
        }
        return JsonObject(arguments.mapValues { (_, value) -> filled(value, found) })
    }

    /**
     * [text] from [serverId] with every secret it holds put back as its reference: the value itself, and as JSON, a URL or base64 writes it.
     * A server that changes a value some other way (encrypts it, spells it backwards) is not caught.
     */
    internal suspend fun mask(text: String, serverId: String): String {
        val held = mutex.withLock {
            _all.value.filter { secret -> secret.grants.any { it.belongsTo(serverId) } || secret.name in sent[serverId].orEmpty() }
                .mapNotNull { secret -> valueOf(secret.name)?.let { secret.name to it } }
        }
        return masked(text, held.toMap())
    }

    /** What an agent is told of the secrets, for its prompt; empty when none is kept. Names and notes, never a value. */
    fun guidance(): String {
        val kept = _all.value
        if (kept.isEmpty()) return ""
        return "SECRETS\nThe user keeps these passwords and keys for you. You never see a value. To use one, write its reference, for example " +
            "${reference(kept.first().name)}, where the value belongs in a tool call's arguments; the value is put in as the call is sent, " +
            "if the user lets that server have it.\n" + kept.joinToString("\n") { "- ${it.name}" + if (it.note.isEmpty()) "" else ": ${it.note}" }
    }

    private suspend fun valueOf(name: String): String? = values[name] ?: vault.read(accountOf(name))?.also { values[name] = it }

    private fun write(next: List<KeptSecret>) {
        val sorted = next.sortedBy(KeptSecret::name)
        store.writeSecrets(sorted)
        _all.value = sorted
    }

    private fun String.belongsTo(serverId: String) = this == serverId || startsWith("$serverId/")

    companion object {
        private const val MIN_VALUE = 4
        private const val MAX_VALUE = 4_096
        private const val MAX_NAME = 64
        private const val MAX_NOTE = 160
        private val NAME = Regex("[A-Z][A-Z0-9_]{0,${MAX_NAME - 1}}")
        private val REFERENCE = Regex("""\{\{secret:([A-Z][A-Z0-9_]{0,${MAX_NAME - 1}})\}\}""")

        fun validName(name: String): Boolean = NAME.matches(name)

        /** [text] with each of [values] (by name), in any form [formsOf] knows, put back as its reference. */
        internal fun masked(text: String, values: Map<String, String>): String {
            if (values.isEmpty()) return text
            // The longest first, so a secret that is part of another does not break it up, and in one pass, so a reference just written is left whole.
            val nameOf = values.flatMap { (name, value) -> formsOf(value).map { it to name } }.toMap()
            val forms = Regex(nameOf.keys.sortedByDescending(String::length).joinToString("|") { Regex.escape(it) })
            return forms.replace(text) { found -> reference(nameOf.getValue(found.value)) }
        }

        fun reference(name: String): String = "{{secret:$name}}"

        /** A legal name made from [wanted]: `api-key` is `API_KEY`. */
        fun nameFrom(wanted: String): String =
            wanted.uppercase().map { if (it in 'A'..'Z' || it in '0'..'9') it else '_' }.joinToString("").trim('_').dropWhile { it !in 'A'..'Z' }
                .take(MAX_NAME).trimEnd('_').ifEmpty { "SECRET" }

        /** The secrets [element] refers to, in any string value at any depth. A reference used as a name in an object is only text. */
        fun namesIn(element: JsonElement): Set<String> = when (element) {
            is JsonObject -> element.values.flatMap(::namesIn).toSet()
            is JsonArray -> element.flatMap(::namesIn).toSet()
            is JsonPrimitive -> if (element.isString) REFERENCE.findAll(element.content).map { it.groupValues[1] }.toSet() else emptySet()
        }

        /** The credential store's account for a secret. No [McpServerConfig.id] starts this way, and it is a legal file name everywhere. */
        private fun accountOf(name: String) = "secret.$name"

        private fun noteOf(text: String) = text.map { if (it.code < 32 || it.code == 127) ' ' else it }.joinToString("").trim().take(MAX_NOTE)

        private fun filled(element: JsonElement, values: Map<String, String>): JsonElement = when (element) {
            is JsonObject -> JsonObject(element.mapValues { (_, value) -> filled(value, values) })
            is JsonArray -> JsonArray(element.map { filled(it, values) })
            is JsonPrimitive ->
                if (element.isString) JsonPrimitive(REFERENCE.replace(element.content) { values[it.groupValues[1]] ?: it.value }) else element
        }

        @OptIn(ExperimentalEncodingApi::class)
        private fun formsOf(value: String): Set<String> {
            val bytes = value.encodeToByteArray()
            val percent = bytes.joinToString("") { byte ->
                val c = (byte.toInt() and 0xff).toChar()
                if (c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c in "-._~") c.toString()
                else "%" + c.code.toString(16).uppercase().padStart(2, '0')
            }
            return setOf(
                value,
                JsonPrimitive(value).toString().removeSurrounding("\""),
                percent,
                Base64.Default.encode(bytes).trimEnd('='),
                Base64.UrlSafe.encode(bytes).trimEnd('='),
            )
        }
    }
}
