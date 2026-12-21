package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.runBlocking

/**
 * What the programmatic associator would add to this snapshot, as Rust computes it (the Kotlin rules are gone; the Java goldens in
 * `rust/crates/aive-memory/tests/jvm_programmatic_parity.rs` keep the rule frozen). The snapshot is copied into a Rust-owned temporary bank
 * ([NativeBankMirror]) and associated there.
 */
internal fun MemorySnapshot.programmaticAssociationCandidates(nowEpochMillis: Long, limit: Int, overlapOnly: Boolean = false): List<MemoryEdge> = runBlocking {
    val path = NativeBankMirror(InMemoryMemoryStore(this@programmaticAssociationCandidates, allowExternalReferences = true)).path()
    associateProgrammaticallyNatively(path, nowEpochMillis, limit, overlapOnly)
}

/** What the lexical associator would add to this snapshot, as Rust computes it (the Kotlin rule is gone; `jvm_lexical_parity.rs` keeps it frozen). */
internal fun MemorySnapshot.lexicalAssociationCandidates(nowEpochMillis: Long, limit: Int): List<MemoryEdge> = runBlocking {
    val path = NativeBankMirror(InMemoryMemoryStore(this@lexicalAssociationCandidates, allowExternalReferences = true)).path()
    associateLexicallyNatively(path, nowEpochMillis, limit)
}
