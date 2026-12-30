package com.hereliesaz.aive

import com.hereliesaz.aive.remote.AiveRelayHostState
import com.hereliesaz.aive.remote.AiveRemoteBridge
import com.hereliesaz.aive.remote.RemoteAccessController
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.result.contract.ActivityResultContracts
import android.content.Intent
import android.os.Bundle
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Modifier
import com.hereliesaz.geministrator.App
import com.hereliesaz.geministrator.PlatformAsk
import com.hereliesaz.geministrator.PlatformAskAction
import com.hereliesaz.geministrator.AzphaltMotion
import com.hereliesaz.geministrator.remote.RelayProtocol
import com.hereliesaz.geministrator.shouldReduceMotion
import com.hereliesaz.geministrator.CrashReportingSetting
import com.hereliesaz.geministrator.KeylessDefaults
import com.hereliesaz.geministrator.AppIntegrationAdapterLine
import com.hereliesaz.geministrator.LocalOrchestrationSpecialistSetting
import com.hereliesaz.geministrator.LocalOrchestrationSpecialistStatus
import com.hereliesaz.geministrator.OnDeviceSmallTaskPreference
import com.hereliesaz.geministrator.OnDeviceSmallTaskSetting
import com.hereliesaz.geministrator.ProviderCatalog
import com.hereliesaz.geministrator.ProviderEnablement
import com.hereliesaz.geministrator.SetupSecretStore
import com.hereliesaz.geministrator.SetupSecrets
import com.hereliesaz.geministrator.RemoteAccessSetting
import com.hereliesaz.geministrator.RemoteRepositoryDiscoveryClient
import com.hereliesaz.geministrator.RepositoryServiceCatalog
import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.distributed.DistributedComputeUiState
import com.hereliesaz.geministrator.distributed.SettingsDistributedComputeConfigurationStore
import com.hereliesaz.geministrator.providers.AgentProvider
import com.hereliesaz.geministrator.providers.onDeviceTextProviderOrNull
import com.hereliesaz.geministrator.orchestration.AppIntegrationInstallState
import com.hereliesaz.geministrator.orchestration.OrchestrationQuestion
import com.hereliesaz.geministrator.providers.llm.AnthropicProvider
import com.hereliesaz.geministrator.providers.llm.GeminiProvider
import com.hereliesaz.geministrator.providers.llm.GitLabWorkspaceAgentProvider
import com.hereliesaz.geministrator.providers.llm.GitLabWorkspaceTokenProvider
import com.hereliesaz.geministrator.providers.llm.HostedLlmProviders
import com.hereliesaz.geministrator.providers.llm.LlmApiKeyProvider
import com.hereliesaz.geministrator.providers.llm.HostedImageGenerationExecutorIntegration
import com.hereliesaz.geministrator.providers.llm.NodeCharacterImagePipelineExecutorIntegration
import com.hereliesaz.geministrator.providers.llm.StoreNodeCharacterRigPipelineExecutorIntegration
import com.hereliesaz.geministrator.providers.llm.NativeLlmApis
import com.hereliesaz.geministrator.providers.llm.OpenAiProvider
import com.hereliesaz.geministrator.providers.llm.TextGenerationApi
import com.hereliesaz.geministrator.providers.llm.TextGenerationOrchestrationAgentRuntime
import com.hereliesaz.geministrator.providers.llm.configuredPlanReviewer
import com.hereliesaz.geministrator.providers.llm.configuredQueenModel
import com.hereliesaz.geministrator.providers.llm.configuredPlanningRuntime
import com.hereliesaz.geministrator.providers.llm.memoryTextApi
import com.hereliesaz.geministrator.providers.llm.TextLlmProvider
import com.hereliesaz.geministrator.providers.llm.XaiProvider
import com.hereliesaz.geministrator.workflow.GitHubActionsExecutorIntegration
import com.hereliesaz.geministrator.workflow.GitHubRestActionsClient
import com.hereliesaz.geministrator.workflow.GitHubRestOpenCodeRunnerClient
import com.hereliesaz.geministrator.workflow.GitHubRestRepositoryOperationClient
import com.hereliesaz.geministrator.workflow.GitHubTokenProvider
import com.hereliesaz.geministrator.workflow.OpenCodeActionsAgentProvider
import com.hereliesaz.geministrator.workflow.GitLabRestRepositoryOperationClient
import com.hereliesaz.geministrator.workflow.RepositoryOperationExecutorIntegration
import com.hereliesaz.geministrator.workflow.RoleSurfaceRuntimeRegistry
import com.hereliesaz.geministrator.workflow.RepositoryServiceTokenProvider
import com.hereliesaz.geministrator.workflow.RoutingRepositoryOperationClient
import com.hereliesaz.geministrator.workflow.TaskExecutorIntegrationRegistry
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.UUID

class MainActivity : ComponentActivity() {
    private lateinit var updateCoordinator: AndroidUpdateCoordinator
    // OkHttp, not CIO: the Azphalt Store (https://azphalt.store) and model downloads should use the
    // platform TLS stack and system trust, which CIO's own TLS implementation does not.
    private val repositoryHttpClient by lazy {
        HttpClient(OkHttp) {
            install(HttpTimeout) {
                // Model archives can be hundreds of megabytes on mobile networks. Individual
                // socket stalls still fail quickly enough to resume from the retained partial.
                requestTimeoutMillis = 30L * 60L * 1000L
                connectTimeoutMillis = 30_000L
                socketTimeoutMillis = 120_000L
            }
        }
    }
    // MCP servers the keeper connects (docs/architecture/MCP_HOST.md): Streamable HTTP only here.
    private val mcpConsent = com.hereliesaz.geministrator.mcp.PromptingMcpConsentGate()
    private val mcpElicitation = com.hereliesaz.geministrator.mcp.PromptingMcpElicitationGate()
    private val mcpHost by lazy {
        com.hereliesaz.geministrator.mcp.McpHost(
            store = com.hereliesaz.geministrator.mcp.McpServerStore(),
            vault = AndroidMcpCredentialStore(this),
            transports = com.hereliesaz.geministrator.mcp.DefaultMcpTransportFactory(repositoryHttpClient),
            consent = mcpConsent,
            elicitation = mcpElicitation,
        )
    }
    // The same secrets and questions, for vendor CLIs and remote agents.
    private val agentSecrets by lazy { com.hereliesaz.geministrator.mcp.AgentSecrets(mcpHost.secrets, mcpConsent) }
    // Code execution with MCP: the desktop's script sandbox over the same tools and consent, off until
    // the keeper turns it on; null runtime (not offered) below Android 13 (docs/architecture/MCP_HOST.md).
    private val codeExecution by lazy {
        com.hereliesaz.geministrator.mcp.CodeExecutionToolSource(
            inner = mcpHost,
            runtime = com.hereliesaz.geministrator.mcp.androidScriptSandbox(),
            settings = com.hereliesaz.geministrator.mcp.CodeExecutionSettings(),
        )
    }
    /** Local Git folders, imported into app storage and worked on through JGit. */
    private val localRepositories by lazy { AndroidLocalRepositoryStore(applicationContext) }
    private val azphaltHost by lazy { AndroidAzphaltHost(this, repositoryHttpClient, mcpHost) }
    private val orchestrationSpecialistInstaller by lazy {
        AndroidOrchestrationSpecialistInstaller(this, repositoryHttpClient)
    }
    private val orchestrationSpecialistExecutorDelegate = lazy {
        AndroidLocalOrchestrationModelExecutor(orchestrationSpecialistInstaller)
    }
    private val orchestrationSpecialistExecutor by orchestrationSpecialistExecutorDelegate
    private val orchestrationDecisionModelDelegate = lazy {
        AndroidOrchestrationDecisionModel(orchestrationSpecialistInstaller::decisionModelRoot)
    }
    private val orchestrationDecisionModel by orchestrationDecisionModelDelegate

    private fun orchestrationSpecialistExecutorDelegateInitialized(): Boolean =
        orchestrationSpecialistExecutorDelegate.isInitialized()
    private var installedGeminiReady by mutableStateOf(false)
    private val memoryRuntimeDelegate = lazy {
        AndroidMemoryLayerRuntime(
            context = this,
            httpClient = repositoryHttpClient,
            cacheDirectory = cacheDir,
            orchestrationInstaller = orchestrationSpecialistInstaller,
        )
    }
    private val memoryRuntime by memoryRuntimeDelegate
    private var crashReportNoticeVisible by mutableStateOf(false)
    private val remoteAccessController by lazy { RemoteAccessController(this) }
    private val notificationPermissionRequest =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) {
                android.widget.Toast.makeText(this, R.string.notification_permission_denied, android.widget.Toast.LENGTH_LONG).show()
            }
        }
    /** True while the user is in system Accessibility settings enabling the Gemini bridge. */
    private var awaitingGeminiBridge = false

    /** Hides the status and navigation bars; they come back only transiently, on an edge swipe. */
    private fun hideSystemBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    /** A dialog, the keyboard or another app can bring the bars back; they are hidden again whenever this window has focus. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // If the main thread stops answering, logcat (tag AiveWatchdog) says where it is stuck.
        MainThreadWatchdog().start()
        StartupTrace.mark("onCreate begins")
        // Draw behind system bars on every API level; the shared Scaffold pads content by its insets.
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        AppScreens.created()
        // The world is the whole screen: the status and navigation bars stay hidden, and a swipe from an edge shows them for a moment.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        }
        hideSystemBars()
        // Before anything opens the workflow store (WorkflowPersistenceFactory.durable).
        com.hereliesaz.geministrator.persistence.AndroidWorkflowPersistence.install(this)
        StartupTrace.mark("workflow persistence installed")
        // Gemini in Google Search needs a browser view; this device has one (a Source the keeper adds on purpose).
        com.hereliesaz.geministrator.providers.llm.GoogleAiModeHost.install(AndroidAiModeBrowser(applicationContext))
        // Claude, ChatGPT and Gemini through the keeper's own signed-in account (docs/Web-Sessions.md): sign-in window, Keystore-sealed session, unseen WebView.
        com.hereliesaz.geministrator.providers.llm.WebSessionHost.install(AndroidWebSessions(applicationContext, AndroidProviderCredentialStore(applicationContext)))
        com.hereliesaz.geministrator.telemetry.TraceHeaderVaults.installed = AndroidTraceHeaderVault(AndroidProviderCredentialStore(applicationContext))
        CrashReporting.install(this) { crashReportNoticeVisible = true }
        // Before the queue reaches App: a request that waited too long is reported, not launched.
        AiveRemoteBridge.pruneExpired()
        // Remote access is opt-in; this only restarts a link the user already turned on.
        remoteAccessController.resumeIfEnabled()
        StartupTrace.mark("remote access resumed")
        val providerCredentialStore = AndroidProviderCredentialStore(this)
        // Which models a Source has, asked of the Source itself when the keeper opens its Model row.
        com.hereliesaz.geministrator.ModelListHost.lister = com.hereliesaz.geministrator.providers.llm.HostedModelLists {
            withContext(Dispatchers.IO) { AndroidProviderCredentialStore(applicationContext).readAll() }
        }
        val sourceAccountSignIn = AndroidSourceAccountSignIn(
            openRouter = AndroidOpenRouterAccountAuthorization(repositoryHttpClient),
            device = AndroidProviderDeviceAuthorization(
                client = repositoryHttpClient,
                clientIds = mapOf(
                    ProviderCatalog.HUGGING_FACE_ID to getString(R.string.aive_huggingface_oauth_client_id),
                    ProviderCatalog.POLLINATIONS_ID to getString(R.string.aive_pollinations_oauth_client_id),
                ),
            ),
        )
        val repositoryCredentialStore = AndroidRepositoryCredentialStore(this)
        // Register file pickers before the Activity reaches STARTED.
        val projectFileService = AndroidProjectFileService(this)
        val localRepositoryPicker = AndroidLocalRepositoryPicker(this, localRepositories)
        // A folder the keeper picks for a project's artifacts (docs/Artifact-Folders.md).
        com.hereliesaz.geministrator.ArtifactFolderHost.service = AndroidArtifactFolderService(this)
        updateCoordinator = AndroidUpdateCoordinator(this)
        // Keyless sources start on, once each: a source the keeper disconnects later stays off (docs/Keepers-Room.md).
        KeylessDefaults.pending(providerCredentialStore.readAll().keys).let { plan ->
            plan.connect.forEach { id -> runCatching { providerCredentialStore.write(id, ProviderCatalog.ANONYMOUS_CREDENTIAL) } }
            KeylessDefaults.commit(plan)
        }
        val initialCredentials = providerCredentialStore.readAll()
        val initialRepositoryCredentials = repositoryCredentialStore.readAll()
        val computeConfigurationStore = SettingsDistributedComputeConfigurationStore()
        val computeCredentialStore = AndroidDistributedComputeCredentialStore(this)
        val relayOwnerStore = AndroidDistributedComputeCredentialStore.forRelayOwner(this)
        var initialComputeConfiguration = computeConfigurationStore.read()
        if (initialComputeConfiguration.nodeId.isBlank() || initialComputeConfiguration.displayName.isBlank()) {
            initialComputeConfiguration = initialComputeConfiguration.copy(
                nodeId = initialComputeConfiguration.nodeId.ifBlank { UUID.randomUUID().toString() },
                displayName = initialComputeConfiguration.displayName.ifBlank {
                    listOf(Build.MANUFACTURER, Build.MODEL)
                        .filter(String::isNotBlank)
                        .joinToString(" ")
                        .ifBlank { "Android device" }
                },
            )
            computeConfigurationStore.write(initialComputeConfiguration)
        }
        val initialComputeToken = computeCredentialStore.readToken()
        StartupTrace.mark("stored keys and tokens read")
        // A recreated activity gets the same intent back; what it asked for was already offered once.
        if (savedInstanceState == null) azphaltHost.handleIntent(intent)

        refreshReducedMotion()
        publishDeviceConditions()
        StartupTrace.mark("setContent next")
        setContent {
            var startupReady by remember { mutableStateOf(false) }

            LaunchedEffect(Unit) {
                val initialized = withContext(Dispatchers.IO) {
                    StartupTrace.mark("memory runtime: building")
                    memoryRuntime.also { StartupTrace.mark("memory runtime: built") }
                }
                initialized.attach()
                StartupTrace.mark("memory runtime attached; the app can draw")
                startupReady = true
            }
            DisposableEffect(Unit) {
                onDispose {
                    if (memoryRuntimeDelegate.isInitialized()) {
                        memoryRuntime.close()
                    }
                }
            }
            LaunchedEffect(Unit) {
                updateCoordinator.checkForUpdates()
            }

            // Until startup is ready nothing of the app's own is drawn (no custom splash).
            if (startupReady) {
                var credentials by remember { mutableStateOf(initialCredentials) }
                var repositoryCredentials by remember { mutableStateOf(initialRepositoryCredentials) }
                var configuringProviderId by remember { mutableStateOf<String?>(null) }
                var configuringGeminiApiKey by remember { mutableStateOf(false) }
                var computeConfiguration by remember { mutableStateOf(initialComputeConfiguration) }
                var computeToken by remember { mutableStateOf(initialComputeToken) }
                var relayOwnerToken by remember { mutableStateOf(relayOwnerStore.readToken()) }
                var crashReportingEnabled by remember { mutableStateOf(CrashReporting.isEnabled(this@MainActivity)) }
                var remoteAccess by remember { mutableStateOf(remoteAccessController.store.snapshot()) }
                var remoteRelayUrl by remember { mutableStateOf(remoteAccessController.store.relayUrl) }
                var remoteAccessProblem by remember { mutableStateOf<String?>(null) }
                val remoteLinkStatus by AiveRelayHostState.status.collectAsState()
                LaunchedEffect(Unit) {
                    // The notification's Stop turns Remote access off without the screen's help.
                    AiveRelayHostState.revision.collect { remoteAccess = remoteAccessController.store.snapshot() }
                }
                val uiScope = rememberCoroutineScope()
                var localOrchestrationStatus by remember {
                    mutableStateOf<LocalOrchestrationSpecialistStatus>(
                        if (orchestrationSpecialistInstaller.allReleasedInstalled()) {
                            LocalOrchestrationSpecialistStatus.Installed
                        } else {
                            LocalOrchestrationSpecialistStatus.NotInstalled
                        },
                    )
                }
                val orchestrationUtilities = remember(localOrchestrationStatus) {
                    AndroidOrchestrationSpecialists.utilities(
                        installer = orchestrationSpecialistInstaller,
                        executor = orchestrationSpecialistExecutor,
                        decisions = orchestrationDecisionModel,
                    )
                }
                val localOrchestrationSetting = LocalOrchestrationSpecialistSetting(
                    status = localOrchestrationStatus,
                    releasedRoles = AndroidOrchestrationSpecialists.releasedRoleCount(),
                    totalRoles = OrchestrationQuestion.entries.size,
                    onInstall = install@{
                        if (localOrchestrationStatus is LocalOrchestrationSpecialistStatus.Installing) return@install
                        localOrchestrationStatus = LocalOrchestrationSpecialistStatus.Installing("Starting…")
                        uiScope.launch {
                            localOrchestrationStatus = try {
                                withContext(Dispatchers.IO) {
                                    orchestrationSpecialistInstaller.installReleased { progress ->
                                        runOnUiThread {
                                            localOrchestrationStatus =
                                                LocalOrchestrationSpecialistStatus.Installing(progress)
                                        }
                                    }
                                }
                                LocalOrchestrationSpecialistStatus.Installed
                            } catch (failure: CancellationException) {
                                throw failure
                            } catch (failure: Throwable) {
                                LocalOrchestrationSpecialistStatus.Failed(
                                    failure.message ?: failure::class.simpleName.orEmpty(),
                                )
                            }
                        }
                    },
                    appIntegration = orchestrationSpecialistInstaller.appIntegrationRelease()?.let { release ->
                        AppIntegrationAdapterLine(
                            installed = orchestrationSpecialistInstaller.appIntegrationState() == AppIntegrationInstallState.Installed,
                            gateSummary = release.gateSummary,
                        )
                    },
                    onRemove = {
                        uiScope.launch {
                            localOrchestrationStatus = withContext(Dispatchers.IO) {
                                removeLocalOrchestrationSpecialists(
                                    resetExecutor = {
                                        orchestrationSpecialistExecutor.reset()
                                        if (orchestrationDecisionModelDelegate.isInitialized()) orchestrationDecisionModel.close()
                                    },
                                    removeArtifacts = { orchestrationSpecialistInstaller.removeReleased() },
                                )
                            }
                        }
                    },
                )

                val installedGeminiApi = remember(credentials, installedGeminiReady) {
                    if (!installedGeminiReady) {
                        null
                    } else {
                        val fallback = credentials.cleanKey(ProviderCatalog.GEMINI_ID)?.let { key ->
                            NativeLlmApis.gemini(LlmApiKeyProvider { key })
                        }
                        InstalledGeminiTextGenerationApi(this, fallback)
                    }
                }
                val remoteLaunchRequests by AiveRemoteBridge.pendingLaunches.collectAsState()
                val remoteEventWatchers by AiveRemoteBridge.eventWatchers.collectAsState()
                val onDeviceSmallTaskPreference = remember { OnDeviceSmallTaskPreference() }
                var onDeviceSmallTasksEnabled by remember { mutableStateOf(onDeviceSmallTaskPreference.enabled) }
                // The vendor CLIs the keeper turned on (Keeper's room › Local agents), run in the app's hidden Linux runtime
                // (docs/Local-CLI-Agents.md, "On a phone"). A switch rebuilds the provider list.
                // They live as long as the process, not this activity ([AndroidProcessLinux]).
                val linux = remember { AndroidProcessLinux.of(this@MainActivity) }
                val cliAgentsGeneration by linux.changes.collectAsState()
                val cliAgentSettings = linux.settings
                val cliRuntime = linux.runtime
                val cliAgents = linux.agents
                val providers = remember(
                    credentials,
                    repositoryCredentials,
                    installedGeminiApi,
                    onDeviceSmallTasksEnabled,
                    cliAgentsGeneration,
                ) {
                    configuredAndroidProviders(
                        credentials = credentials,
                        repositoryCredentials = repositoryCredentials,
                        repositoryHttpClient = repositoryHttpClient,
                        installedGeminiApi = installedGeminiApi,
                        mcpTools = codeExecution,
                        secrets = agentSecrets,
                    ) + listOfNotNull(
                        // Small text tasks on the memory clerks' installed model, when the keeper turns it on.
                        onDeviceTextProviderOrNull(onDeviceSmallTasksEnabled, memoryRuntime.onDeviceTextGenerator),
                    ) + if (cliRuntime == null || cliAgents == null) emptyList() else configuredAndroidCliProviders(cliAgentSettings, cliRuntime, cliAgents, agentSecrets, linux.oneRunKits) { source ->
                        // The repository token reaches a clone only when the keeper turned on Passing keys for that CLI.
                        when (source) {
                            com.hereliesaz.geministrator.domain.RepositorySource.GitHub -> repositoryCredentials.cleanKey(RepositoryServiceCatalog.GITHUB_ID)
                            com.hereliesaz.geministrator.domain.RepositorySource.GitLab -> repositoryCredentials.cleanKey(RepositoryServiceCatalog.GITLAB_ID)
                            com.hereliesaz.geministrator.domain.RepositorySource.Local -> null
                        }
                    }
                }
                // Hosted memory stages use whichever provider each stage names, with current credentials.
                LaunchedEffect(credentials) {
                    memoryRuntime.hostedTextGenerator = { providerId, model, prompt ->
                        val api = memoryTextApi(credentials, providerId, model)
                            ?: error("Memory provider ${providerId ?: "(default)"} is not configured")
                        api.generate(prompt).text
                    }
                }
                // Planning runs on the linked cloud LLM; with none linked, App uses the starter workflow.
                val planningRuntime = remember(credentials) {
                    configuredPlanningRuntime(credentials)
                }
                // The plan is read by a reviewer before a run exists; the keeper then has the final say.
                val planReviewer = remember(credentials) { configuredPlanReviewer(credentials) }
                // The queen's own model for disputes (and the Nanny's and Antagonist's voices): the Source pinned on her role, else automatic.
                val queenModelFor = remember(credentials) { { pin: String? -> configuredQueenModel(credentials, pin) } }
                val roleSurfaceRuntime = remember {
                    RoleSurfaceRuntimeRegistry(
                        listOf(AndroidRoleSurfaceIntegration(this, repositoryHttpClient)),
                    )
                }
                val baseExecutorIntegrations = remember(repositoryCredentials, roleSurfaceRuntime, credentials) {
                    val configured = configuredAndroidExecutorIntegrations(
                        context = this,
                        repositoryCredentials = repositoryCredentials,
                        httpClient = repositoryHttpClient,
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
                            .withPriorityIntegration(
                                NodeCharacterImagePipelineExecutorIntegration(
                                    apiKeyProvider = LlmApiKeyProvider { key },
                                ),
                            )
                            .withPriorityIntegration(
                                StoreNodeCharacterRigPipelineExecutorIntegration(
                                    apiKeyProvider = LlmApiKeyProvider { key },
                                ),
                            )
                    } ?: imageIntegrations
                    // Replays a habit made of an agent's own MCP call, with no model call, through the MCP host's own consent.
                    keyed.withIntegration(
                        com.hereliesaz.geministrator.workflow.McpActionExecutorIntegration(
                            source = { mcpHost },
                            body = { workflowId, address -> com.hereliesaz.geministrator.memory.MemoryRuntimeBridge.actionBodyReader?.invoke(workflowId, address) },
                                attempts = com.hereliesaz.geministrator.workflow.McpActionAttemptJournal.durable(),
                        ),
                    )
                }
                val computeSession = remember(computeConfiguration, computeToken, relayOwnerToken, baseExecutorIntegrations) {
                    val token = computeToken
                    // The node's signing key lives in the Android Keystore; without it there is no session.
                    val signer = if (DISTRIBUTED_COMPUTE_AVAILABLE && computeConfiguration.configured && token != null) {
                        runCatching { AndroidComputeNodeSigner.loadOrCreate() }.getOrNull()
                    } else {
                        null
                    }
                    // Tasks are sealed so the relay cannot read them, and the Keystore can hold the key for that only from Android 12 (API 31):
                    // below it, this device does not take part in distributed compute. No key, no session: nothing falls back to plain.
                    val encryption = if (signer != null && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                        runCatching { AndroidLeaseKeyAgreement.loadOrCreate() }.getOrNull()
                    } else {
                        null
                    }
                    if (signer != null && encryption != null && token != null) {
                        AndroidDistributedComputeSession(
                            context = this,
                            configuration = computeConfiguration,
                            token = token,
                            baseIntegrations = baseExecutorIntegrations,
                            supportedExecutorKinds = androidDistributedExecutorKinds(repositoryCredentials),
                            signer = signer,
                            encryption = encryption,
                            ownerToken = relayOwnerToken,
                        )
                    } else {
                        null
                    }
                }
                var computeConnected by remember(computeSession) { mutableStateOf(false) }
                var computeOnlineNodes by remember(computeSession) {
                    mutableStateOf(emptyList<com.hereliesaz.geministrator.distributed.ComputeNodeDescriptor>())
                }
                var computeError by remember(computeSession) { mutableStateOf<String?>(null) }
                var computeEnrolledNodes by remember(computeSession) {
                    mutableStateOf(emptyList<com.hereliesaz.geministrator.distributed.EnrolledComputeNode>())
                }
                var computeRevoked by remember(computeSession) { mutableStateOf(false) }
                var computeNeedsInvite by remember(computeSession) { mutableStateOf(false) }
                var computeInvite by remember(computeSession) { mutableStateOf<String?>(null) }
                DisposableEffect(computeSession) {
                    computeSession?.start()
                    onDispose { computeSession?.close() }
                }
                LaunchedEffect(computeSession) {
                    computeConnected = false
                    computeOnlineNodes = emptyList()
                    computeError = null
                    val session = computeSession ?: return@LaunchedEffect
                    launch {
                        session.client.connected.collectLatest { computeConnected = it }
                    }
                    launch {
                        session.client.onlineNodes.collectLatest { nodes ->
                            computeOnlineNodes = nodes.values.toList()
                        }
                    }
                    launch {
                        session.client.errors.collectLatest { error ->
                            computeError = error.message
                        }
                    }
                    launch {
                        session.client.enrolledNodes.collectLatest { computeEnrolledNodes = it }
                    }
                    launch {
                        session.client.revoked.collectLatest { computeRevoked = it }
                    }
                    launch {
                        session.client.needsInvite.collectLatest { computeNeedsInvite = it }
                    }
                    launch {
                        session.client.createdInvite.collectLatest { invite ->
                            computeInvite = invite?.code
                            // A code that no longer works is not left on the screen.
                            if (invite != null) {
                                kotlinx.coroutines.delay(com.hereliesaz.geministrator.distributed.ComputeNodeAuth.INVITE_LIFETIME_MILLIS)
                                computeInvite = null
                            }
                        }
                    }
                }
                val executorIntegrations = computeSession?.executorIntegrations ?: baseExecutorIntegrations
                // A linked GitHub or GitLab account lets agents retrieve relevant files from the project's repository.
                val contextChunkSources = remember(repositoryCredentials) {
                    // Imported local folders always; GitHub and GitLab repositories once an account is linked.
                    listOf(
                        com.hereliesaz.geministrator.retrieval.LocalRepositoryChunkSource(
                            com.hereliesaz.geministrator.retrieval.JGitRepositoryReader,
                        ),
                    ) + repositoryCredentials.cleanKey(RepositoryServiceCatalog.GITHUB_ID)?.let { token ->
                        listOf(
                            com.hereliesaz.geministrator.retrieval.GitHubRepositoryChunkSource(
                                GitHubTokenProvider { token },
                                repositoryHttpClient,
                            ),
                        )
                    }.orEmpty() + repositoryCredentials.cleanKey(RepositoryServiceCatalog.GITLAB_ID)?.let { token ->
                        listOf(
                            com.hereliesaz.geministrator.retrieval.GitLabRepositoryChunkSource(
                                com.hereliesaz.geministrator.workflow.RepositoryServiceTokenProvider { token },
                                repositoryHttpClient,
                            ),
                        )
                    }.orEmpty()
                }
                val repositoryDiscovery = remember(repositoryCredentials) {
                    configuredAndroidRepositoryDiscovery(repositoryCredentials, repositoryHttpClient)
                }

                // What the platform asks of the keeper is cards in the world's Asks stack: an update to take, a crash report that was sent.
                val crashSentAsk = if (crashReportNoticeVisible) {
                    val seen = {
                        CrashReporting.markFirstReportNoticeShown(this)
                        crashReportNoticeVisible = false
                    }
                    listOf(
                        PlatformAsk(
                            "crash-report", stringResource(R.string.crash_report_sent_title), stringResource(R.string.crash_report_sent_body),
                            listOf(PlatformAskAction(stringResource(R.string.common_ok), seen)),
                        ),
                    )
                } else {
                    emptyList()
                }
                val platformAsks = crashSentAsk
                val googleBlockedFor = WebSignInCoordinator.googleBlockedFor
                // The update state is known once a check has run (Checking was seen) or it holds an offer or an error; before, Idle only means not asked yet.
                var sawChecking by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
                androidx.compose.runtime.LaunchedEffect(updateCoordinator.state) { if (updateCoordinator.state == AndroidUpdateState.Checking) sawChecking = true }
                val updateChecked = updateCoordinator.state != AndroidUpdateState.Checking && (updateCoordinator.state != AndroidUpdateState.Idle || sawChecking)
                val platformNotes = listOfNotNull(
                    googleBlockedFor?.let {
                        com.hereliesaz.geministrator.PlatformNote(
                            com.hereliesaz.geministrator.queen.QueenNote(
                                "web-google-signin-$it", com.hereliesaz.geministrator.queen.QueenVoice.WebGoogleSignInBlocked, args = listOf(it.filterNot { c -> c.isISOControl() }.take(40)),
                            ),
                        )
                    },
                    androidUpdateNote(
                        state = updateCoordinator.state,
                        onOpenGithubRelease = updateCoordinator::openGithubRelease,
                        onOpenPlayStore = updateCoordinator::openPlayStore,
                    ),
                )

                androidx.compose.runtime.CompositionLocalProvider(
                        com.hereliesaz.geministrator.providers.cli.LocalCliAgentHost provides cliAgents,
                        com.hereliesaz.geministrator.providers.cli.LocalRoleKitGlobalHost provides androidx.compose.runtime.remember(linux) { linux.roleKits(azphaltHost.service.textAssetStore) },
                        com.hereliesaz.geministrator.providers.cli.LocalPluginSourceHost provides linux.plugins,
                        // Only the Play build has the Report link on AI output (Play's AI-generated content policy); see AiOutputReporting.
                        com.hereliesaz.geministrator.LocalAiOutputReport provides AiOutputReporting.handler(this@MainActivity),
                        com.hereliesaz.geministrator.LocalShareText provides { text: String -> this@MainActivity.shareText(text, getString(R.string.share_text_title)) },
                    ) {
                    App(
                        platformAsks = platformAsks,
                        platformNotes = platformNotes,
                        updateSettled = updateChecked,
                        mcpHost = mcpHost,
                        codeExecution = codeExecution,
                        mcpConsent = mcpConsent,
                        mcpElicitation = mcpElicitation,
                        providers = providers,
                        executorIntegrations = executorIntegrations,
                        orchestrationUtilities = orchestrationUtilities,
                        roleSurfaceRuntime = roleSurfaceRuntime,
                        orchestrationRuntime = planningRuntime,
                        planReviewer = planReviewer,
                        queenModelFor = queenModelFor,
                        persistence = azphaltHost.persistence,
                        projectFileService = projectFileService,
                        azphaltStoreService = azphaltHost.service,
                        azphaltPackageImportRequest = azphaltHost.importRequest,
                        onAzphaltPackageImportHandled = azphaltHost::consumeImport,
                        externalWorkflowLaunchRequests = remoteLaunchRequests,
                        onExternalWorkflowLaunchHandled = AiveRemoteBridge::complete,
                        onRuntimeStateChanged = AiveRemoteBridge::publish,
                        onRunTimelineChanged = if (remoteEventWatchers > 0) AiveRemoteBridge::publishTimeline else null,
                        setupSecretStore = object : SetupSecretStore {
                            override fun read(): SetupSecrets = SetupSecrets(
                                providerCredentials = providerCredentialStore.readAll(),
                                repositoryCredentials = repositoryCredentialStore.readAll(),
                                distributedComputeToken = computeCredentialStore.readToken(),
                                remoteRelayUrl = remoteAccessController.store.relayUrl,
                                remoteRelayPairing = remoteAccessController.store.pairing()?.toStorage(),
                            )

                            override fun heldRelayChange(secrets: SetupSecrets): String? =
                                secrets.remoteRelayPairing?.let { remoteAccessController.store.relayChangeOf(it) }

                            override fun confirmRelayChange(secrets: SetupSecrets) {
                                secrets.remoteRelayPairing?.let { pairing ->
                                    remoteAccessController.store.restore(secrets.remoteRelayUrl, pairing, replaceExisting = true)
                                    remoteRelayUrl = remoteAccessController.store.relayUrl
                                    remoteAccess = remoteAccessController.store.snapshot()
                                }
                            }

                            override fun write(secrets: SetupSecrets) {
                                // Ids this build does not know are skipped, not fatal.
                                secrets.providerCredentials
                                    .filterKeys { ProviderCatalog.entry(it) != null }
                                    .forEach { (id, key) -> providerCredentialStore.write(id, key) }
                                secrets.repositoryCredentials
                                    .filterKeys { RepositoryServiceCatalog.entry(it) != null }
                                    .forEach { (id, token) -> repositoryCredentialStore.write(id, token) }
                                secrets.distributedComputeToken?.let(computeCredentialStore::writeToken)
                                secrets.remoteRelayPairing?.let { pairing ->
                                    remoteAccessController.store.restore(secrets.remoteRelayUrl, pairing)
                                }
                                // New state rebuilds configuredAndroidProviders and the integrations.
                                credentials = providerCredentialStore.readAll()
                                repositoryCredentials = repositoryCredentialStore.readAll()
                                computeConfiguration = computeConfigurationStore.read()
                                computeToken = computeCredentialStore.readToken()
                                remoteRelayUrl = remoteAccessController.store.relayUrl
                                remoteAccess = remoteAccessController.store.snapshot()
                            }
                        },
                        connectedRepositoryServiceIds = repositoryCredentials.keys,
                        contextChunkSources = contextChunkSources,
                        availableRepositorySources = com.hereliesaz.geministrator.domain.RepositorySource.entries.toSet(),
                        onPickLocalRepository = { localRepositoryPicker.pick() },
                        onSearchRepositories = repositoryDiscovery::search,
                        githubLogin = com.hereliesaz.geministrator.GitHubDeviceLogin(repositoryHttpClient),
                        githubToken = repositoryCredentials[RepositoryServiceCatalog.GITHUB_ID],
                        onSaveRepositoryCredential = { serviceId, credential ->
                            repositoryCredentialStore.write(serviceId, credential)
                            repositoryCredentials = repositoryCredentialStore.readAll()
                        },
                        onDisconnectRepositoryService = { serviceId ->
                            repositoryCredentialStore.clear(serviceId)
                            repositoryCredentials = repositoryCredentialStore.readAll()
                        },
                        linkedImageProviderIds = ProviderCatalog.linkedImageProviderIds(credentials),
                        linkedProviderIds = credentials.keys,
                        onSaveProviderKey = { savedProviderId, key ->
                            runCatching { providerCredentialStore.write(savedProviderId, key) }.isSuccess.also {
                                credentials = providerCredentialStore.readAll()
                            }
                        },
                        sourceAccountSignIn = sourceAccountSignIn,
                        onReconfigureProvider = { id ->
                            configuringGeminiApiKey = false
                            configuringProviderId = id
                        },
                        onConnectFreeProvider = { freeProviderId ->
                            providerCredentialStore.write(freeProviderId, ProviderCatalog.ANONYMOUS_CREDENTIAL)
                            credentials = providerCredentialStore.readAll()
                        },
                        onDisconnectProvider = { disconnectedProviderId ->
                            if (disconnectedProviderId == ProviderCatalog.GEMINI_ID) {
                                InstalledGeminiPreference.setEnabled(this, false)
                                installedGeminiReady = false
                            }
                            providerCredentialStore.clear(disconnectedProviderId)
                            credentials = providerCredentialStore.readAll()
                        },
                        distributedComputeState = DistributedComputeUiState(
                            configuration = computeConfiguration,
                            tokenConfigured = computeToken != null,
                            connected = computeConnected,
                            onlineNodes = computeOnlineNodes,
                            lastError = computeError,
                            enrolledNodes = computeEnrolledNodes,
                            ownPairingCode = computeSession?.ownPairingCode,
                            revoked = computeRevoked,
                            needsInvite = computeNeedsInvite,
                            createdInvite = computeInvite,
                            onCreateInvite = {
                                computeSession?.let { session ->
                                    uiScope.launch {
                                        runCatching { session.client.createInvite() }
                                            .onFailure { computeError = it.message }
                                    }
                                }
                            },
                            ownerTokenSettable = true,
                            ownerTokenConfigured = relayOwnerToken != null,
                            onSaveOwnerToken = { owner ->
                                relayOwnerStore.writeToken(owner)
                                relayOwnerToken = relayOwnerStore.readToken()
                            },
                        ),
                        onRevokeComputeNode = { nodeId ->
                            computeSession?.let { session ->
                                uiScope.launch {
                                    runCatching { session.client.revokeNode(nodeId, relayOwnerToken) }
                                        .onFailure { computeError = it.message }
                                }
                            }
                        },
                        onSaveDistributedCompute = { configuration, token ->
                            computeConfigurationStore.write(configuration)
                            computeConfiguration = configuration
                            if (token != null) {
                                computeCredentialStore.writeToken(token)
                                computeToken = computeCredentialStore.readToken()
                            }
                        },
                        distributedComputeAvailable = DISTRIBUTED_COMPUTE_AVAILABLE,
                        platformLimits = com.hereliesaz.geministrator.PlatformLimits(
                            compute = com.hereliesaz.geministrator.PlatformLimit.PlayStore.takeUnless { DISTRIBUTED_COMPUTE_AVAILABLE },
                            remote = com.hereliesaz.geministrator.PlatformLimit.PlayStore.takeUnless { REMOTE_ACCESS_AVAILABLE },
                            localAgents = com.hereliesaz.geministrator.PlatformLimit.PlayStore.takeUnless { CLI_RUNTIME_AVAILABLE },
                        ),
                        onDisconnectDistributedCompute = {
                            computeCredentialStore.clear()
                            computeToken = null
                        },
                        memoryLayer = memoryRuntime.controller,
                        localOrchestrationSpecialistSetting = localOrchestrationSetting,
                        onDeviceSmallTaskSetting = OnDeviceSmallTaskSetting(
                            enabled = onDeviceSmallTasksEnabled,
                            modelInstalled = memoryRuntime.onDeviceTextGenerator.isReady(),
                            runtimeLabel = memoryRuntime.onDeviceTextGenerator.activeRuntime()?.label,
                            promptReuse = memoryRuntime.onDeviceTextGenerator.activePrefixStats(),
                            adapterNote = memoryRuntime.onDeviceTextGenerator.activeAdapterNote(),
                            onEnabledChange = { enabled ->
                                onDeviceSmallTaskPreference.enabled = enabled
                                onDeviceSmallTasksEnabled = enabled
                            },
                        ),
                        crashReportingSetting = if (CrashReporting.isSupported) {
                            CrashReportingSetting(
                                enabled = crashReportingEnabled,
                                onEnabledChange = { enabled ->
                                    CrashReporting.setEnabled(this, enabled)
                                    crashReportingEnabled = enabled
                                },
                                payloadPreview = { CrashReporting.preview(this) },
                            )
                        } else {
                            null
                        },
                        // Only the GitHub build has it; see REMOTE_ACCESS_AVAILABLE.
                        remoteAccessSetting = if (!RemoteAccessController.AVAILABLE) null else RemoteAccessSetting(
                            enabled = remoteAccess.enabled,
                            relayUrl = remoteRelayUrl,
                            defaultRelayUrl = RelayProtocol.DEFAULT_RELAY_URL,
                            pairingCode = remoteAccess.pairingCode,
                            status = remoteAccessProblem?.let(::remoteProblemSummary) ?: if (remoteAccess.enabled) remoteLinkStatus else null,
                            statusDetails = remoteAccessProblem,
                            onEnabledChange = { enabled ->
                                if (enabled) {
                                    remoteAccessProblem = remoteAccessController.turnOn()
                                    if (remoteAccessProblem == null) requestNotificationPermission()
                                } else {
                                    remoteAccessController.turnOff()
                                    remoteAccessProblem = null
                                }
                                remoteAccess = remoteAccessController.store.snapshot()
                            },
                            onRelayUrlChange = { url ->
                                remoteRelayUrl = url
                                remoteAccessController.store.relayUrl = url
                            },
                            onResetPairing = {
                                remoteAccessProblem = remoteAccessController.resetPairing()
                                remoteAccess = remoteAccessController.store.snapshot()
                            },
                            onCopyPairingCode = remoteAccessController::copy,
                            onSharePairingCode = remoteAccessController::share,
                        ),
                    )
                    }
                
            }
        }
    }

    /** The foreground notification is hidden without this on Android 13+; the link works either way. */
    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionRequest.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        azphaltHost.handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        AiveRemoteBridge.pruneExpired()
        refreshReducedMotion()
        installedGeminiReady = InstalledGeminiPreference.isEnabled(this) &&
            InstalledGeminiTextGenerationApi.isAvailable(this)
        if (awaitingGeminiBridge) {
            awaitingGeminiBridge = false
            android.widget.Toast.makeText(
                this,
                if (installedGeminiReady) R.string.gemini_setup_bridge_enabled_toast else R.string.gemini_setup_bridge_still_off,
                android.widget.Toast.LENGTH_LONG,
            ).show()
        }
    }

    /** Short plain message with a next step for a raw Remote access problem. */
    private fun remoteProblemSummary(raw: String): String = getString(
        when (com.hereliesaz.geministrator.classifyError(raw)) {
            com.hereliesaz.geministrator.ErrorKind.KeyRejected -> R.string.remote_problem_key_rejected
            com.hereliesaz.geministrator.ErrorKind.OutOfCredit -> R.string.remote_problem_out_of_credit
            com.hereliesaz.geministrator.ErrorKind.RateLimited -> R.string.remote_problem_rate_limited
            com.hereliesaz.geministrator.ErrorKind.Offline -> R.string.remote_problem_offline
            com.hereliesaz.geministrator.ErrorKind.TimedOut -> R.string.remote_problem_timed_out
            com.hereliesaz.geministrator.ErrorKind.ServerError -> R.string.remote_problem_server_error
            com.hereliesaz.geministrator.ErrorKind.NoAgent,
            com.hereliesaz.geministrator.ErrorKind.BadRequest,
            com.hereliesaz.geministrator.ErrorKind.Blocked,
            com.hereliesaz.geministrator.ErrorKind.OutputTooLong,
            com.hereliesaz.geministrator.ErrorKind.InputTooLong,
            com.hereliesaz.geministrator.ErrorKind.NativeCore,
            com.hereliesaz.geministrator.ErrorKind.Other,
            -> R.string.remote_problem_other
        },
    )

    /** Freezes looping mascot animation when the user set Android's animator scale to 0. */
    private fun refreshReducedMotion() {
        val scale = runCatching {
            android.provider.Settings.Global.getFloat(
                contentResolver,
                android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
            )
        }.getOrNull()
        AzphaltMotion.platformReduceMotion = shouldReduceMotion(animatorDurationScale = scale, systemPrefersReduced = false)
    }

    /** Tells the app's resource governor what this phone says about itself (battery, saver, heat); see [AndroidDeviceConditions]. */
    private fun publishDeviceConditions() {
        val conditions = AndroidDeviceConditions(this)
        com.hereliesaz.geministrator.DeviceResources.source = { conditions.read() }
    }

    override fun onStart() {
        super.onStart()
        // The app is running again: stop a deep REM process that is at work, or waiting to be.
        runCatching { DeepRemScheduler.cancel(this) }
    }

    override fun onStop() {
        // Leaving the app: if processing is left, schedule deep REM's background process to finish it (docs/architecture/SLEEP.md).
        if (memoryRuntimeDelegate.isInitialized()) memoryRuntime.scheduleDeepRemIfNeeded()
        super.onStop()
    }

    override fun onDestroy() {
        azphaltHost.close()
        if (memoryRuntimeDelegate.isInitialized()) {
            memoryRuntime.close()
        }
        if (orchestrationSpecialistExecutorDelegateInitialized()) {
            orchestrationSpecialistExecutor.close()
        }
        if (orchestrationDecisionModelDelegate.isInitialized()) {
            orchestrationDecisionModel.close()
        }
        repositoryHttpClient.close()
        AppScreens.destroyed()
        super.onDestroy()
    }
}

internal fun configuredAndroidProviders(
    credentials: Map<String, String>,
    repositoryCredentials: Map<String, String> = emptyMap(),
    repositoryHttpClient: HttpClient? = null,
    installedGeminiApi: TextGenerationApi? = null,
    /** MCP tools for the text providers; workspace agents get none. */
    mcpTools: com.hereliesaz.geministrator.mcp.McpToolSource? = null,
    /** The keeper's secrets, for remote agents. */
    secrets: com.hereliesaz.geministrator.mcp.AgentSecrets? = null,
): List<AgentProvider> = buildList {
    val gitlabToken = repositoryCredentials.cleanKey(RepositoryServiceCatalog.GITLAB_ID)
    val githubToken = repositoryCredentials.cleanKey(RepositoryServiceCatalog.GITHUB_ID)
    addAll(HostedLlmProviders.configured(credentials, mcpTools, secrets))
    // OpenCode on GitHub Actions: the automatic coding agent for GitHub repositories. Free Zen
    // model, no key; needs only the linked GitHub token.
    if (githubToken != null && repositoryHttpClient != null) {
        add(
            OpenCodeActionsAgentProvider(
                GitHubRestOpenCodeRunnerClient(GitHubTokenProvider { githubToken }, repositoryHttpClient),
            ),
        )
    }
    credentials.cleanKey(ProviderCatalog.OPENAI_ID)?.let { key ->
        val keyProvider = LlmApiKeyProvider { key }
        add(OpenAiProvider(keyProvider, tools = mcpTools))
        addGitLabWorkspaceProvider(
            providerId = "openai-gitlab-workspace",
            displayName = "OpenAI / GitLab Workspace",
            api = NativeLlmApis.openAi(keyProvider),
            gitlabToken = gitlabToken,
            httpClient = repositoryHttpClient,
        )
    }
    credentials.cleanKey(ProviderCatalog.ANTHROPIC_ID)?.let { key ->
        val keyProvider = LlmApiKeyProvider { key }
        add(AnthropicProvider(keyProvider, tools = mcpTools))
        addGitLabWorkspaceProvider(
            providerId = "anthropic-gitlab-workspace",
            displayName = "Claude / GitLab Workspace",
            api = NativeLlmApis.anthropic(keyProvider),
            gitlabToken = gitlabToken,
            httpClient = repositoryHttpClient,
        )
    }

    val geminiKey = credentials.cleanKey(ProviderCatalog.GEMINI_ID)
    if (installedGeminiApi != null) {
        add(
            TextLlmProvider(
                id = AgentProviderId(ProviderCatalog.GEMINI_ID),
                displayName = "Gemini",
                api = installedGeminiApi,
            ),
        )
    } else if (geminiKey != null) {
        add(GeminiProvider(LlmApiKeyProvider { geminiKey }, tools = mcpTools))
    }
    geminiKey?.let { key ->
        val keyProvider = LlmApiKeyProvider { key }
        addGitLabWorkspaceProvider(
            providerId = "gemini-gitlab-workspace",
            displayName = "Gemini / GitLab Workspace",
            api = NativeLlmApis.gemini(keyProvider),
            gitlabToken = gitlabToken,
            httpClient = repositoryHttpClient,
        )
    }

    credentials.cleanKey(ProviderCatalog.XAI_ID)?.let { key ->
        val keyProvider = LlmApiKeyProvider { key }
        add(XaiProvider(keyProvider, tools = mcpTools))
        addGitLabWorkspaceProvider(
            providerId = "xai-gitlab-workspace",
            displayName = "Grok / GitLab Workspace",
            api = NativeLlmApis.xai(keyProvider),
            gitlabToken = gitlabToken,
            httpClient = repositoryHttpClient,
        )
    }
}

private fun MutableList<AgentProvider>.addGitLabWorkspaceProvider(
    providerId: String,
    displayName: String,
    api: TextGenerationApi,
    gitlabToken: String?,
    httpClient: HttpClient?,
) {
    if (gitlabToken == null || httpClient == null) return
    add(
        GitLabWorkspaceAgentProvider(
            id = AgentProviderId(providerId),
            displayName = displayName,
            api = api,
            tokenProvider = GitLabWorkspaceTokenProvider { gitlabToken },
            httpClient = httpClient,
        ),
    )
}

internal fun configuredAndroidExecutorIntegrations(
    context: android.content.Context,
    repositoryCredentials: Map<String, String>,
    httpClient: HttpClient,
    roleSurfaceRuntime: RoleSurfaceRuntimeRegistry = RoleSurfaceRuntimeRegistry(
        listOf(AndroidRoleSurfaceIntegration(context, httpClient)),
    ),
    localRepositories: AndroidLocalRepositoryStore = AndroidLocalRepositoryStore(context),
): TaskExecutorIntegrationRegistry {
    val githubToken = repositoryCredentials.cleanKey(RepositoryServiceCatalog.GITHUB_ID)
    val gitlabToken = repositoryCredentials.cleanKey(RepositoryServiceCatalog.GITLAB_ID)
    val repositoryClients = buildList {
        add(
            AndroidLocalGitRepositoryOperationClient(export = { root, files ->
                val folder = requireNotNull(localRepositories.pickedFolder(root)) {
                    "The folder this repository was imported from is no longer accessible; pick it again."
                }
                localRepositories.export(folder, files)
            }),
        )
        githubToken?.let { token ->
            add(
                GitHubRestRepositoryOperationClient(
                    tokenProvider = RepositoryServiceTokenProvider { token },
                    httpClient = httpClient,
                ),
            )
        }
        gitlabToken?.let { token ->
            add(
                GitLabRestRepositoryOperationClient(
                    tokenProvider = RepositoryServiceTokenProvider { token },
                    httpClient = httpClient,
                ),
            )
        }
    }
    return TaskExecutorIntegrationRegistry(
        buildList {
            add(AndroidJavaScriptExecutorIntegration(context, roleSurfaceRuntime))
            add(
                RepositoryOperationExecutorIntegration(
                    RoutingRepositoryOperationClient(repositoryClients),
                ),
            )
            githubToken?.let { token ->
                add(
                    GitHubActionsExecutorIntegration(
                        client = GitHubRestActionsClient(
                            httpClient = httpClient,
                            tokenProvider = GitHubTokenProvider { token },
                        ),
                        surfaceRuntime = roleSurfaceRuntime,
                    ),
                )
            }
        },
    )
}

internal fun configuredAndroidRepositoryDiscovery(
    repositoryCredentials: Map<String, String>,
    httpClient: HttpClient,
): RemoteRepositoryDiscoveryClient {
    val githubToken = repositoryCredentials.cleanKey(RepositoryServiceCatalog.GITHUB_ID)
    val gitlabToken = repositoryCredentials.cleanKey(RepositoryServiceCatalog.GITLAB_ID)
    return RemoteRepositoryDiscoveryClient(
        httpClient = httpClient,
        githubTokenProvider = githubToken?.let { token -> RepositoryServiceTokenProvider { token } },
        gitlabTokenProvider = gitlabToken?.let { token -> RepositoryServiceTokenProvider { token } },
    )
}

private fun androidDistributedExecutorKinds(
    repositoryCredentials: Map<String, String>,
): Set<String> = buildSet {
    add("script")
    if (repositoryCredentials.cleanKey(RepositoryServiceCatalog.GITHUB_ID) != null) {
        add("github-action")
        add("repository-operation")
    }
    if (repositoryCredentials.cleanKey(RepositoryServiceCatalog.GITLAB_ID) != null) {
        add("repository-operation")
    }
}

private fun Map<String, String>.cleanKey(id: String): String? =
    this[id]?.trim()?.takeIf(String::isNotEmpty)
