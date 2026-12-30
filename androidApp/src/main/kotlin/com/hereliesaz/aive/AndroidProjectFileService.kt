package com.hereliesaz.aive

import java.io.ByteArrayOutputStream
import com.hereliesaz.geministrator.AttachmentKind
import com.hereliesaz.geministrator.PromptAttachments
import com.hereliesaz.geministrator.PromptAttachment
import android.provider.DocumentsContract
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.hereliesaz.geministrator.IVE_FILE_EXTENSION
import com.hereliesaz.geministrator.memory.ChatArchiveDocument
import com.hereliesaz.geministrator.memory.readChatArchive
import com.hereliesaz.geministrator.IVE_MIME_TYPE
import com.hereliesaz.geministrator.ProjectFileDescriptor
import com.hereliesaz.geministrator.ProjectFileReadResult
import com.hereliesaz.geministrator.ProjectFileService
import com.hereliesaz.geministrator.RoleSurfaceFilePicker
import com.hereliesaz.geministrator.SETUP_FILE_MIME_TYPE
import com.hereliesaz.geministrator.memory.MEMORY_BACKUP_MIME_TYPE
import com.hereliesaz.geministrator.memory.asMemoryBackupFileName
import com.hereliesaz.geministrator.TRAINING_EXAMPLES_MIME_TYPE
import com.hereliesaz.geministrator.asSetupFileName
import com.hereliesaz.geministrator.asIveFileName
import com.hereliesaz.geministrator.asJsonFileName
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class AndroidProjectFileService(
    private val activity: ComponentActivity,
) : ProjectFileService, RoleSurfaceFilePicker {
    private val context = activity.applicationContext
    private val resolver = activity.contentResolver
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    private var pendingOpen: CompletableDeferred<Uri?>? = null
    private var pendingCreate: CompletableDeferred<Uri?>? = null
    private var pendingSetupCreate: CompletableDeferred<Uri?>? = null
    private var pendingMemoryCreate: CompletableDeferred<Uri?>? = null
    private var pendingJsonCreate: CompletableDeferred<Uri?>? = null

    private val openLauncher = activity.registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        pendingOpen?.complete(uri)
        pendingOpen = null
    }

    private val createLauncher = activity.registerForActivityResult(
        ActivityResultContracts.CreateDocument(IVE_MIME_TYPE),
    ) { uri ->
        pendingCreate?.complete(uri)
        pendingCreate = null
    }

    private val createSetupLauncher = activity.registerForActivityResult(
        ActivityResultContracts.CreateDocument(SETUP_FILE_MIME_TYPE),
    ) { uri ->
        pendingSetupCreate?.complete(uri)
        pendingSetupCreate = null
    }

    private val createMemoryLauncher = activity.registerForActivityResult(
        ActivityResultContracts.CreateDocument(MEMORY_BACKUP_MIME_TYPE),
    ) { uri ->
        pendingMemoryCreate?.complete(uri)
        pendingMemoryCreate = null
    }

    private val createJsonLauncher = activity.registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        pendingJsonCreate?.complete(uri)
        pendingJsonCreate = null
    }

    private var pendingTrainingCreate: CompletableDeferred<Uri?>? = null

    private val createTrainingLauncher = activity.registerForActivityResult(
        ActivityResultContracts.CreateDocument(TRAINING_EXAMPLES_MIME_TYPE),
    ) { uri ->
        pendingTrainingCreate?.complete(uri)
        pendingTrainingCreate = null
    }

    private var pendingAttachments: CompletableDeferred<List<Uri>>? = null

    private val attachFilesLauncher = activity.registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        pendingAttachments?.complete(uris)
        pendingAttachments = null
    }

    private val attachFolderLauncher = activity.registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        pendingAttachments?.complete(listOfNotNull(uri))
        pendingAttachments = null
    }

    override val canAttach: Boolean get() = true

    override suspend fun chooseAttachments(kind: AttachmentKind): List<PromptAttachment> {
        if (pendingAttachments != null) return emptyList()
        val deferred = CompletableDeferred<List<Uri>>()
        pendingAttachments = deferred
        withContext(Dispatchers.Main.immediate) {
            when (kind) {
                AttachmentKind.Folder -> attachFolderLauncher.launch(null)
                AttachmentKind.Files -> attachFilesLauncher.launch(arrayOf("*/*"))
                // The document picker, not the photo picker: that one stops at a fixed count.
                AttachmentKind.Photos -> attachFilesLauncher.launch(arrayOf("image/*"))
            }
        }
        val picked = deferred.await()
        return withContext(Dispatchers.IO) {
            if (kind != AttachmentKind.Folder) {
                picked.mapNotNull { uri -> attachment(uri, descriptorForUri(uri).displayName) }
            } else {
                picked.firstOrNull()?.let { tree -> folderAttachments(tree) }.orEmpty()
            }
        }
    }

    private fun attachment(uri: Uri, name: String): PromptAttachment? = runCatching {
        resolver.openInputStream(uri)?.use { input ->
            val bytes = ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (bytes.size() < PromptAttachments.MAX_FILE_BYTES) {
                val read = input.read(buffer)
                if (read < 0) break
                bytes.write(buffer, 0, read)
            }
            PromptAttachments.read(name, bytes.toByteArray())
        }
    }.getOrNull()

    private fun folderAttachments(tree: Uri): List<PromptAttachment> {
        val out = mutableListOf<PromptAttachment>()
        var others = 0
        val waiting = ArrayDeque(listOf(DocumentsContract.getTreeDocumentId(tree) to ""))
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        while (waiting.isNotEmpty()) {
            val (folderId, path) = waiting.removeFirst()
            runCatching {
                resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, folderId), columns, null, null, null)?.use { rows ->
                    while (rows.moveToNext()) {
                        val id = rows.getString(0)
                        val name = rows.getString(1)
                        if (rows.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) {
                            if (name !in PromptAttachments.SKIPPED_FOLDERS) waiting.add(id to "$path$name/")
                        } else {
                            val picture = rows.getString(2)?.startsWith("image/") == true
                            if (picture || others < PromptAttachments.MAX_FOLDER_FILES) {
                                if (!picture) others++
                                attachment(DocumentsContract.buildDocumentUriUsingTree(tree, id), path + name)?.let(out::add)
                            }
                        }
                    }
                }
            }
        }
        return out
    }

    override suspend fun detected(): List<ProjectFileDescriptor> = withContext(Dispatchers.IO) {
        val detected = linkedMapOf<String, ProjectFileDescriptor>()
        projectDirectory().listFiles()
            .orEmpty()
            .asSequence()
            .filter { it.isFile && it.name.endsWith(IVE_FILE_EXTENSION, ignoreCase = true) }
            .sortedByDescending(File::lastModified)
            .forEach { file ->
                val descriptor = fileDescriptor(file)
                detected[descriptor.id] = descriptor
            }

        recentLocations().forEach { location ->
            runCatching { descriptorForUri(Uri.parse(location)) }
                .getOrNull()
                ?.let { detected[it.id] = it }
        }

        val lastLocation = preferences.getString(LAST_LOCATION_KEY, null)
        detected.values
            .sortedWith(
                compareByDescending<ProjectFileDescriptor> { it.id == lastLocation }
                    .thenByDescending { it.modifiedAtEpochMillis ?: Long.MIN_VALUE }
                    .thenBy { it.displayName.lowercase() },
            )
    }

    override suspend fun saveDefault(fileName: String, content: String): ProjectFileDescriptor =
        withContext(Dispatchers.IO) {
            val directory = projectDirectory().apply { mkdirs() }
            val destination = File(directory, fileName.asIveFileName())
            val temporary = File(directory, destination.name + ".tmp")
            temporary.writeText(content)
            // One atomic replace: deleting the old file first left a window with no project file at all.
            try {
                try {
                    java.nio.file.Files.move(
                        temporary.toPath(),
                        destination.toPath(),
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    )
                } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                    java.nio.file.Files.move(temporary.toPath(), destination.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                }
            } catch (failure: java.io.IOException) {
                temporary.delete()
                throw IllegalStateException("Could not save ${destination.name}", failure)
            }
            fileDescriptor(destination).also { descriptor ->
                rememberLocation(descriptor.id, includeRecent = false)
            }
        }

    override suspend fun saveAs(fileName: String, content: String): ProjectFileDescriptor? {
        val uri = chooseCreateUri(fileName.asIveFileName()) ?: return null
        withContext(Dispatchers.IO) {
            writeNewDocument(uri, content, "project file")
            rememberUri(uri)
        }
        return withContext(Dispatchers.IO) { descriptorForUri(uri) }
    }

    override suspend fun read(descriptor: ProjectFileDescriptor): ProjectFileReadResult? =
        withContext(Dispatchers.IO) {
            val uri = Uri.parse(descriptor.id)
            val content = readUri(uri) ?: return@withContext null
            rememberUri(uri)
            ProjectFileReadResult(
                descriptor = descriptorForUri(uri),
                content = content,
            )
        }

    override suspend fun chooseAndRead(): ProjectFileReadResult? {
        val uri = chooseOpenUri(
            arrayOf(IVE_MIME_TYPE, "application/json", "application/octet-stream", "*/*"),
            requestWrite = false,
        ) ?: return null
        return withContext(Dispatchers.IO) {
            rememberUri(uri)
            val content = readUri(uri) ?: return@withContext null
            ProjectFileReadResult(
                descriptor = descriptorForUri(uri),
                content = content,
            )
        }
    }

    override suspend fun saveSetupFileAs(fileName: String, content: String): ProjectFileDescriptor? {
        check(pendingSetupCreate == null) { "A setup file save picker is already open" }
        val deferred = CompletableDeferred<Uri?>()
        pendingSetupCreate = deferred
        withContext(Dispatchers.Main.immediate) {
            createSetupLauncher.launch(fileName.asSetupFileName())
        }
        val uri = deferred.await() ?: return null
        return withContext(Dispatchers.IO) {
            writeNewDocument(uri, content, "setup file")
            descriptorForUri(uri)
        }
    }

    override suspend fun chooseAndReadSetupFile(): ProjectFileReadResult? {
        // No persistable permission and no recents: a setup file holds sealed credentials and is
        // read once.
        check(pendingOpen == null) { "A document picker is already open" }
        val deferred = CompletableDeferred<Uri?>()
        pendingOpen = deferred
        withContext(Dispatchers.Main.immediate) {
            openLauncher.launch(arrayOf(SETUP_FILE_MIME_TYPE, "application/json", "application/octet-stream", "*/*"))
        }
        val uri = deferred.await() ?: return null
        return withContext(Dispatchers.IO) {
            val content = readUri(uri) ?: return@withContext null
            ProjectFileReadResult(descriptor = descriptorForUri(uri), content = content)
        }
    }

    override suspend fun saveMemoryBackupAs(fileName: String, content: String): ProjectFileDescriptor? {
        check(pendingMemoryCreate == null) { "A memory backup save picker is already open" }
        val deferred = CompletableDeferred<Uri?>()
        pendingMemoryCreate = deferred
        withContext(Dispatchers.Main.immediate) {
            createMemoryLauncher.launch(fileName.asMemoryBackupFileName())
        }
        val uri = deferred.await() ?: return null
        return withContext(Dispatchers.IO) {
            writeNewDocument(uri, content, "memory backup")
            descriptorForUri(uri)
        }
    }

    override val canSaveJson: Boolean get() = true

    override suspend fun saveJsonAs(fileName: String, content: String): ProjectFileDescriptor? {
        check(pendingJsonCreate == null) { "A save picker is already open" }
        val deferred = CompletableDeferred<Uri?>()
        pendingJsonCreate = deferred
        withContext(Dispatchers.Main.immediate) {
            createJsonLauncher.launch(fileName.asJsonFileName())
        }
        val uri = deferred.await() ?: return null
        return withContext(Dispatchers.IO) {
            writeNewDocument(uri, content, "file")
            descriptorForUri(uri)
        }
    }

    override suspend fun saveTrainingExamplesAs(fileName: String, content: String): ProjectFileDescriptor? {
        check(pendingTrainingCreate == null) { "A save picker for training examples is already open" }
        val deferred = CompletableDeferred<Uri?>()
        pendingTrainingCreate = deferred
        withContext(Dispatchers.Main.immediate) {
            createTrainingLauncher.launch(fileName)
        }
        val uri = deferred.await() ?: return null
        return withContext(Dispatchers.IO) {
            writeNewDocument(uri, content, "training examples")
            descriptorForUri(uri)
        }
    }

    override suspend fun chooseAndReadMemoryBackup(): ProjectFileReadResult? {
        // No persistable permission and no recents: a sealed backup is read once.
        check(pendingOpen == null) { "A document picker is already open" }
        val deferred = CompletableDeferred<Uri?>()
        pendingOpen = deferred
        withContext(Dispatchers.Main.immediate) {
            openLauncher.launch(arrayOf(MEMORY_BACKUP_MIME_TYPE, "application/json", "application/octet-stream", "*/*"))
        }
        val uri = deferred.await() ?: return null
        return withContext(Dispatchers.IO) {
            val content = readUri(uri) ?: return@withContext null
            ProjectFileReadResult(descriptor = descriptorForUri(uri), content = content)
        }
    }

    /** Read the selected history export once, without adding it to project recents. */
    override suspend fun chooseChatArchive(): List<ChatArchiveDocument>? {
        check(pendingOpen == null) { "A document picker is already open" }
        val deferred = CompletableDeferred<Uri?>()
        pendingOpen = deferred
        withContext(Dispatchers.Main.immediate) {
            openLauncher.launch(arrayOf("application/zip", "application/json", "text/*", "application/octet-stream", "*/*"))
        }
        val uri = deferred.await() ?: return null
        return withContext(Dispatchers.IO) {
            val name = descriptorForUri(uri).displayName
            resolver.openInputStream(uri)?.use { readChatArchive(name, it) }
                ?: error("Could not open the selected archive.")
        }
    }

    override suspend fun chooseSpreadsheet(): String? =
        chooseOpenUri(
            arrayOf(
                "text/csv",
                "text/tab-separated-values",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "application/vnd.ms-excel",
                "application/octet-stream",
                "*/*",
            ),
            requestWrite = true,
        )?.toString()

    override suspend fun chooseSqliteDatabase(): String? =
        chooseOpenUri(
            arrayOf(
                "application/vnd.sqlite3",
                "application/x-sqlite3",
                "application/octet-stream",
                "*/*",
            ),
            requestWrite = false,
        )?.toString()

    private suspend fun chooseOpenUri(
        mimeTypes: Array<String>,
        requestWrite: Boolean,
    ): Uri? {
        check(pendingOpen == null) { "A document picker is already open" }
        val deferred = CompletableDeferred<Uri?>()
        pendingOpen = deferred
        withContext(Dispatchers.Main.immediate) {
            openLauncher.launch(mimeTypes)
        }
        val uri = deferred.await()
        uri?.let {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                if (requestWrite) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0
            runCatching {
                resolver.takePersistableUriPermission(it, flags)
            }
        }
        return uri
    }

    private suspend fun chooseCreateUri(fileName: String): Uri? {
        check(pendingCreate == null) { "A project save picker is already open" }
        val deferred = CompletableDeferred<Uri?>()
        pendingCreate = deferred
        withContext(Dispatchers.Main.immediate) {
            createLauncher.launch(fileName)
        }
        val uri = deferred.await()
        uri?.let {
            runCatching {
                resolver.takePersistableUriPermission(
                    it,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
        }
        return uri
    }

    private fun projectDirectory(): File {
        val root = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir
        return File(root, "The Aive/Projects")
    }

    private fun fileDescriptor(file: File): ProjectFileDescriptor = ProjectFileDescriptor(
        id = Uri.fromFile(file).toString(),
        displayName = file.name,
        locationLabel = file.parentFile?.absolutePath ?: file.absolutePath,
        modifiedAtEpochMillis = file.lastModified().takeIf { it > 0L },
    )

    private fun descriptorForUri(uri: Uri): ProjectFileDescriptor {
        if (uri.scheme == "file") {
            return fileDescriptor(File(requireNotNull(uri.path)))
        }
        var displayName: String? = null
        runCatching {
            resolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        .takeIf { it >= 0 }
                        ?.let { displayName = cursor.getString(it) }
                }
            }
        }
        return ProjectFileDescriptor(
            id = uri.toString(),
            displayName = displayName?.takeIf(String::isNotBlank) ?: "project$IVE_FILE_EXTENSION",
            locationLabel = uri.toString(),
            modifiedAtEpochMillis = null,
        )
    }

    /**
     * Writes [content] to a document the save picker just created. Mode "w", not "wt": the file is
     * new, and some providers (cloud ones especially) accept "wt" yet keep an empty file. Reads the
     * document back so an empty save is reported instead of discovered at import.
     */
    private fun writeNewDocument(uri: Uri, content: String, label: String) {
        val bytes = content.encodeToByteArray()
        (resolver.openOutputStream(uri, "w") ?: error("Could not open the selected $label for writing")).use { output ->
            output.write(bytes)
            output.flush()
        }
        val written = runCatching { resolver.openInputStream(uri)?.use { it.readBytes().size } }.getOrNull()
        check(written == null || written > 0) {
            "The selected location kept an empty $label. Save it to on-device storage (Downloads) instead."
        }
    }

    private fun readUri(uri: Uri): String? = when (uri.scheme) {
        "file" -> uri.path?.let(::File)?.takeIf(File::isFile)?.readText()
        else -> resolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
    }

    // Android does not keep the order of a stored string set, so the order lives in its own
    // newline-free ordered string (oldest first) next to the set; the set is kept for readers
    // and for locations stored before the order existed.
    private fun recentLocations(): Set<String> = orderedRecentLocations().toSet()

    private fun orderedRecentLocations(): List<String> {
        val stored = preferences.getStringSet(RECENT_LOCATIONS_KEY, emptySet()).orEmpty()
        val order = preferences.getString(RECENT_ORDER_KEY, null).orEmpty()
            .split('\n').filter { it in stored }
        return order + stored.filter { it !in order }
    }

    private fun rememberUri(uri: Uri) {
        rememberLocation(uri.toString(), includeRecent = uri.scheme == "content")
    }

    private fun rememberLocation(location: String, includeRecent: Boolean) {
        val editor = preferences.edit().putString(LAST_LOCATION_KEY, location)
        if (includeRecent) {
            val next = orderedRecentLocations().toMutableList().apply {
                remove(location)
                add(location)
                while (size > MAX_RECENT_FILES) {
                    removeAt(0)
                }
            }
            editor.putStringSet(RECENT_LOCATIONS_KEY, next.toSet())
            editor.putString(RECENT_ORDER_KEY, next.joinToString("\n"))
        }
        check(editor.commit()) {
            "Could not persist recent project-file location"
        }
    }

    private companion object {
        const val PREFERENCES_NAME = "aive.project-files.v1"
        const val RECENT_LOCATIONS_KEY = "recent"
        const val RECENT_ORDER_KEY = "recent_order"
        const val LAST_LOCATION_KEY = "last-location"
        const val MAX_RECENT_FILES = 24
    }
}
