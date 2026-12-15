package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.setup_note_compute_relay_moved
import com.hereliesaz.geministrator.resources.setup_note_compute_relay_needs_token
import com.hereliesaz.geministrator.resources.setup_note_compute_relay_not_secure
import com.hereliesaz.geministrator.resources.setup_note_compute_unreadable
import com.hereliesaz.geministrator.resources.setup_note_local_models
import com.hereliesaz.geministrator.resources.setup_note_model_endpoint_added
import com.hereliesaz.geministrator.resources.setup_note_model_endpoint_moves
import com.hereliesaz.geministrator.resources.setup_note_model_endpoint_not_secure
import com.hereliesaz.geministrator.resources.setup_note_not_json
import com.hereliesaz.geministrator.resources.setup_note_not_layout
import com.hereliesaz.geministrator.resources.setup_note_not_theme
import com.hereliesaz.geministrator.resources.setup_note_remote_relay
import com.hereliesaz.geministrator.resources.setup_note_remote_relay_not_secure
import com.hereliesaz.geministrator.resources.setup_note_unreadable_memory
import com.hereliesaz.geministrator.resources.setup_note_unreadable_models
import com.hereliesaz.geministrator.resources.setup_note_unreadable_pins
import com.hereliesaz.geministrator.memory.MemoryLayerSettings
import com.hereliesaz.geministrator.memory.MemoryLayerSettingsStore
import com.hereliesaz.geministrator.persistence.PersistenceSnapshot
import com.hereliesaz.geministrator.persistence.SettingsWorkflowPersistence
import com.hereliesaz.geministrator.persistence.WorkflowPersistence
import com.hereliesaz.geministrator.persistence.migrate
import com.russhwolf.settings.Settings
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * The platform's credential stores as the setup file sees them. Android and desktop wrap their own
 * Keystore/Keychain stores; a platform without one passes null and its setup files carry no secrets.
 */
interface SetupSecretStore {
    fun read(): SetupSecrets

    /**
     * Writes every value present in [secrets] through the real stores, replacing the value for the
     * same id and leaving other ids alone, then reloads whatever the host derived from them (the
     * provider registry), so imported providers register immediately.
     */
    fun write(secrets: SetupSecrets)

    /**
     * The relay a pairing in [secrets] would move this device to, when [write] leaves it out because the device
     * is already paired with another relay; null otherwise. The import summary offers it to the keeper.
     */
    fun heldRelayChange(secrets: SetupSecrets): String? = null

    /**
     * Whether this host keeps a remote-relay pairing at all (Android does; the remote host service is its own). A host that
     * does not never has a pairing to hold, move or confirm, so the import summary must not say one was imported.
     */
    val storesRemotePairing: Boolean get() = true

    /** Applies the pairing [heldRelayChange] named, after the keeper confirmed it on the import summary. */
    fun confirmRelayChange(secrets: SetupSecrets) {}
}

/** A change an import held back until the keeper confirms it on the summary. */
class HeldSetupChange(
    /** The relay the file would move the pairing to. */
    val relayUrl: String,
    val confirm: () -> Unit,
)

/** What an import wrote, for the summary shown afterwards. */
/** Something an import left out or changed, as a kind with its details, said in the person's language by [SetupNoteKind.words]. */
data class SetupNote(val kind: SetupNoteKind, val a: String = "", val b: String = "", val c: String = "")

enum class SetupNoteKind(val words: org.jetbrains.compose.resources.StringResource) {
    LocalModelsDropped(Res.string.setup_note_local_models),
    RemoteRelayNotSecure(Res.string.setup_note_remote_relay_not_secure),
    NotLayout(Res.string.setup_note_not_layout),
    NotTheme(Res.string.setup_note_not_theme),
    UnreadableMemory(Res.string.setup_note_unreadable_memory),
    UnreadablePins(Res.string.setup_note_unreadable_pins),
    UnreadableModels(Res.string.setup_note_unreadable_models),
    NotJson(Res.string.setup_note_not_json),
    ComputeUnreadable(Res.string.setup_note_compute_unreadable),
    ComputeRelayNotSecure(Res.string.setup_note_compute_relay_not_secure),
    ComputeRelayNeedsToken(Res.string.setup_note_compute_relay_needs_token),
    ModelEndpointNotSecure(Res.string.setup_note_model_endpoint_not_secure),
    ModelEndpointMoves(Res.string.setup_note_model_endpoint_moves),
    RemoteRelay(Res.string.setup_note_remote_relay),
    ComputeRelayMoved(Res.string.setup_note_compute_relay_moved),
    ModelEndpointAdded(Res.string.setup_note_model_endpoint_added),
}

data class SetupImportSummary(
    val projects: Int,
    val definitions: Int,
    val roles: Int,
    val settings: Int,
    val providers: Int,
    val repositories: Int,
    val computeToken: Boolean,
    val remoteRelay: Boolean,
    /** Settings the file carried that were not imported, each with the reason. */
    val skipped: List<SetupNote> = emptyList(),
    /** Network destinations the import changed (old to new), shown so a changed relay or endpoint is seen. */
    val destinationChanges: List<SetupNote> = emptyList(),
    /** A pairing relay change the file asked for, held until the keeper confirms it on the summary. */
    val held: HeldSetupChange? = null,
)

/**
 * Collects and applies the plain part of a setup file. Only setup is touched: workflow runs,
 * events, artifacts, approval gates, memory contents and UI drafts are neither read nor written.
 * Imports merge: an imported project, definition, role or setting replaces the one with the same
 * id or key, and everything the file does not mention is left alone.
 */
class SetupFileTransfer(
    private val persistence: WorkflowPersistence,
    private val settings: Settings = Settings(),
    private val inferenceSettings: Settings = persistence.inferenceSettings,
) {
    suspend fun collect(crashReportingEnabled: Boolean?): SetupFileContents {
        return SetupFileContents(
            projects = persistence.projects.all(),
            definitions = persistence.definitions.all(),
            roles = persistence.roles.all(),
            settings = settings.keys
                .filter(::isSetupSettingsKey)
                .sorted()
                .mapNotNull { key -> settings.getStringOrNull(key)?.let { key to it } }
                .toMap(),
            inferenceRegistrations = inferenceSettings.getStringOrNull(INFERENCE_STATE_KEY)
                ?.let { raw -> runCatching { inferenceRegistrationsOf(json.parseToJsonElement(raw).jsonObject) }.getOrNull() }
                ?.toString(),
            crashReportingEnabled = crashReportingEnabled,
        )
    }

    /**
     * Validates everything first (schema migration, inference JSON), then writes. A file that fails
     * validation writes nothing.
     */
    suspend fun apply(contents: SetupFileContents, secrets: SetupSecrets = SetupSecrets()): SetupImportSummary {
        if (contents.workflowSchemaVersion > SettingsWorkflowPersistence.CURRENT_SCHEMA_VERSION) {
            throw SetupFileException(
                SetupFileFailure.UnsupportedVersion,
                "Setup file workflow schema ${contents.workflowSchemaVersion} is not supported",
            )
        }
        val workflow = migrate(
            PersistenceSnapshot(
                version = contents.workflowSchemaVersion,
                projects = contents.projects,
                definitions = contents.definitions,
                roles = contents.roles,
            ),
        )
        // Every setting is checked against what its owning store accepts. A file is untrusted: it must not
        // point a credentialed destination somewhere new, replace trust anchors, or install another
        // device's absolute model paths.
        val skipped = mutableListOf<SetupNote>()
        val destinationChanges = mutableListOf<SetupNote>()
        val importedSettings = linkedMapOf<String, String>()
        contents.settings.filterKeys(::isSetupSettingsKey).forEach { (key, value) ->
            val vetted = vetSetting(key, value, secrets, skipped, destinationChanges)
            if (vetted != null) importedSettings[key] = vetted
        }
        val importedInference = contents.inferenceRegistrations?.let { raw ->
            runCatching { inferenceRegistrationsOf(json.parseToJsonElement(raw).jsonObject) }.getOrElse { failure ->
                throw SetupFileException(SetupFileFailure.NotASetupFile, "Setup file inference data is unreadable: ${failure.detail()}", failure)
            }
        }?.let { registrations ->
            val models = (registrations["models"] as? JsonArray).orEmpty()
            val local = models.filter { model ->
                val path = (model as? JsonObject)?.get("artifactPath")
                path != null && path !is kotlinx.serialization.json.JsonNull
            }
            if (local.isEmpty()) {
                registrations
            } else {
                skipped += SetupNote(SetupNoteKind.LocalModelsDropped, local.size.toString())
                JsonObject(registrations + ("models" to JsonArray(models.filterNot { it in local })))
            }
        }

        // The remote pairing names a relay the phone will dial: it is shown like any other changed
        // destination, and a relay that is not https is reported as not applied.
        secrets.remoteRelayPairing?.let { stored ->
            val relay = runCatching {
                (json.parseToJsonElement(stored).jsonObject["relay"] as? kotlinx.serialization.json.JsonPrimitive)?.content
            }.getOrNull()
            if (relay == null || !relay.trim().lowercase().startsWith("https://")) {
                skipped += SetupNote(SetupNoteKind.RemoteRelayNotSecure)
            } else {
                destinationChanges += SetupNote(SetupNoteKind.RemoteRelay, relay)
            }
        }

        // Roles and definitions before projects, so a project never points at a missing workflow.
        workflow.roles.forEach { persistence.roles.put(it) }
        workflow.definitions.forEach { persistence.definitions.put(it) }
        workflow.projects.forEach { persistence.projects.put(it) }
        importedSettings.forEach { (key, value) -> settings.putString(key, value) }
        importedInference?.let(::mergeInferenceRegistrations)
        if (GROUND_KEY in importedSettings) Azphalt.reloadGround()

        return SetupImportSummary(
            projects = workflow.projects.size,
            definitions = workflow.definitions.size,
            roles = workflow.roles.size,
            settings = importedSettings.size + if (importedInference != null) 1 else 0,
            providers = 0,
            repositories = 0,
            computeToken = false,
            remoteRelay = false,
            skipped = skipped,
            destinationChanges = destinationChanges,
        )
    }

    /** The value to write for [key], or null (with a reason in [skipped]) when it must not be imported. */
    private fun vetSetting(
        key: String,
        value: String,
        secrets: SetupSecrets,
        skipped: MutableList<SetupNote>,
        destinationChanges: MutableList<SetupNote>,
    ): String? {
        fun skip(kind: SetupNoteKind): String? {
            skipped += SetupNote(kind, key)
            return null
        }
        return when {
            key.startsWith(TERRARIUM_LAYOUT_PREFIX) ->
                value.takeIf { v -> v.contains(',') && v.split(',', limit = 3).take(2).all { it.toFloatOrNull() != null } }
                    ?: skip(SetupNoteKind.NotLayout)
            key == GROUND_KEY -> value.takeIf { it.length <= 64 && it.none(Char::isISOControl) } ?: skip(SetupNoteKind.NotTheme)
            key == MemoryLayerSettingsStore.DEFAULT_KEY ->
                value.takeIf { runCatching { json.decodeFromString(MemoryLayerSettings.serializer(), it) }.isSuccess }
                    ?: skip(SetupNoteKind.UnreadableMemory)
            key == COMPUTE_KEY -> vetComputeConfiguration(value, secrets, skipped, destinationChanges)
            key == PINS_KEY -> mergePins(value) ?: skip(SetupNoteKind.UnreadablePins)
            key == com.hereliesaz.geministrator.azphalt.StoreLlmProviders.STORAGE_KEY ->
                mergeInstalledLlms(value, skipped, destinationChanges) ?: skip(SetupNoteKind.UnreadableModels)
            else -> value.takeIf { runCatching { json.parseToJsonElement(it) }.isSuccess } ?: skip(SetupNoteKind.NotJson)
        }
    }

    private fun vetComputeConfiguration(
        value: String,
        secrets: SetupSecrets,
        skipped: MutableList<SetupNote>,
        destinationChanges: MutableList<SetupNote>,
    ): String? {
        val serializer = com.hereliesaz.geministrator.distributed.DistributedComputeConfiguration.serializer()
        val incoming = runCatching { json.decodeFromString(serializer, value) }.getOrNull()
        if (incoming == null) {
            skipped += SetupNote(SetupNoteKind.ComputeUnreadable, COMPUTE_KEY)
            return null
        }
        val current = settings.getStringOrNull(COMPUTE_KEY)?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() }
        if (incoming.relayUrl.isNotBlank() && !com.hereliesaz.geministrator.net.CleartextPolicy.allowsSecret(incoming.relayUrl)) {
            skipped += SetupNote(SetupNoteKind.ComputeRelayNotSecure, COMPUTE_KEY)
            return null
        }
        val moves = incoming.relayUrl.isNotBlank() && incoming.relayUrl != current?.relayUrl
        // The pool token is sent to the relay. A relay from a file applies only together with the token the
        // same file carries, so a token already on this device is never sent to a destination a file chose.
        if (moves && secrets.distributedComputeToken == null) {
            skipped += SetupNote(SetupNoteKind.ComputeRelayNeedsToken, COMPUTE_KEY, incoming.relayUrl)
            return null
        }
        if (moves) {
            destinationChanges += SetupNote(SetupNoteKind.ComputeRelayMoved, current?.relayUrl?.ifBlank { null } ?: "(none)", incoming.relayUrl)
        }
        return value
    }

    private fun mergePins(value: String): String? {
        val serializer = kotlinx.serialization.builtins.MapSerializer(
            String.serializer(),
            String.serializer(),
        )
        val incoming = runCatching { json.decodeFromString(serializer, value) }.getOrNull() ?: return null
        val existing = settings.getStringOrNull(PINS_KEY)
            ?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() }
            .orEmpty()
        // A pin is a trust anchor: a file may add pins for packages not pinned here, never replace one.
        return json.encodeToString(serializer, incoming.filterValues(String::isNotBlank) + existing)
    }

    private fun mergeInstalledLlms(
        value: String,
        skipped: MutableList<SetupNote>,
        destinationChanges: MutableList<SetupNote>,
    ): String? {
        val serializer = kotlinx.serialization.builtins.ListSerializer(com.hereliesaz.geministrator.azphalt.InstalledStoreLlm.serializer())
        val incoming = runCatching { json.decodeFromString(serializer, value) }.getOrNull() ?: return null
        val existing = settings.getStringOrNull(com.hereliesaz.geministrator.azphalt.StoreLlmProviders.STORAGE_KEY)
            ?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() }
            .orEmpty()
        val accepted = incoming.filter { entry ->
            val local = existing.firstOrNull { it.packageId == entry.packageId }
            when {
                !com.hereliesaz.geministrator.net.CleartextPolicy.allowsSecret(entry.baseUrl) -> {
                    skipped += SetupNote(SetupNoteKind.ModelEndpointNotSecure, entry.packageId, entry.baseUrl)
                    false
                }
                local != null && local.baseUrl != entry.baseUrl -> {
                    skipped += SetupNote(SetupNoteKind.ModelEndpointMoves, entry.packageId, local.baseUrl, entry.baseUrl)
                    false
                }
                else -> true
            }
        }
        accepted.filter { entry -> existing.none { it.packageId == entry.packageId } }
            .forEach { destinationChanges += SetupNote(SetupNoteKind.ModelEndpointAdded, it.packageId, it.baseUrl) }
        val kept = existing.filterNot { old -> accepted.any { it.packageId == old.packageId } }
        return json.encodeToString(serializer, (kept + accepted).sortedBy { it.packageId })
    }

    private fun mergeInferenceRegistrations(imported: JsonObject) {
        val existing = inferenceSettings.getStringOrNull(INFERENCE_STATE_KEY)
            ?.let { runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull() }
            ?: JsonObject(emptyMap())
        val merged = existing.toMutableMap()
        if ("version" !in merged) imported["version"]?.let { merged["version"] = it }
        INFERENCE_REGISTRATION_IDS.forEach { (listKey, idKey) ->
            val incoming = (imported[listKey] as? JsonArray).orEmpty()
            if (incoming.isEmpty()) return@forEach
            val incomingIds = incoming.mapNotNull { it.idOf(idKey) }.toSet()
            val kept = (existing[listKey] as? JsonArray).orEmpty().filterNot { it.idOf(idKey) in incomingIds }
            merged[listKey] = JsonArray(kept + incoming)
        }
        inferenceSettings.putString(INFERENCE_STATE_KEY, JsonObject(merged).toString())
    }

    companion object {
        /** The memory-layer settings a file carries, for hosts that hold them in a live controller. */
        fun importedMemorySettings(contents: SetupFileContents): MemoryLayerSettings? =
            contents.settings[MemoryLayerSettingsStore.DEFAULT_KEY]?.let { raw ->
                runCatching { json.decodeFromString(MemoryLayerSettings.serializer(), raw) }.getOrNull()
            }

        internal fun isSetupSettingsKey(key: String): Boolean =
            key in SETUP_SETTINGS_KEYS || key.startsWith(TERRARIUM_LAYOUT_PREFIX)

        private val json = Json {
            encodeDefaults = true
            ignoreUnknownKeys = true
        }
    }
}

private const val GROUND_KEY = "aive.appearance.ground.v1"
private const val PINS_KEY = "aive.azphalt.publisher-pins.v1"
private const val COMPUTE_KEY = "aive.distributed-compute.configuration.v1"
private const val INFERENCE_STATE_KEY = "aive.inference.fabric.v1"
private const val TERRARIUM_LAYOUT_PREFIX = "aive.terrarium.layout.v1."

/**
 * Settings keys that hold setup, each owned by its store: theme ground, memory layer settings,
 * distributed compute configuration (its token is a secret, kept elsewhere), add-on installs,
 * authored workflows, Azphalt installs, publisher pins and installed Store models.
 */
internal val SETUP_SETTINGS_KEYS: Set<String> = setOf(
    GROUND_KEY,
    MemoryLayerSettingsStore.DEFAULT_KEY,
    com.hereliesaz.geministrator.distributed.SettingsDistributedComputeConfigurationStore.DEFAULT_STORAGE_KEY,
    "addon_state",
    "aive.workflows.authored.v1",
    "aive.azphalt.installed-workflows.v1",
    "aive.azphalt.publisher-pins.v1",
    "aive.azphalt.installed-llms.v1",
)

/** Inference registration lists and the field that identifies an entry; records are run history. */
private val INFERENCE_REGISTRATION_IDS = listOf(
    "models" to "logicalModelId",
    "agents" to "providerId",
    "data" to "dataId",
)

private fun inferenceRegistrationsOf(state: JsonObject): JsonObject = JsonObject(
    buildMap {
        state["version"]?.let { put("version", it) }
        INFERENCE_REGISTRATION_IDS.forEach { (listKey, _) -> state[listKey]?.let { put(listKey, it) } }
    },
)

private fun kotlinx.serialization.json.JsonElement.idOf(idKey: String): String? =
    ((this as? JsonObject)?.get(idKey) as? JsonPrimitive)?.contentOrNull

private fun JsonArray?.orEmpty(): List<kotlinx.serialization.json.JsonElement> = this ?: emptyList()

/** Builds and encrypts a setup file off the main thread (PBKDF2 takes a moment). */
internal suspend fun exportSetupFile(
    persistence: WorkflowPersistence,
    secretStore: SetupSecretStore?,
    crashReportingEnabled: Boolean?,
    passphrase: String,
): String {
    val contents = SetupFileTransfer(persistence).collect(crashReportingEnabled)
    val secrets = secretStore?.read() ?: SetupSecrets()
    return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
        SetupFileCodec.encode(contents, secrets, passphrase, kotlin.time.Clock.System.now().toEpochMilliseconds())
    }
}

/**
 * Decrypts and validates [encoded] first; a wrong passphrase, foreign file or newer format throws
 * [SetupFileException] with nothing written. Then writes the plain part, the credentials (through
 * [secretStore], which rebuilds the provider registry) and the settings held by live objects.
 */
internal suspend fun importSetupFile(
    persistence: WorkflowPersistence,
    secretStore: SetupSecretStore?,
    encoded: String,
    passphrase: String,
    onCrashReportingChange: ((Boolean) -> Unit)?,
    memoryLayer: com.hereliesaz.geministrator.memory.MemoryLayerController?,
): SetupImportSummary =
    applyDecodedSetupFile(persistence, secretStore, decodeSetupFile(encoded, passphrase), onCrashReportingChange, memoryLayer)

/** The first half of an import: decrypts and validates [encoded]; throws [SetupFileException] with nothing written. */
internal suspend fun decodeSetupFile(encoded: String, passphrase: String): DecodedSetupFile =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
        SetupFileCodec.decode(encoded, passphrase)
    }

/**
 * The memory stages [decoded] would send to a hosted model they do not use now. A file can switch memory work to a hosted source with no
 * other sign, so the screen tells the keeper before [applyDecodedSetupFile] writes anything.
 */
internal fun hostedMemoryStagesOf(
    decoded: DecodedSetupFile,
    memoryLayer: com.hereliesaz.geministrator.memory.MemoryLayerController?,
): List<com.hereliesaz.geministrator.memory.MemoryMicroAgentRole> =
    com.hereliesaz.geministrator.memory.newHostedMemoryStages(
        SetupFileTransfer.importedMemorySettings(decoded.contents),
        memoryLayer?.settings?.value,
    )

/** The second half of an import: writes the plain part, the sealed keys' contents and the settings held by live objects. */
internal suspend fun applyDecodedSetupFile(
    persistence: WorkflowPersistence,
    secretStore: SetupSecretStore?,
    decoded: DecodedSetupFile,
    onCrashReportingChange: ((Boolean) -> Unit)?,
    memoryLayer: com.hereliesaz.geministrator.memory.MemoryLayerController?,
): SetupImportSummary {
    val secrets = decoded.secrets
    val summary = SetupFileTransfer(persistence).apply(decoded.contents, secrets)
    // Read before writing: write() leaves a pairing for another relay alone, and the keeper may confirm it.
    val heldRelay = secretStore?.heldRelayChange(secrets)
    secretStore?.write(secrets)
    decoded.contents.crashReportingEnabled?.let { onCrashReportingChange?.invoke(it) }
    SetupFileTransfer.importedMemorySettings(decoded.contents)?.let { imported ->
        memoryLayer?.updateSettings { imported }
    }
    if (secretStore == null) return summary
    return summary.copy(
        providers = secrets.providerCredentials.size,
        repositories = secrets.repositoryCredentials.size,
        computeToken = secrets.distributedComputeToken != null,
        remoteRelay = secretStore.storesRemotePairing && secrets.remoteRelayPairing != null && heldRelay == null,
        held = heldRelay?.let { relay -> HeldSetupChange(relay) { secretStore.confirmRelayChange(secrets) } },
    )
}
