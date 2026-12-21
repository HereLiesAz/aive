package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking

/** Settings, Setup file, **Export this neighborhood**: what is saved, and what the keeper is told. */
class ProjectExportControlTest {
    private class Files(private val cancel: Boolean = false) : ProjectFileService {
        var saved: Pair<String, String>? = null
        override suspend fun detected(): List<ProjectFileDescriptor> = emptyList()
        override suspend fun saveDefault(fileName: String, content: String): ProjectFileDescriptor = error("not used")
        override suspend fun saveAs(fileName: String, content: String): ProjectFileDescriptor? {
            if (cancel) return null
            saved = fileName to content
            return ProjectFileDescriptor(fileName, fileName, "test")
        }
        override suspend fun read(descriptor: ProjectFileDescriptor): ProjectFileReadResult? = error("not used")
        override suspend fun chooseAndRead(): ProjectFileReadResult? = error("not used")
    }

    private val export = IveProjectExport("p", "Project", "Project-p.ive", "content")

    @Test
    fun theOpenProjectIsSavedWhereTheKeeperChooses() = runBlocking {
        val files = Files()
        assertEquals("Saved to Project-p.ive.", saveProjectExport(files, export))
        assertEquals("Project-p.ive" to "content", files.saved)
    }

    @Test
    fun nothingIsSavedWithoutAProjectOrWhenTheKeeperCancels() = runBlocking {
        val files = Files()
        assertEquals("No neighborhood is open.", saveProjectExport(files, null))
        assertEquals(null, files.saved)
        assertEquals("Nothing was saved.", saveProjectExport(Files(cancel = true), export))
    }
}
