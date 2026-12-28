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
 * seen where it happens and the stage does not quietly run without it. [refusal] says why the model must not be loaded now (too little
 * memory), and then there is no engine either: loading anyway gets the whole app killed.
 */
class NativeSummaryEngines(
    private val installedDirectory: () -> String?,
    private val ortLibrary: () -> String,
    private val refusal: (modelDirectory: String) -> String? = { null },
    private val load: (modelDirectory: String, ortLibrary: String) -> NativeSummaryEngine = ::loadNativeSummaryEngine,
) {
    /** Why the installed model was not loaded the last time it was asked for; null when it was, or nothing is installed. */
    var refused: String? = null
        private set

    private var held: Pair<String, NativeSummaryEngine>? = null

    /** The loaded engine, or null when the export is not installed. */
    fun engine(): NativeSummaryEngine? = synchronized(this) {
        val directory = installedDirectory()
        val current = held
        refused = null
        when {
            directory == null -> {
                release()
                null
            }
            current != null && current.first == directory -> current.second
            else -> {
                release()
                refused = refusal(directory)
                if (refused != null) null else load(directory, ortLibrary()).also { held = directory to it }
            }
        }
    }

    /** Frees the held model (the export is being removed). */
    fun release() = synchronized(this) {
        held?.second?.close()
        held = null
    }
}
