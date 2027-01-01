package com.hereliesaz.aive

import android.content.Context
import com.hereliesaz.geministrator.FilePluginSourceHost
import com.hereliesaz.geministrator.FileRoleKitGlobalHost
import com.hereliesaz.geministrator.OneRunHomeKits
import com.hereliesaz.geministrator.PluginFetch
import com.hereliesaz.geministrator.RoleKitGlobal
import com.hereliesaz.geministrator.azphalt.AzphaltTextAssetStore
import com.hereliesaz.geministrator.commands.CommandBridge
import com.hereliesaz.geministrator.commands.CommandMcpServer
import com.hereliesaz.geministrator.commands.PromptingCommandGate
import com.hereliesaz.geministrator.providers.cli.CliRunScript
import com.hereliesaz.geministrator.providers.cli.PluginSourceHost
import com.hereliesaz.geministrator.providers.cli.RoleKitGlobalHost
import com.hereliesaz.geministrator.providers.gguf.LocalModelRunnerHost
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * The hidden Linux runtime and what runs in it, made once for the process and never by an activity. An activity is recreated while
 * the process lives (a theme or language change, a second launch), and a second copy of any of these would prepare or use the same
 * files beside the first one (two unpacks, two `apt-get`s), and would treat a model server that is still running as gone.
 */
internal class AndroidProcessLinux private constructor(context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutableChanges = MutableStateFlow(0)

    /** Counts up when a CLI agent's switch or sign-in changes, so the screen rebuilds its provider list. */
    val changes: StateFlow<Int> get() = mutableChanges

    val settings = AndroidCliAgentSettings(context)

    /** Null where the distribution has no runtime (CLI_RUNTIME_AVAILABLE): the Play build never builds it, so nothing is downloaded. */
    val runtime: AndroidCliRuntime? = if (!CLI_RUNTIME_AVAILABLE) null else AndroidCliRuntime(
        nativeLibraryDir = File(context.applicationInfo.nativeLibraryDir),
        dataRoot = File(context.filesDir, "cli-runtime"),
        keepLog = { name, text -> CliRunLogs.save(context, name, text) },
        // Its own client: an activity closes the one it made when it is destroyed.
        httpClient = HttpClient(OkHttp) {
            install(HttpTimeout) {
                requestTimeoutMillis = 30L * 60L * 1000L
                connectTimeoutMillis = 30_000L
                socketTimeoutMillis = 120_000L
            }
        },
        scope = scope,
    )

    val agents: AndroidCliAgents? = runtime?.let {
        AndroidCliAgents(it, settings, scope, AndroidCliSignInStore(context), onChanged = { mutableChanges.update { count -> count + 1 } })
    }

    /** Role kits in the runtime's own home folder (docs/Local-CLI-Agents.md, "Role kits"): Evolve's switches and a kit for one run share it. */
    private val kits: RoleKitGlobal? = runtime?.let { linux ->
        RoleKitGlobal(
            home = linux.kitHome, vendorFolders = emptyMap(), manifestFile = linux.kitManifest,
            shown = { path -> "~/" + path.removePrefix(linux.kitHome.canonicalPath).removePrefix(linux.kitHome.path).trimStart('/') },
            guestHome = CliRunScript.RUNTIME_HOME,
        )
    }

    val oneRunKits: OneRunHomeKits? = kits?.let(::OneRunHomeKits)

    /** The keeper's questions about agents' commands. What was allowed lasts as long as this process. */
    val commandGate = PromptingCommandGate()

    /** The one way an agent runs a command here; null where there is no runtime to run it in. */
    val commandBridge: CommandBridge? = runtime?.let { CommandBridge(AndroidCommandShell(it), commandGate) }

    /** That tool, for the command-line agents in the runtime. */
    val commandServer: CommandMcpServer? = commandBridge?.let(::CommandMcpServer)

    /** The role kits a person can turn on for the agents in the runtime; null where there is no runtime. */
    fun roleKits(textAssets: AzphaltTextAssetStore): RoleKitGlobalHost? = kits?.let { engine ->
        FileRoleKitGlobalHost(engine, textAssets, enabled = settings::enabled, inRuntime = true, ready = { runtime?.isPrepared() == true })
    }

    /** Plugins from a git repository, for the agents in the runtime, fetched with the runtime's own git; null where there is no runtime. */
    val plugins: PluginSourceHost? = runtime?.let { linux ->
        kits?.let { engine -> FilePluginSourceHost(engine, PluginFetch { AndroidPluginRepository(linux, it) }, inRuntime = true) }
    }

    init {
        // GGUF models from the Store run through the same runtime's llama.cpp (docs/Local-GGUF.md); the Store offers "Run on this device" where this is set.
        runtime?.let { LocalModelRunnerHost.runner = AndroidLlamaRunner(context, it, storeModelRoot(context), scope) }
    }

    companion object {
        private var instance: AndroidProcessLinux? = null

        @Synchronized
        fun of(context: Context): AndroidProcessLinux =
            instance ?: AndroidProcessLinux(context.applicationContext).also { instance = it }
    }
}
