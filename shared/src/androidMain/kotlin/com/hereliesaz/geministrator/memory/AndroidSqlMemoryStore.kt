package com.hereliesaz.geministrator.memory

import android.content.Context
import app.cash.sqldelight.async.coroutines.synchronous
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.hereliesaz.geministrator.memory.db.MemoryDatabase

/** Opens (creating it if absent) the Android memory database in the app's database directory. */
fun androidSqlMemoryStore(context: Context, name: String = "aive-memory.db", allowExternalReferences: Boolean = false): SqlMemoryStore =
    SqlMemoryStore(
        AndroidSqliteDriver(MemoryDatabase.Schema.synchronous(), context, name),
        allowExternalReferences = allowExternalReferences,
        bankFilePath = context.getDatabasePath(name).absolutePath,
    )

/**
 * One workflow's memory bank on Android, owned by Rust (docs/RUST-MEMORY-SWITCHOVER.md, slice 4): Rust holds the one connection to the database
 * file [name] in the app's database directory and Kotlin's driver for it is not opened. The file is the one [androidSqlMemoryStore] writes (same
 * schema, same path), so a bank written by either is read by the other. A library that is missing or from another API version throws
 * [com.hereliesaz.geministrator.NativeCoreUnavailable]; there is no fallback.
 */
fun androidMemoryBank(context: Context, name: String, allowExternalReferences: Boolean = false): ClosableMemoryStore =
    checkNotNull(openNativeMemoryBank(context.getDatabasePath(name).absolutePath, allowExternalReferences)) { "Android has a native core" }

/** Every workflow's memory bank on Android: one database per workflow run (`aive-memory-<workflow>.db`), each owned by Rust ([androidMemoryBank]). */
fun androidSqlMemoryBanks(context: Context): MemoryBanks = MemoryBanks(
    openBank = { workflowId -> androidMemoryBank(context, "aive-memory-${memoryBankFileStem(workflowId)}.db", allowExternalReferences = true) },
    registry = SettingsMemoryBankRegistry(com.russhwolf.settings.Settings()),
)
