package com.hereliesaz.geministrator.memory.procedural

import android.content.Context
import com.hereliesaz.geministrator.memory.MemoryLineage
import com.hereliesaz.geministrator.memory.memoryBankFile

/**
 * Android: procedure storage is separate from the per-workflow contextual-memory graph. Each workflow's bank is the database
 * `aive-procedure-<workflow>.db` in the app's database directory, owned by Rust (docs/archive/RUST-MEMORY-SWITCHOVER.md, slice 6): Rust holds the one
 * connection and Kotlin's driver for it is not opened. The file is the one the former Kotlin store wrote, so it opens as it stands. A
 * library that is missing or from another API version throws [com.hereliesaz.geministrator.NativeCoreUnavailable]; there is no fallback.
 */
fun androidSqlProcedureCatalog(
    context: Context,
    lineage: MemoryLineage,
): ProcedureBankCatalog = ProcedureBankCatalog(lineage) { workflowId ->
    val directory = checkNotNull(context.getDatabasePath("aive-procedure").parentFile)
    directory.mkdirs()
    val file = memoryBankFile(directory, workflowId, prefix = "aive-procedure-")
    checkNotNull(openNativeProcedureStore(workflowId, file.absolutePath)) { "Android has a native core" }
}
