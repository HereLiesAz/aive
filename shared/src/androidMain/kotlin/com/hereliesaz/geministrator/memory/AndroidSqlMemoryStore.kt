package com.hereliesaz.geministrator.memory

import android.content.Context

/**
 * One workflow's memory bank on Android, owned by Rust (docs/archive/RUST-MEMORY-SWITCHOVER.md, slice 4): Rust holds the one connection to the database
 * file [name] in the app's database directory and Kotlin's driver for it is not opened. The file keeps the bank schema Rust writes. A library that is missing or from another API version throws
 * [com.hereliesaz.geministrator.NativeCoreUnavailable]; there is no fallback.
 */
fun androidMemoryBank(context: Context, name: String, allowExternalReferences: Boolean = false): ClosableMemoryStore =
    checkNotNull(openNativeMemoryBank(context.getDatabasePath(name).absolutePath, allowExternalReferences)) { "Android has a native core" }

/** Every workflow's memory bank on Android: one database per workflow run (`aive-memory-<workflow>.db`), each owned by Rust ([androidMemoryBank]). */
fun androidSqlMemoryBanks(context: Context): MemoryBanks = MemoryBanks(
    openBank = { workflowId ->
        val directory = checkNotNull(context.getDatabasePath("aive-memory").parentFile)
        androidMemoryBank(context, memoryBankFile(directory, workflowId, prefix = "aive-memory-").name, allowExternalReferences = true)
    },
    registry = SettingsMemoryBankRegistry(com.russhwolf.settings.Settings()),
)
