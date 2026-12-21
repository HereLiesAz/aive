package com.hereliesaz.geministrator.memory

/**
 * The summary model engine, held by the native core: the epoch-8 Summary Synthesizer (the merged fp16 export), loaded once from its
 * installed directory and kept for the life of the handle (rust/crates/aive-ffi `SummaryEngine`; `aive_memory::specialist::QwenGenerator`
 * over ONNX Runtime). Rust owns the model, the prompt it was trained on and the reading of its answer; Kotlin only installs the files and
 * holds the handle. The pair-summary pass takes it as the summary chain's model engine ([consolidatePairSummariesNatively]).
 */
interface NativeSummaryEngine {
    /** Frees the model. The handle is not used afterwards. */
    fun close()
}

/**
 * Loads the export under [modelDirectory] (`model.onnx` with its external data, `tokenizer.json`, `config.json`) on the ONNX Runtime
 * library at [ortLibrary] (the app's own copy). A library or model that will not load throws [com.hereliesaz.geministrator.NativeCoreUnavailable];
 * there is no fallback.
 */
expect fun loadNativeSummaryEngine(modelDirectory: String, ortLibrary: String): NativeSummaryEngine

/**
 * The SummarySynthesizer stage set to its local model: the stage's own clerk is the deterministic one (the model was not trained on the
 * stage's packets, only to summarize paragraphs), and the model engine the Rust summary chain asks first is [engine]
 * ([AgentMemoryLayer.summarizerChainFor] hands it to the chain). Choosing the local model for the stage is choosing that engine.
 */
class NativeSummaryMicroAgent(
    override val model: MemoryMicroAgentModelSpec,
    val engine: NativeSummaryEngine,
    private val stageClerk: MemoryMicroAgent = ProgrammaticMemoryClerks.forRole(MemoryMicroAgentRole.SummarySynthesizer),
) : MemoryMicroAgent {
    override val role: MemoryMicroAgentRole = MemoryMicroAgentRole.SummarySynthesizer

    override suspend fun process(packet: MemoryWorkPacket): MemoryMutationBatch = stageClerk.process(packet)
}
