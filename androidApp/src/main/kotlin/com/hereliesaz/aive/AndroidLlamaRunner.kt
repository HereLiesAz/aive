package com.hereliesaz.aive

import android.app.ActivityManager
import android.content.Context
import com.hereliesaz.geministrator.providers.cli.CliRunResultParser
import com.hereliesaz.geministrator.providers.cli.CliRunScript
import com.hereliesaz.geministrator.providers.gguf.LlamaServer
import com.hereliesaz.geministrator.providers.gguf.LlamaServerRunner
import com.hereliesaz.geministrator.providers.gguf.LocalGguf
import com.hereliesaz.geministrator.providers.gguf.RunnableGguf
import java.io.File
import kotlinx.coroutines.CoroutineScope

/**
 * Runs a GGUF model from the Store on this phone (docs/Local-GGUF.md): llama.cpp's `llama-server`, from Termux's `llama-cpp` package, inside the hidden
 * Linux runtime that also runs the vendors' CLIs ([AndroidCliRuntime]). The Store's folder is mapped into the guest and read in place
 * (`/azphalt-models`); nothing is copied. The app ending ends the server.
 *
 * NOT run on a device by this project: the Termux package and its flags are as documented for llama.cpp, and the first run may need them adjusted.
 */
internal class AndroidLlamaRunner(
    context: Context,
    private val runtime: AndroidCliRuntime,
    modelRoot: File,
    scope: CoroutineScope,
) : LlamaServerRunner(modelRoot, scope) {
    private val appContext = context.applicationContext

    override fun unavailableReason(): String? = runtime.unavailableReason()

    override fun availableMemoryBytes(): Long? {
        val info = ActivityManager.MemoryInfo()
        (appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(info)
        return info.availMem
    }

    override suspend fun prepare(say: (String) -> Unit) {
        say("Preparing the Linux runtime")
        val ready = runtime.ensureReady()
        if (ready != CliRuntimeState.Ready) {
            throw IllegalStateException((ready as? CliRuntimeState.Failed)?.reason ?: (ready as? CliRuntimeState.NotAvailable)?.reason ?: "The Linux runtime is not ready.")
        }
        if (runtime.probe(listOf(LocalGguf.SERVER_PROGRAM))?.found?.get(LocalGguf.SERVER_PROGRAM) == null) installLlama(say)
    }

    override suspend fun launchServer(model: RunnableGguf, port: Int, apiKey: String): LlamaServer {
        val threads = LocalGguf.threadsFor(Runtime.getRuntime().availableProcessors())
        var startProblem: String? = null
        val service = runtime.startService(
            guest = listOf("${CliRunScript.RUNTIME_PREFIX}/bin/${LocalGguf.SERVER_PROGRAM}") +
                LocalGguf.serverArguments(guestPath(model.modelFile), model.projectorFile?.let(::guestPath), port, threads),
            binds = listOf(modelRoot to GUEST_MODELS),
            extraEnvironment = mapOf(LocalGguf.KEY_VARIABLE to apiKey),
            failure = { startProblem = it },
        ) ?: throw IllegalStateException("The model server would not start: ${startProblem ?: "unknown reason"}.")
        return object : LlamaServer {
            override val alive: Boolean get() = service.alive
            override fun output(): String = service.output()
            override fun stop() = service.stop()
        }
    }

    /** `apt-get install llama-cpp` in the runtime, the one time it is missing. */
    private suspend fun installLlama(say: (String) -> Unit) {
        say("Installing llama.cpp (from Termux's repository)")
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

    /** A model file's path as the guest sees it: the store's folder is mapped to [GUEST_MODELS]. */
    private fun guestPath(hostFile: String): String = GUEST_MODELS + "/" + File(hostFile).relativeTo(modelRoot).path.replace('\\', '/')

    private companion object {
        const val GUEST_MODELS = "/azphalt-models"
        const val INSTALL_TIMEOUT_MILLIS = 30 * 60_000L
    }
}
