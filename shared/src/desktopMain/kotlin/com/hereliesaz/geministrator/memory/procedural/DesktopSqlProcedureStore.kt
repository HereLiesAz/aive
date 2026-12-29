package com.hereliesaz.geministrator.memory.procedural

import com.hereliesaz.geministrator.memory.MemoryLineage
import com.hereliesaz.geministrator.memory.memoryBankFileStem
import java.io.File

/**
 * One workflow's procedure bank on desktop, owned by Rust (docs/archive/RUST-MEMORY-SWITCHOVER.md, slice 6): Rust holds the one connection to the
 * workflow's file under [directory], and Kotlin's driver for it is not opened. A library that is missing or from another API version throws
 * [com.hereliesaz.geministrator.NativeCoreUnavailable]; there is no fallback.
 */
fun desktopProcedureStore(
    workflowId: String,
    directory: File = File(System.getProperty("user.home"), ".aive/memory/procedures"),
): ProcedureStore {
    directory.mkdirs()
    val file = File(directory, "${memoryBankFileStem(workflowId)}.db")
    val store = checkNotNull(openNativeProcedureStore(workflowId, file.absolutePath)) { "The desktop has a native core" }
    com.hereliesaz.geministrator.persistence.OwnerOnlyFiles.restrict(file)
    return store
}

/** Every workflow's procedure bank on desktop, each owned by Rust ([desktopProcedureStore]). */
fun desktopSqlProcedureCatalog(
    lineage: MemoryLineage,
    directory: File = File(System.getProperty("user.home"), ".aive/memory/procedures"),
): ProcedureBankCatalog = ProcedureBankCatalog(lineage) { id ->
    desktopProcedureStore(id, directory)
}
