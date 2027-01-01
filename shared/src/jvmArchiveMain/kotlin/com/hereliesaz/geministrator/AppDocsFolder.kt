package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.retrieval.AiveDocsResources
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private val unpacking = Mutex()

/**
 * Writes the packed documentation into [directory], replacing what an earlier version left there, and records where it is
 * ([AppDocs]). [directory] is the app's alone: it is deleted first. Once per process; a failure leaves no location.
 */
suspend fun unpackAppDocs(directory: File, load: suspend () -> Map<String, String> = { AiveDocsResources.load() }): Unit = unpacking.withLock {
    if (AppDocs.location != null) return@withLock
    val pages = load()
    if (pages.isEmpty()) return@withLock
    withContext(Dispatchers.IO) {
        runCatching {
            directory.deleteRecursively()
            pages.forEach { (name, text) ->
                val file = File(directory, name)
                file.parentFile?.mkdirs()
                file.writeText(text)
            }
        }.onSuccess { AppDocs.installed(directory.absolutePath, pages) }
    }
}
