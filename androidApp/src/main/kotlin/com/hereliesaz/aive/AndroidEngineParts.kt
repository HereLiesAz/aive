package com.hereliesaz.aive

import com.hereliesaz.geministrator.commands.CommandMcpServer
import java.io.File
import com.hereliesaz.geministrator.unpackAppDocs
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import android.content.Context
import com.hereliesaz.geministrator.ProviderCatalog
import com.hereliesaz.geministrator.ProviderEnablement
import com.hereliesaz.geministrator.RepositoryServiceCatalog
import com.hereliesaz.geministrator.domain.RepositorySource
import com.hereliesaz.geministrator.mcp.AgentSecrets
import com.hereliesaz.geministrator.mcp.McpToolSource
import com.hereliesaz.geministrator.memory.MemoryRuntimeBridge
import com.hereliesaz.geministrator.persistence.AndroidWorkflowPersistence
import com.hereliesaz.geministrator.providers.AgentProvider
import com.hereliesaz.geministrator.providers.llm.GoogleAiModeHost
import com.hereliesaz.geministrator.providers.llm.HostedImageGenerationExecutorIntegration
import com.hereliesaz.geministrator.providers.llm.LlmApiKeyProvider
import com.hereliesaz.geministrator.providers.llm.NodeCharacterImagePipelineExecutorIntegration
import com.hereliesaz.geministrator.providers.llm.StoreNodeCharacterRigPipelineExecutorIntegration
import com.hereliesaz.geministrator.providers.llm.WebSessionHost
import com.hereliesaz.geministrator.retrieval.ContextChunkSource
import com.hereliesaz.geministrator.retrieval.GitHubRepositoryChunkSource
import com.hereliesaz.geministrator.retrieval.GitLabRepositoryChunkSource
import com.hereliesaz.geministrator.retrieval.JGitRepositoryReader
import com.hereliesaz.geministrator.retrieval.LocalRepositoryChunkSource
import com.hereliesaz.geministrator.telemetry.TraceHeaderVaults
import com.hereliesaz.geministrator.workflow.GitHubTokenProvider
import com.hereliesaz.geministrator.workflow.McpActionAttemptJournal
import com.hereliesaz.geministrator.workflow.McpActionExecutorIntegration
import com.hereliesaz.geministrator.workflow.RepositoryServiceTokenProvider
import com.hereliesaz.geministrator.workflow.RoleSurfaceRuntimeRegistry
import com.hereliesaz.geministrator.workflow.TaskExecutorIntegrationRegistry
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout

/** What a swarm runs on, made the same way for the open app ([MainActivity]) and for a swarm started while it is closed ([ClosedAppSwarms]). */

/** What the shared code reads from this device, set before anything opens the store of runs. Setting it again changes nothing. */
internal fun installAndroidHosts(context: Context) {
    val app = context.applicationContext
    // Before anything opens the workflow store (WorkflowPersistenceFactory.durable).
    AndroidWorkflowPersistence.install(app)
    // The app's documentation, in a folder agents may read without asking.
    CoroutineScope(Dispatchers.IO).launch { unpackAppDocs(File(app.filesDir, "aive/app-docs")) }
    // Gemini in Google Search needs a browser view; this device has one (a Source the keeper adds on purpose).
    GoogleAiModeHost.install(AndroidAiModeBrowser(app))
    // Claude, ChatGPT and Gemini through the keeper's own signed-in account (docs/Web-Sessions.md): sign-in window, Keystore-sealed session, unseen WebView.
    WebSessionHost.install(AndroidWebSessions(app, AndroidProviderCredentialStore(app)))
    TraceHeaderVaults.installed = AndroidTraceHeaderVault(AndroidProviderCredentialStore(app))
}

/** OkHttp, not CIO: the platform's TLS stack and system trust, which CIO's own TLS implementation does not use. */
internal fun androidHttpClient() = HttpClient(OkHttp) {
    install(HttpTimeout) {
        // Model archives can be hundreds of megabytes on mobile networks. Individual
        // socket stalls still fail quickly enough to resume from the retained partial.
        requestTimeoutMillis = 30L * 60L * 1000L
        connectTimeoutMillis = 30_000L
        socketTimeoutMillis = 120_000L
    }
}

/** The vendor CLIs the keeper turned on; none where this build has no Linux runtime. */
internal fun androidCliProviders(
    linux: AndroidProcessLinux,
    repositoryCredentials: Map<String, String>,
    secrets: AgentSecrets,
    commands: CommandMcpServer? = null,
): List<AgentProvider> {
    val runtime = linux.runtime ?: return emptyList()
    val agents = linux.agents ?: return emptyList()
    return configuredAndroidCliProviders(linux.settings, runtime, agents, secrets, linux.oneRunKits, commands) { source ->
        // The repository token reaches a clone only when the keeper turned on Passing keys for that CLI.
        when (source) {
            RepositorySource.GitHub -> repositoryCredentials.cleanKey(RepositoryServiceCatalog.GITHUB_ID)
            RepositorySource.GitLab -> repositoryCredentials.cleanKey(RepositoryServiceCatalog.GITLAB_ID)
            RepositorySource.Local -> null
        }
    }
}

/** Every executor a run on this device can use, but for the ones shared with other devices. */
internal fun androidRunIntegrations(
    context: Context,
    credentials: Map<String, String>,
    repositoryCredentials: Map<String, String>,
    httpClient: HttpClient,
    roleSurfaceRuntime: RoleSurfaceRuntimeRegistry,
    localRepositories: AndroidLocalRepositoryStore,
    mcpTools: McpToolSource,
): TaskExecutorIntegrationRegistry {
    val configured = configuredAndroidExecutorIntegrations(
        context = context,
        repositoryCredentials = repositoryCredentials,
        httpClient = httpClient,
        roleSurfaceRuntime = roleSurfaceRuntime,
        localRepositories = localRepositories,
    )
    val imageIntegrations = configured.withPriorityIntegration(
        HostedImageGenerationExecutorIntegration(
            falKey = { credentials.cleanKey(ProviderCatalog.FAL_ID) },
            hordeKey = { credentials.cleanKey(ProviderCatalog.AI_HORDE_ID)?.takeUnless { it == ProviderCatalog.ANONYMOUS_CREDENTIAL } },
            // Sources and tools' In use switch: a Source switched off runs no image task.
            enabled = { ProviderEnablement.isEnabled(it) },
        ),
    )
    val keyed = credentials.cleanKey(ProviderCatalog.OPENAI_ID)?.let { key ->
        imageIntegrations
            .withPriorityIntegration(NodeCharacterImagePipelineExecutorIntegration(apiKeyProvider = LlmApiKeyProvider { key }))
            .withPriorityIntegration(StoreNodeCharacterRigPipelineExecutorIntegration(apiKeyProvider = LlmApiKeyProvider { key }))
    } ?: imageIntegrations
    // Replays a habit made of an agent's own MCP call, with no model call, through the MCP host's own consent.
    return keyed.withIntegration(
        McpActionExecutorIntegration(
            source = { mcpTools },
            body = { workflowId, address -> MemoryRuntimeBridge.actionBodyReader?.invoke(workflowId, address) },
            attempts = McpActionAttemptJournal.durable(),
        ),
    )
}

/** Where agents retrieve relevant files from: imported local folders always; GitHub and GitLab repositories once an account is linked. */
internal fun androidChunkSources(repositoryCredentials: Map<String, String>, httpClient: HttpClient): List<ContextChunkSource> = buildList {
    add(LocalRepositoryChunkSource(JGitRepositoryReader))
    repositoryCredentials.cleanKey(RepositoryServiceCatalog.GITHUB_ID)?.let { token ->
        add(GitHubRepositoryChunkSource(GitHubTokenProvider { token }, httpClient))
    }
    repositoryCredentials.cleanKey(RepositoryServiceCatalog.GITLAB_ID)?.let { token ->
        add(GitLabRepositoryChunkSource(RepositoryServiceTokenProvider { token }, httpClient))
    }
}
