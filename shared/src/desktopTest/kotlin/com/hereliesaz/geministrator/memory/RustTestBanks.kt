package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.runBlocking

/**
 * A memory bank the way the app holds one: a Rust-owned bank in a temporary file ([openNativeMemoryBank]), seeded with [initial] in one commit.
 * The Kotlin in-memory and settings stores this replaces are gone; a test that needs a bank builds it here, so it runs the same rules and the same
 * reads as the app. The result is not closable, so a [MemoryBanks] that holds it never closes it. A library that is missing is
 * [com.hereliesaz.geministrator.NativeCoreUnavailable], as everywhere else.
 *
 * [vectors], when given, stands in for the bank's saved vectors (the bank's own table is not read then).
 */
internal fun rustMemoryStore(
    initial: MemorySnapshot = MemorySnapshot(),
    allowExternalReferences: Boolean = false,
    vectors: MemoryVectorStore? = null,
): MemoryStore {
    val path = newTemporaryBankPath()
    fun open(external: Boolean) = checkNotNull(openNativeMemoryBank(path, external)) { "A test bank needs the native core" }
    val seed = MemoryStoreMutation(
        episodesToAdd = initial.episodes,
        sectionsToAdd = initial.sections,
        nodesToAdd = initial.nodes,
        edgesToAdd = initial.edges,
        queueUpserts = initial.queue,
        condensationDeclinesToAdd = initial.declinedCondensations,
    )
    val empty = seed.episodesToAdd.isEmpty() && seed.sectionsToAdd.isEmpty() && seed.nodesToAdd.isEmpty() &&
        seed.edgesToAdd.isEmpty() && seed.queueUpserts.isEmpty() && seed.condensationDeclinesToAdd.isEmpty()
    // The seed is written with external references allowed, as a snapshot a test builds by hand always was (nothing checked it against a bank);
    // the bank is then reopened with the rule the test asked for, which holds for every later write.
    if (!empty) {
        val seeding = open(external = true)
        check(runBlocking { seeding.commit(0L, seed) }) { "The test bank could not be seeded" }
        seeding.close()
    }
    val bank = open(allowExternalReferences)
    val given = vectors
    return if (given == null) {
        object : MemoryStore by bank {}
    } else {
        object : MemoryStore by bank {
            override val vectors: MemoryVectorStore = given
        }
    }
}

/** Banks for a test: [initial] are the banks given by workflow id, any other workflow gets an empty Rust-owned bank that may cite its ancestors' records. */
internal fun rustMemoryBanks(initial: Map<String, MemoryStore> = emptyMap()): MemoryBanks =
    MemoryBanks({ key -> initial[key] ?: rustMemoryStore(allowExternalReferences = true) }, InMemoryMemoryBankRegistry(initial.keys))
