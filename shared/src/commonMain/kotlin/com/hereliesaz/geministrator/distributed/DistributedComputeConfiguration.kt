package com.hereliesaz.geministrator.distributed

import com.russhwolf.settings.Settings
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class DistributedComputeConfiguration(
    val relayUrl: String = "",
    val poolId: String = "",
    val nodeId: String = "",
    val displayName: String = "",
    val sharingEnabled: Boolean = false,
    val maxParallelLeases: Int = 1,
    val allowMeteredNetwork: Boolean = false,
    val requireExternalPower: Boolean = false,
    /**
     * The devices paired with this one: node id to the pairing code the user confirmed. Tasks are sealed for them alone and taken from them
     * alone (docs/architecture/COMPUTE_RELAY_E2E.md); none until the user pairs one.
     */
    val pairedNodes: Map<String, String> = emptyMap(),
    /** The invite code another enrolled device showed for this one. It works once and for minutes, so it is no secret worth a keystore. */
    val invite: String = "",
) {
    init {
        require(maxParallelLeases >= 1) { "maxParallelLeases must be at least 1" }
    }

    val configured: Boolean
        get() = relayUrl.isNotBlank() &&
            poolId.isNotBlank() &&
            nodeId.isNotBlank() &&
            displayName.isNotBlank()
}

interface DistributedComputeConfigurationStore {
    fun read(): DistributedComputeConfiguration
    fun write(configuration: DistributedComputeConfiguration)
    fun clear()
}

class SettingsDistributedComputeConfigurationStore(
    private val settings: Settings = Settings(),
    private val storageKey: String = DEFAULT_STORAGE_KEY,
    private val json: Json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    },
) : DistributedComputeConfigurationStore {
    override fun read(): DistributedComputeConfiguration {
        val encoded = settings.getStringOrNull(storageKey) ?: return DistributedComputeConfiguration()
        return runCatching {
            json.decodeFromString<DistributedComputeConfiguration>(encoded)
        }.getOrDefault(DistributedComputeConfiguration())
    }

    override fun write(configuration: DistributedComputeConfiguration) {
        settings.putString(
            storageKey,
            json.encodeToString(DistributedComputeConfiguration.serializer(), configuration),
        )
    }

    override fun clear() {
        settings.remove(storageKey)
    }

    companion object {
        const val DEFAULT_STORAGE_KEY: String = "aive.distributed-compute.configuration.v1"
    }
}

data class DistributedComputeUiState(
    val configuration: DistributedComputeConfiguration = DistributedComputeConfiguration(),
    val tokenConfigured: Boolean = false,
    val connected: Boolean = false,
    val onlineNodes: List<ComputeNodeDescriptor> = emptyList(),
    val lastError: String? = null,
    /** Every node enrolled with the pool, as the relay reports them; the keeper can revoke any but this one. */
    val enrolledNodes: List<EnrolledComputeNode> = emptyList(),
    /** This device's pairing code, computed from its own keys (never from what the relay reports); null while it has no pool identity. */
    val ownPairingCode: String? = null,
    /** This device's own identity was revoked by another pool member. */
    val revoked: Boolean = false,
    /** Whether this host keeps the pool owner's token in the app (Android); the others read it from the environment. Shows the owner-token field in the relay row. */
    val ownerTokenSettable: Boolean = false,
    val ownerTokenConfigured: Boolean = false,
    /** Stores the owner's token (the one that revokes other devices and re-enrols a revoked one). */
    val onSaveOwnerToken: (String) -> Unit = {},
    /** The relay will not enrol this device until it brings an invite or the owner's token. */
    val needsInvite: Boolean = false,
    /** The code to type on a new device, after [onCreateInvite]; null while there is none. */
    val createdInvite: String? = null,
    /** Asks the relay to let one new device in. */
    val onCreateInvite: () -> Unit = {},
) {
    val ready: Boolean
        get() = configuration.configured && tokenConfigured
}
