package com.hereliesaz.geministrator.providers.gguf

import com.hereliesaz.geministrator.azphalt.InstalledAzphaltModelPackage
import com.hereliesaz.geministrator.azphalt.gigabytes
import com.hereliesaz.geministrator.providers.MyEndpoint
import kotlinx.coroutines.flow.StateFlow
import kotlin.concurrent.Volatile

/** A GGUF model package installed from the Store that a llama.cpp server can run: the model file, and for a multimodal one its projector. */
data class RunnableGguf(
    val packageId: String,
    val name: String,
    /** Where the model file is on this device. */
    val modelFile: String,
    val projectorFile: String? = null,
    val sizeBytes: Long,
)

/** What a model run on this device is doing. */
sealed interface GgufRunState {
    /** Preparing: [stage] says what, in words ("Installing llama.cpp", "Loading the model"). */
    data class Working(val stage: String) : GgufRunState

    data class Running(val endpoint: MyEndpoint) : GgufRunState

    data class Failed(val reason: String) : GgufRunState
}

/** A model that is up: the endpoint it answers at, and the key its server asks for (random for this run, kept only in the secure store). */
data class StartedGguf(val endpoint: MyEndpoint, val apiKey: String)

/**
 * What a platform provides to run a GGUF model on this device (docs/Local-GGUF.md): on Android, llama.cpp from the hidden Linux runtime; on a computer, its
 * own llama.cpp or one the app fetches. Installed once at start-up ([LocalModelRunnerHost]); where there is none, the Store offers no way to run a model.
 */
interface LocalModelRunner {
    /** Why this device cannot run a model (a build without the Linux runtime, a phone that is not 64-bit ARM, a computer llama.cpp has no build for), or null. */
    fun unavailableReason(): String?

    /** The memory free on this device, or null when it cannot be read. */
    fun availableMemoryBytes(): Long?

    /** The package's runnable form, or null when it holds no GGUF model this runner can load. */
    fun runnable(installed: InstalledAzphaltModelPackage): RunnableGguf?

    /** Each package that is being started, running or that failed, by package id. A stopped one is not in it. */
    val states: StateFlow<Map<String, GgufRunState>>

    /** Starts [model] (installing llama.cpp first when it is missing and the app can) and returns once it answers; it is then also listed under My own endpoints. Throws in words. */
    suspend fun start(model: RunnableGguf): StartedGguf

    /** Stops [packageId]'s server and removes its endpoint. */
    suspend fun stop(packageId: String)
}

/** The platform's model runner, set once at start-up. */
object LocalModelRunnerHost {
    @Volatile
    var runner: LocalModelRunner? = null
}

/** The pure parts of running a GGUF model: which file is the model, the server's arguments, and whether the device has the memory. */
object LocalGguf {
    /** Files in a package that are parts of a model, not the model: its multimodal projector, tokenizer and vocoder. */
    private val PART_PREFIXES = listOf("mmproj", "tokenizer", "vocoder")

    /** The model among a package's file [names] (a `.gguf` that is not a projector, tokenizer or vocoder), or null. */
    fun pickModel(names: List<String>): String? =
        names.filter { it.endsWith(".gguf", ignoreCase = true) }
            .firstOrNull { name -> PART_PREFIXES.none { name.substringAfterLast('/').startsWith(it, ignoreCase = true) } }

    /** The multimodal projector among [names] (`mmproj…gguf`), or null. */
    fun pickProjector(names: List<String>): String? =
        names.filter { it.endsWith(".gguf", ignoreCase = true) }
            .firstOrNull { it.substringAfterLast('/').startsWith("mmproj", ignoreCase = true) }

    /** Threads to give the server: all but one core, between one and six (more threads than a phone's fast cores slow it). */
    fun threadsFor(cores: Int): Int = (cores - 1).coerceIn(1, 6)

    /** The context the server is started with: small, because a phone's memory goes to the model first. */
    const val CONTEXT_TOKENS = 4096

    /**
     * The `llama-server` arguments, after its program name. Listens on loopback only. The key is NOT here: it is passed in the environment
     * ([KEY_VARIABLE]) so it is never in a command line. Null [threads] leaves the number to the server.
     */
    fun serverArguments(modelPath: String, projectorPath: String?, port: Int, threads: Int?): List<String> = buildList {
        add("-m"); add(modelPath)
        if (projectorPath != null) { add("--mmproj"); add(projectorPath) }
        add("--host"); add("127.0.0.1")
        add("--port"); add(port.toString())
        add("-c"); add(CONTEXT_TOKENS.toString())
        if (threads != null) { add("-t"); add(threads.toString()) }
        add("--jinja")
    }

    /** The free memory a model of [sizeBytes] is started with: the file, which is mapped, and room for its context. */
    fun neededBytes(sizeBytes: Long): Long = sizeBytes + sizeBytes / 3 + 256L * 1024 * 1024

    /** A plain sentence when a model of [sizeBytes] will not fit in [availableBytes] of free memory, else null. */
    fun memoryProblem(sizeBytes: Long, availableBytes: Long): String? {
        val needed = neededBytes(sizeBytes)
        if (availableBytes >= needed) return null
        return "This model needs about ${gigabytes(needed)} of free memory and this device has ${gigabytes(availableBytes)} free. Close other apps and try again."
    }

    /** The name its endpoint is listed under. A name with this ending is one Aive made, and removes when the app starts again (its server cannot outlive the app). */
    const val ENDPOINT_SUFFIX = " (this device)"

    fun endpointName(packageName: String): String = packageName.trim().take(40 - ENDPOINT_SUFFIX.length).trim() + ENDPOINT_SUFFIX

    /** The model name to ask for: the server runs one model and takes any name. */
    const val MODEL_NAME = "local"

    fun baseUrl(port: Int): String = "http://127.0.0.1:$port/v1"

    /** The Termux package that holds `llama-server`. */
    const val TERMUX_PACKAGE = "llama-cpp"
    const val SERVER_PROGRAM = "llama-server"

    /** The environment variable `llama-server` reads its key from. */
    const val KEY_VARIABLE = "LLAMA_API_KEY"
}
