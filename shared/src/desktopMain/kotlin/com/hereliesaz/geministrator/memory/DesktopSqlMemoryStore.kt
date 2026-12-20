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

/** Every workflow's memory bank on desktop: one SQLite database per workflow run under [directory]/banks. */
fun desktopSqlMemoryBanks(
    directory: File = File(System.getProperty("user.home"), ".aive/memory"),
    settings: com.russhwolf.settings.Settings = com.russhwolf.settings.Settings(),
): MemoryBanks = MemoryBanks(
    openBank = { workflowId ->
        desktopSqlMemoryStore(File(directory, "banks/${memoryBankFileStem(workflowId)}.db"), allowExternalReferences = true)
    },
    registry = SettingsMemoryBankRegistry(settings),
)
