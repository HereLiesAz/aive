package com.hereliesaz.geministrator.memory

import java.io.File

/**
 * The file of [workflowId]'s bank in [directory]: [prefix], the id's stem ([memoryBankFileStem]) and `.db`. A bank still under the name an
 * earlier version gave it is moved to this one, with its log files; when [readOnly], nothing is moved and the bank is where it is.
 */
fun memoryBankFile(directory: File, workflowId: String, prefix: String = "", readOnly: Boolean = false): File {
    val file = File(directory, "$prefix${memoryBankFileStem(workflowId)}.db")
    val former = File(directory, "$prefix${formerMemoryBankFileStem(workflowId)}.db")
    if (former == file || file.exists() || !former.isFile) return file
    if (readOnly) return former
    for (ending in listOf("-wal", "-shm", "")) {
        val part = File(former.path + ending)
        check(!part.exists() || part.renameTo(File(file.path + ending))) { "The memory bank ${part.name} could not be renamed" }
    }
    return file
}
