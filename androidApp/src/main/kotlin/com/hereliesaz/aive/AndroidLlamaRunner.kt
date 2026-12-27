package com.hereliesaz.aive

import android.app.ActivityManager
import android.content.Context
import com.hereliesaz.geministrator.azphalt.InstalledAzphaltModelPackage
import com.hereliesaz.geministrator.log.AppLog
import com.hereliesaz.geministrator.providers.MyEndpoints
import com.hereliesaz.geministrator.providers.cli.CliRunResultParser
import com.hereliesaz.geministrator.providers.cli.CliRunScript
import com.hereliesaz.geministrator.providers.gguf.GgufRunState
import com.hereliesaz.geministrator.providers.gguf.LocalGguf
import com.hereliesaz.geministrator.providers.gguf.LocalModelRunner
import com.hereliesaz.geministrator.providers.gguf.RunnableGguf
import com.hereliesaz.geministrator.providers.gguf.StartedGguf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL
import java.security.SecureRandom

/**
 * Runs a GGUF model from the Store on this phone (docs/Local-GGUF.md): llama.cpp's `llama-server`, from Termux's `llama-cpp` package, inside the hidden
 * Linux runtime that also runs the vendors' CLIs ([AndroidCliRuntime]). The model's files stay where the Store put them and are mapped into the guest
 * read in place (`/azphalt-models`); nothing is copied. The server listens on this phone's loopback only and asks for a random key made for that run, which
 * the app keeps in the secure store as the endpoint's key and passes to the server in its environment, never in an argument. Once it answers its health
 * check it is listed under My own endpoints, where a local address counts as free. Stopping it ends the server and removes the endpoint; the app ending ends it too.
 *
 * NOT run on a device by this project: the Termux package and its flags are as documented for llama.cpp, and the first run may need them adjusted.
 */
internal class AndroidLlamaRunner(
    context: Context,
    private val runtime: AndroidCliRuntime,
    /** Where the Store keeps installed models (`filesDir/azphalt/models`). */
    private val modelRoot: File,
    /** Watches a running server, so one that Android ends is reported instead of leaving a Source that answers nothing. */
    private val scope: CoroutineScope,
) : LocalModelRunner {
    private val appContext = context.applicationContext
    private val random = SecureRandom()
    private val mutableStates = MutableStateFlow<Map<String, GgufRunState>>(emptyMap())
    override val states: StateFlow<Map<String, GgufRunState>> get() = mutableStates

    private val lock = Mutex()
    private val services = mutableMapOf<String, AndroidCliRuntime.GuestService>()

    init {
        // A server cannot outlive the app, so an endpoint of ours left from an earlier run points at nothing.
        MyEndpoints.all().filter { it.name.endsWith(LocalGguf.ENDPOINT_SUFFIX) }.forEach { MyEndpoints.remove(it.providerId) }
    }

    override fun unavailableReason(): String? = runtime.unavailableReason()

    override fun runnable(installed: InstalledAzphaltModelPackage): RunnableGguf? {
        val files = installed.files.filter { it.type.equals("gguf", ignoreCase = true) }
        if (files.isEmpty()) return null
        // A package's model is a file, or a folder holding the model and the parts it needs.
        val names = files.flatMap { file ->
            val target = File(modelRoot, file.relativePath)
            if (target.isDirectory) target.walkTopDown().filter { it.isFile }.map { it.relativeTo(modelRoot).path }.toList() else listOf(file.relativePath)
        }
        val model = LocalGguf.pickModel(names) ?: return null
        return RunnableGguf(
            packageId = installed.packageId,
            name = installed.packageId.substringAfterLast('/').substringAfterLast(':'),
            modelFile = File(modelRoot, model).absolutePath,
            projectorFile = LocalGguf.pickProjector(names)?.let { File(modelRoot, it).absolutePath },
            sizeBytes = files.sumOf { it.byteSize },
        )
    }

    override suspend fun start(model: RunnableGguf): StartedGguf = lock.withLock {
        runtime.unavailableReason()?.let { throw IllegalStateException(it) }
        services[model.packageId]?.takeIf { it.alive }?.let { throw IllegalStateException("${model.name} is already running.") }
        try {
            LocalGguf.memoryProblem(model.sizeBytes, availableMemoryBytes())?.let { throw IllegalStateException(it) }
            say(model, "Preparing the Linux runtime")
            val ready = runtime.ensureReady()
            if (ready != CliRuntimeState.Ready) {
                throw IllegalStateException((ready as? CliRuntimeState.Failed)?.reason ?: (ready as? CliRuntimeState.NotAvailable)?.reason ?: "The Linux runtime is not ready.")
            }
            if (runtime.probe(listOf(LocalGguf.SERVER_PROGRAM))?.found?.get(LocalGguf.SERVER_PROGRAM) == null) installLlama(model)
            say(model, "Starting the model")
            val port = ServerSocket(0).use { it.localPort }
            val key = newKey()
            val guestModel = guestPath(model.modelFile)
            val guestProjector = model.projectorFile?.let(::guestPath)
            val threads = LocalGguf.threadsFor(Runtime.getRuntime().availableProcessors())
            var startProblem: String? = null
            val service = runtime.startService(
                guest = listOf("${CliRunScript.RUNTIME_PREFIX}/bin/${LocalGguf.SERVER_PROGRAM}") + LocalGguf.serverArguments(guestModel, guestProjector, port, threads),
                binds = listOf(modelRoot to GUEST_MODELS),
                extraEnvironment = mapOf("LLAMA_API_KEY" to key),
                failure = { startProblem = it },
            ) ?: throw IllegalStateException("The model server would not start: ${startProblem ?: "unknown reason"}.")
            services[model.packageId] = service
            say(model, "Loading the model (the first time can take a minute)")
            if (!waitForHealth(service, port)) {
                val died = !service.alive
                val printed = service.output().trim().takeLast(500)
                service.stop()
                services.remove(model.packageId)
                throw IllegalStateException(
                    if (!died || printed.isEmpty()) "The model did not finish loading." else "The model server stopped: $printed",
                )
            }
            val endpoint = MyEndpoints.add(LocalGguf.endpointName(model.name), LocalGguf.baseUrl(port), LocalGguf.MODEL_NAME)
            mutableStates.value = mutableStates.value + (model.packageId to GgufRunState.Running(endpoint))
            AppLog.record("gguf", "${model.name} is running on this phone at ${endpoint.baseUrl}.")
            watch(model, service, endpoint)
            StartedGguf(endpoint, key)
        } catch (failure: Exception) {
            mutableStates.value = mutableStates.value + (model.packageId to GgufRunState.Failed(failure.message ?: failure::class.simpleName.orEmpty()))
            throw failure
        }
    }

    override suspend fun stop(packageId: String) {
        lock.withLock {
            services.remove(packageId)?.stop()
            (mutableStates.value[packageId] as? GgufRunState.Running)?.let { MyEndpoints.remove(it.endpoint.providerId) }
            mutableStates.value = mutableStates.value - packageId
        }
    }

    /** When the server stops without being asked to (the phone was short of memory, say), its endpoint goes and the Store says why. */
    private fun watch(model: RunnableGguf, service: AndroidCliRuntime.GuestService, endpoint: com.hereliesaz.geministrator.providers.MyEndpoint) {
        scope.launch {
            while (service.alive) delay(2_000)
            lock.withLock {
                // Stopped on purpose (or replaced): nothing to report.
                if (services[model.packageId] !== service) return@withLock
                services.remove(model.packageId)
                MyEndpoints.remove(endpoint.providerId)
                val printed = service.output().trim().takeLast(300)
                mutableStates.value = mutableStates.value + (model.packageId to GgufRunState.Failed(
                    "${model.name} stopped" + if (printed.isEmpty()) "." else ": $printed",
                ))
            }
        }
    }

    private fun say(model: RunnableGguf, stage: String) {
        mutableStates.value = mutableStates.value + (model.packageId to GgufRunState.Working(stage))
    }

    /** `apt-get install llama-cpp` in the runtime, the one time it is missing. */
    private suspend fun installLlama(model: RunnableGguf) {
        say(model, "Installing llama.cpp (from Termux's repository)")
        val nonce = runtime.newNonce()
        val script = CliRunScript.installScript(nonce, listOf(LocalGguf.TERMUX_PACKAGE), null, update = true)
            ?: throw IllegalStateException("The llama.cpp package name is not valid.")
        val result = runtime.installScript(script, INSTALL_TIMEOUT_MILLIS)
        result.startFailure?.let { throw IllegalStateException("Could not start the runtime: $it") }
        val outcome = CliRunResultParser.parseInstall(result.output, nonce)
        if (!outcome.ok) throw IllegalStateException(
            "Installing llama.cpp failed: ${outcome.summary}" +
                if (outcome.summary == CliRunResultParser.NO_INSTALL_RESULT) " " + result.diagnosis() else "",
        )
    }

    /** Waits for the server's health check to say it is ready (503 while it loads); false when it stopped or the time ran out. */
    private suspend fun waitForHealth(service: AndroidCliRuntime.GuestService, port: Int): Boolean {
        val deadline = System.currentTimeMillis() + LOAD_TIMEOUT_MILLIS
        while (System.currentTimeMillis() < deadline) {
            if (!service.alive) return false
            if (healthy(port)) return true
            delay(1_000)
        }
        return false
    }

    private suspend fun healthy(port: Int): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val connection = URL("http://127.0.0.1:$port/health").openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 1_000
                connection.readTimeout = 2_000
                connection.responseCode == 200
            } finally {
                connection.disconnect()
            }
        }.getOrDefault(false)
    }

    /** A model file's path as the guest sees it: the store's folder is mapped to [GUEST_MODELS]. */
    private fun guestPath(hostFile: String): String = GUEST_MODELS + "/" + File(hostFile).relativeTo(modelRoot).path.replace('\\', '/')

    private fun availableMemoryBytes(): Long {
        val info = ActivityManager.MemoryInfo()
        (appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(info)
        return info.availMem
    }

    private fun newKey(): String {
        val bytes = ByteArray(24)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private companion object {
        const val GUEST_MODELS = "/azphalt-models"
        const val INSTALL_TIMEOUT_MILLIS = 30 * 60_000L
        const val LOAD_TIMEOUT_MILLIS = 5 * 60_000L
    }
}
