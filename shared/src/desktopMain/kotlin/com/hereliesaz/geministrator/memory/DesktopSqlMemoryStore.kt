package com.hereliesaz.geministrator.memory

import app.cash.sqldelight.async.coroutines.synchronous
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.hereliesaz.geministrator.memory.db.MemoryDatabase
import java.io.File
import java.util.Properties

/** Opens (creating it if absent) the desktop memory database; `null` [file] means in-memory. */
fun desktopSqlMemoryStore(
    file: File? = File(System.getProperty("user.home"), ".aive/memory/memory.db"),
    allowExternalReferences: Boolean = false,
): SqlMemoryStore {
    file?.parentFile?.mkdirs()
    val url = file?.let { "jdbc:sqlite:${it.absolutePath}" } ?: JdbcSqliteDriver.IN_MEMORY
    val driver = JdbcSqliteDriver(url, Properties(), MemoryDatabase.Schema.synchronous())
    com.hereliesaz.geministrator.persistence.OwnerOnlyFiles.restrict(file)
    return SqlMemoryStore(driver, allowExternalReferences = allowExternalReferences, bankFilePath = file?.absolutePath)
}

/**
 * One workflow's memory bank on desktop, owned by Rust (docs/RUST-MEMORY-SWITCHOVER.md, slice 4): Rust holds the one connection to [file] and
 * Kotlin's driver for it is not opened. The file is the one [desktopSqlMemoryStore] writes, so a bank written by either is read by the other. A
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
