package com.hereliesaz.geministrator.memory

/**
 * Adds reproducible lexical/structural association evidence without invoking an inference model.
 *
 * This is intentionally separate from [MemoryProgrammaticAssociator]. The latter records facts
 * that can be proven from bookkeeping alone; this class records deterministic *heuristics* such as
 * a shared normalized action, code entity, or weak S/V/O signature. Metadata preserves that
 * distinction so downstream scoring and diagnostics never mistake reproducibility for certainty.
 *
 * The rule is Rust's alone (rust/crates/aive-memory consolidate/lexical_assoc.rs, under any `Lexicon`; the Java golden
 * `jvm_lexical_parity.rs` keeps it frozen): the bank's file is associated in place, and a store with no file, which only tests build, over a
 * [NativeBankMirror].
 */
class MemoryLexicalAssociator(
    private val store: MemoryStore,
    private val maxEdgesPerRefresh: Int = 256,
) {
    /** Rust's copy of a store that has no file of its own (tests only: every bank the app opens has one). */
    private val mirror by lazy { NativeBankMirror(store) }

    init {
        require(maxEdgesPerRefresh > 0)
    }

    /** Store revision right after this associator's own last commit; unchanged means nothing to derive. */
    private var settledRevision: Long? = null

    /**
     * Adds every currently derivable edge, committed [maxEdgesPerRefresh] at a time. Lexical rules read
     * no association edges, so one pass reaches the fixed point.
     */
    suspend fun refresh(nowEpochMillis: Long, shouldYield: () -> Boolean = { false }): Int {
        if (store.revision() == settledRevision) return 0
        val path = store.physicalBanks().firstOrNull()?.store?.bankFilePath
        val added = store.commitNativeEdgesInChunks(maxEdgesPerRefresh, shouldYield) {
            associateLexicallyNatively(path ?: mirror.path(), nowEpochMillis, Int.MAX_VALUE)
        }
        if (!shouldYield()) settledRevision = store.revision()
        return added
    }
}
