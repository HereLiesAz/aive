package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.DesktopComputeNodeSigner
import com.hereliesaz.geministrator.DesktopDistributedComputeCredentialStore
import com.hereliesaz.geministrator.DesktopDistributedComputeSession
import com.hereliesaz.geministrator.RepositoryServiceCatalog
import com.hereliesaz.geministrator.distributed.DistributedComputeConfiguration
import com.hereliesaz.geministrator.distributed.SettingsComputeNodeEnrolmentLedger
import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.isUsableRelayUrl
import com.hereliesaz.geministrator.workflow.TaskExecutorIntegrationRegistry
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import java.io.File
import java.util.UUID

/**
 * The compute pool `aive serve` joins, read from the environment (docs/CLI.md, "Compute pool"). Off unless `AIVE_COMPUTE=1`:
 * the desktop app's own pool settings are never read, so turning sharing on there does not turn it on here.
 */
data class HeadlessPoolSettings(
    val relayUrl: String,
    val poolId: String,
    val deviceName: String,
    val shareWork: Boolean,
    val requireExternalPower: Boolean,
    /** Node id to pairing code: the devices this engine sends tasks to and takes them from. */
    val pairedNodes: Map<String, String>,
    /** The code an enrolled device showed for this one; needed once, to join, unless the owner token is given. */
    val invite: String = "",
) {
    companion object {
        /** Null when the keeper has not switched distributed compute on; refuses a half-given or unsafe configuration. */
        fun fromEnvironment(env: Map<String, String>): HeadlessPoolSettings? {
            fun value(name: String) = env[name]?.trim()?.takeIf(String::isNotEmpty)
            if (value("AIVE_COMPUTE") != "1") return null
            val relayUrl = requireNotNull(value("AIVE_COMPUTE_RELAY_URL")) { "AIVE_COMPUTE=1 needs AIVE_COMPUTE_RELAY_URL" }
            require(isUsableRelayUrl(relayUrl)) { "AIVE_COMPUTE_RELAY_URL must be wss:// or https:// (ws:// and http:// only for localhost)" }
            return HeadlessPoolSettings(
                relayUrl = relayUrl,
                poolId = requireNotNull(value("AIVE_COMPUTE_POOL")) { "AIVE_COMPUTE=1 needs AIVE_COMPUTE_POOL" },
                deviceName = value("AIVE_COMPUTE_DEVICE_NAME") ?: "Aive headless",
                shareWork = value("AIVE_COMPUTE_SHARE") == "1",
                requireExternalPower = value("AIVE_COMPUTE_REQUIRE_EXTERNAL_POWER") == "1",
                pairedNodes = value("AIVE_COMPUTE_PAIRED_NODES")
                    ?.split(',')?.map(String::trim)?.filter(String::isNotEmpty)?.associate { entry ->
                        val nodeId = entry.substringBeforeLast('=', "").trim()
                        val code = entry.substringAfterLast('=').trim().uppercase()
                        require(nodeId.isNotEmpty() && code.isNotEmpty()) { "AIVE_COMPUTE_PAIRED_NODES needs nodeId=code entries, separated by commas" }
                        nodeId to code
                    }.orEmpty(),
                invite = value("AIVE_COMPUTE_INVITE").orEmpty(),
            )
        }
    }
}

/** This engine's membership of a pool: the desktop app's session, with its own node ID and key. Not connected until [session] is started. */
class HeadlessPoolMember(
    val configuration: DistributedComputeConfiguration,
    val session: DesktopDistributedComputeSession,
    /** Why this engine takes no work although the keeper asked it to, or null. */
    val notice: String?,
) : AutoCloseable {
    override fun close() = session.close()

    companion object {
        private const val NODE_ID = "aive.headless.compute.node-id"

        /**
         * A member for [settings]. The node ID and enrolment record are kept in [directory]; the signing key in the system store under
         * the headless engine's own account. Work is taken only when the keeper asked and there is something this engine may run.
         */
        fun create(
            settings: HeadlessPoolSettings,
            directory: File,
            env: Map<String, String>,
            integrations: TaskExecutorIntegrationRegistry,
            repositoryCredentials: Map<String, String>,
            trustedRepositories: List<RepositoryRef>,
            signer: () -> DesktopComputeNodeSigner = ::storedSigner,
            storedPoolToken: () -> String? = { DesktopDistributedComputeCredentialStore().readToken() },
        ): HeadlessPoolMember {
            val token = env["AIVE_RELAY_TOKEN"]?.trim()?.takeIf(String::isNotEmpty) ?: storedPoolToken()
            checkNotNull(token) { "AIVE_COMPUTE=1 needs the pool token: set AIVE_RELAY_TOKEN" }
            val local = FileSettings(File(directory, "compute.json"), readOnly = false)
            val nodeId = local.getStringOrNull(NODE_ID) ?: UUID.randomUUID().toString().also { local.putString(NODE_ID, it) }
            // Pool leases here are repository operations on repositories of this engine's own projects, and nothing else. One that
            // changes a repository runs only with an approval signed by the paired device that sent it.
            val hasCredential = RepositoryServiceCatalog.GITHUB_ID in repositoryCredentials || RepositoryServiceCatalog.GITLAB_ID in repositoryCredentials
            val kinds = if (hasCredential && trustedRepositories.isNotEmpty()) setOf("repository-operation") else emptySet()
            val notice = when {
                !settings.shareWork || kinds.isNotEmpty() -> null
                !hasCredential -> "Not taking work: set GITHUB_TOKEN or GITLAB_TOKEN."
                else -> "Not taking work: no project of this engine has a linked repository."
            }
            val configuration = DistributedComputeConfiguration(
                relayUrl = settings.relayUrl,
                poolId = settings.poolId,
                nodeId = nodeId,
                displayName = settings.deviceName,
                sharingEnabled = settings.shareWork && kinds.isNotEmpty(),
                requireExternalPower = settings.requireExternalPower,
                pairedNodes = settings.pairedNodes,
                invite = settings.invite,
            )
            val identity = signer()
            val session = DesktopDistributedComputeSession(
                configuration = configuration,
                token = token,
                baseIntegrations = integrations,
                supportedExecutorKinds = kinds,
                signer = identity,
                httpClient = HttpClient(CIO) { install(WebSockets) },
                trustedRepositories = { trustedRepositories },
                ownerToken = env["AIVE_RELAY_OWNER_TOKEN"]?.trim()?.takeIf(String::isNotEmpty),
                enrolmentLedger = SettingsComputeNodeEnrolmentLedger(local),
            )
            return HeadlessPoolMember(configuration, session, notice)
        }

        /** The engine's signing key from the system store, made on first use. A key that cannot be kept is refused: the relay would turn the next start away. */
        private fun storedSigner(): DesktopComputeNodeSigner {
            val store = DesktopDistributedComputeCredentialStore(
                account = "node-signing-key-headless",
                windowsFileName = "distributed-compute-headless-node-key.dpapi",
                readEnvironment = false,
            )
            val signer = DesktopComputeNodeSigner.loadOrCreate(store)
            check(store.notice == null) {
                "No system store can keep this engine's compute identity. Set AIVE_ALLOW_PLAINTEXT_SECRETS=1 to keep it in a plain preferences file."
            }
            return signer
        }
    }
}
