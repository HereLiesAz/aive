package com.hereliesaz.geministrator.memory

import java.io.File

/**
 * One workflow's memory bank on desktop, owned by Rust (docs/archive/RUST-MEMORY-SWITCHOVER.md, slice 4): Rust holds the one connection to [file] and
 * Kotlin's driver for it is not opened. A
 * library that is missing or from another API version throws [com.hereliesaz.geministrator.NativeCoreUnavailable]; there is no fallback.
 */
fun desktopMemoryBank(file: File, allowExternalReferences: Boolean = false): ClosableMemoryStore {
    val store = checkNotNull(openNativeMemoryBank(file.absolutePath, allowExternalReferences)) { "The desktop has a native core" }
    com.hereliesaz.geministrator.persistence.OwnerOnlyFiles.restrict(file)
    return store
}

/** Every workflow's memory bank on desktop: one SQLite database per workflow run under [directory]/banks, each owned by Rust ([desktopMemoryBank]). */
fun desktopSqlMemoryBanks(
    directory: File = File(System.getProperty("user.home"), ".aive/memory"),
    settings: com.russhwolf.settings.Settings = com.russhwolf.settings.Settings(),
): MemoryBanks = MemoryBanks(
    openBank = { workflowId ->
        desktopMemoryBank(File(directory, "banks/${memoryBankFileStem(workflowId)}.db"), allowExternalReferences = true)
    },
    registry = SettingsMemoryBankRegistry(settings),
)
