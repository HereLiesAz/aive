package com.hereliesaz.geministrator.memory

import uniffi.aive_ffi.SummaryEngine

internal class UniffiSummaryEngine(val engine: SummaryEngine) : NativeSummaryEngine {
    override fun close() = engine.close()
}

actual fun loadNativeSummaryEngine(modelDirectory: String, ortLibrary: String): NativeSummaryEngine = refusing {
    UniffiSummaryEngine(SummaryEngine.load(modelDirectory, ortLibrary))
}

/**
 * The platform's Summary Synthesizer: loaded from its installed directory the first time it is asked for (at install or at start, whichever
 * comes first), held, and dropped when the model is removed or replaced. [installedDirectory] is null while nothing is installed (no
 * engine); a model that is installed but will not load throws [com.hereliesaz.geministrator.NativeCoreUnavailable], so a broken install is
 * seen where it happens and the stage does not quietly run without it.
 */
class NativeSummaryEngines(
    private val installedDirectory: () -> String?,
    private val ortLibrary: () -> String,
    private val load: (modelDirectory: String, ortLibrary: String) -> NativeSummaryEngine = ::loadNativeSummaryEngine,
) {
    private var held: Pair<String, NativeSummaryEngine>? = null

    /** The loaded engine, or null when the export is not installed. */
    fun engine(): NativeSummaryEngine? = synchronized(this) {
        val directory = installedDirectory()
        val current = held
        when {
            directory == null -> {
                release()
                null
            }
            current != null && current.first == directory -> current.second
            else -> {
                release()
                load(directory, ortLibrary()).also { held = directory to it }
            }
        }
    }

    /** Frees the held model (the export is being removed). */
    fun release() = synchronized(this) {
        held?.second?.close()
        held = null
    }
}
