package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.PromptImageStore
import java.io.File
import java.io.ByteArrayOutputStream
import java.awt.image.BufferedImage
import java.awt.Image
import javax.imageio.ImageIO
import com.hereliesaz.geministrator.PromptImages
import com.hereliesaz.geministrator.AttachmentKind
import com.hereliesaz.geministrator.memory.ChatArchiveDocument
import com.hereliesaz.geministrator.memory.MEMORY_BACKUP_EXTENSION
import com.hereliesaz.geministrator.memory.asMemoryBackupFileName
import com.hereliesaz.geministrator.memory.readChatArchive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.prefs.Preferences
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

internal class DesktopProjectFileService(
    private val preferences: Preferences = Preferences.userRoot().node(PREFERENCES_NODE),
    private val home: String = System.getProperty("user.home"),
) : ProjectFileService {
    init {
        val folder = File(home, ".aive/prompt-images")
        PromptImages.store = object : PromptImageStore {
            override fun save(id: String, bytes: ByteArray) {
                folder.mkdirs()
                File(folder, id).writeBytes(bytes)
            }

            override fun load(id: String): ByteArray? = File(folder, id).takeIf { it.isFile }?.readBytes()
        }
    }

    override suspend fun detected(): List<ProjectFileDescriptor> {
        val detected = linkedMapOf<String, ProjectFileDescriptor>()
        val directory = projectDirectory()
        if (Files.isDirectory(directory)) {
            Files.list(directory).use { paths ->
                paths
                    .filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(IVE_FILE_EXTENSION, true) }
                    .forEach { path ->
                        descriptor(path)?.let { detected[it.id] = it }
                    }
            }
        }
        recentPaths().forEach { raw ->
            runCatching { Path.of(raw) }
                .getOrNull()
                ?.takeIf(Files::isRegularFile)
                ?.let(::descriptor)
                ?.let { detected[it.id] = it }
        }
        val lastPath = preferences.get(LAST_KEY, "").trim()
        return detected.values.sortedWith(
            compareByDescending<ProjectFileDescriptor> { it.id == lastPath }
                .thenByDescending { it.modifiedAtEpochMillis ?: Long.MIN_VALUE }
                .thenBy { it.displayName.lowercase() },
        )
    }

    override suspend fun saveDefault(fileName: String, content: String): ProjectFileDescriptor {
        val directory = projectDirectory()
        Files.createDirectories(directory)
        val destination = directory.resolve(fileName.asIveFileName())
        writeAtomically(destination, content)
        remember(destination)
        return requireNotNull(descriptor(destination))
    }

    override suspend fun saveAs(fileName: String, content: String): ProjectFileDescriptor? {
        val chooser = projectChooser().apply {
            dialogTitle = "Save The Aive project"
            selectedFile = projectDirectory().resolve(fileName.asIveFileName()).toFile()
        }
        if (chooser.showSaveDialog(null) != JFileChooser.APPROVE_OPTION) return null
        var selected = chooser.selectedFile.toPath().toAbsolutePath().normalize()
        if (!selected.fileName.toString().endsWith(IVE_FILE_EXTENSION, ignoreCase = true)) {
            selected = selected.resolveSibling(selected.fileName.toString().asIveFileName())
        }
        selected.parent?.let(Files::createDirectories)
        writeAtomically(selected, content)
        remember(selected)
        return requireNotNull(descriptor(selected))
    }

    override suspend fun read(descriptor: ProjectFileDescriptor): ProjectFileReadResult? {
        val path = runCatching { Path.of(descriptor.id) }.getOrNull() ?: return null
        if (!Files.isRegularFile(path)) return null
        remember(path)
        return ProjectFileReadResult(
            descriptor = requireNotNull(descriptor(path)),
            content = Files.readString(path),
        )
    }

    override suspend fun chooseAndRead(): ProjectFileReadResult? {
        val chooser = projectChooser().apply {
            dialogTitle = "Open The Aive project"
            currentDirectory = projectDirectory().toFile()
        }
        if (chooser.showOpenDialog(null) != JFileChooser.APPROVE_OPTION) return null
        val path = chooser.selectedFile.toPath().toAbsolutePath().normalize()
        if (!Files.isRegularFile(path)) return null
        remember(path)
        return ProjectFileReadResult(
            descriptor = requireNotNull(descriptor(path)),
            content = Files.readString(path),
        )
    }

    override val canAttach: Boolean get() = true

    override suspend fun chooseAttachments(kind: AttachmentKind): List<PromptAttachment> {
        val folder = kind == AttachmentKind.Folder
        val chooser = JFileChooser().apply {
            fileSelectionMode = if (folder) JFileChooser.DIRECTORIES_ONLY else JFileChooser.FILES_ONLY
            isMultiSelectionEnabled = !folder
            if (kind == AttachmentKind.Photos) {
                fileFilter = FileNameExtensionFilter("Photos", "jpg", "jpeg", "png", "gif", "webp")
                isAcceptAllFileFilterUsed = false
            }
        }
        if (chooser.showOpenDialog(null) != JFileChooser.APPROVE_OPTION) return emptyList()
        // Off the UI thread: a big folder or a slow mount must not freeze the window.
        return withContext(Dispatchers.IO) { readAttachments(chooser, folder) }
    }

    private fun readAttachments(chooser: JFileChooser, folder: Boolean): List<PromptAttachment> {
        val files = if (folder) {
            chooser.selectedFile.walkTopDown()
                .onEnter { it == chooser.selectedFile || it.name !in PromptAttachments.SKIPPED_FOLDERS }
                .filter { it.isFile }
        } else {
            chooser.selectedFiles.asSequence()
        }
        return files.take(PromptAttachments.MAX_FILES).mapNotNull { file ->
            runCatching {
                val name = if (folder) file.relativeTo(chooser.selectedFile).invariantSeparatorsPath else file.name
                val bytes = file.inputStream().use { it.readNBytes(PromptAttachments.MAX_FILE_BYTES) }
                PromptAttachments.read(name, shrunk(file, bytes) ?: bytes)
            }.getOrNull()
        }.toList()
    }

    /** A picture too big to send, made into a smaller JPEG; null to leave [bytes] be. */
    private fun shrunk(file: File, bytes: ByteArray): ByteArray? {
        if (PromptImages.mediaType(bytes) == null || bytes.size <= PromptImages.MAX_IMAGE_BYTES) return null
        val source = ImageIO.read(file) ?: return null
        val scale = minOf(1.0, 1568.0 / maxOf(source.width, source.height))
        val small = BufferedImage((source.width * scale).toInt(), (source.height * scale).toInt(), BufferedImage.TYPE_INT_RGB)
        small.createGraphics().apply {
            drawImage(source.getScaledInstance(small.width, small.height, Image.SCALE_SMOOTH), 0, 0, null)
            dispose()
        }
        return ByteArrayOutputStream().also { ImageIO.write(small, "jpg", it) }.toByteArray()
    }

    override suspend fun saveSetupFileAs(fileName: String, content: String): ProjectFileDescriptor? {
        val chooser = setupChooser().apply {
            dialogTitle = "Save The Aive setup file"
            selectedFile = setupDirectory().resolve(fileName.asSetupFileName()).toFile()
        }
        if (chooser.showSaveDialog(null) != JFileChooser.APPROVE_OPTION) return null
        var selected = chooser.selectedFile.toPath().toAbsolutePath().normalize()
        if (!selected.fileName.toString().endsWith(SETUP_FILE_EXTENSION, ignoreCase = true)) {
            selected = selected.resolveSibling(selected.fileName.toString().asSetupFileName())
        }
        selected.parent?.let(Files::createDirectories)
        writeAtomically(selected, content)
        return requireNotNull(descriptor(selected))
    }

    override suspend fun chooseAndReadSetupFile(): ProjectFileReadResult? {
        val chooser = setupChooser().apply {
            dialogTitle = "Open The Aive setup file"
            currentDirectory = setupDirectory().toFile()
        }
        if (chooser.showOpenDialog(null) != JFileChooser.APPROVE_OPTION) return null
        val path = chooser.selectedFile.toPath().toAbsolutePath().normalize()
        if (!Files.isRegularFile(path)) return null
        return ProjectFileReadResult(
            descriptor = requireNotNull(descriptor(path)),
            content = Files.readString(path),
        )
    }

    override suspend fun saveMemoryBackupAs(fileName: String, content: String): ProjectFileDescriptor? {
        val chooser = memoryBackupChooser().apply {
            dialogTitle = "Save a sealed memory backup"
            selectedFile = setupDirectory().resolve(fileName.asMemoryBackupFileName()).toFile()
        }
        if (chooser.showSaveDialog(null) != JFileChooser.APPROVE_OPTION) return null
        var selected = chooser.selectedFile.toPath().toAbsolutePath().normalize()
        if (!selected.fileName.toString().endsWith(MEMORY_BACKUP_EXTENSION, ignoreCase = true)) {
            selected = selected.resolveSibling(selected.fileName.toString().asMemoryBackupFileName())
        }
        selected.parent?.let(Files::createDirectories)
        writeAtomically(selected, content)
        return requireNotNull(descriptor(selected))
    }

    override suspend fun chooseAndReadMemoryBackup(): ProjectFileReadResult? {
        val chooser = memoryBackupChooser().apply {
            dialogTitle = "Open a sealed memory backup"
            currentDirectory = setupDirectory().toFile()
        }
        if (chooser.showOpenDialog(null) != JFileChooser.APPROVE_OPTION) return null
        val path = chooser.selectedFile.toPath().toAbsolutePath().normalize()
        if (!Files.isRegularFile(path)) return null
        return ProjectFileReadResult(
            descriptor = requireNotNull(descriptor(path)),
            content = Files.readString(path),
        )
    }

    private fun memoryBackupChooser(): JFileChooser = JFileChooser().apply {
        isAcceptAllFileFilterUsed = true
        fileSelectionMode = JFileChooser.FILES_ONLY
        fileFilter = FileNameExtensionFilter("The Aive memory backup (*$MEMORY_BACKUP_EXTENSION)", MEMORY_BACKUP_EXTENSION.removePrefix("."))
    }

    /** Native archive chooser; files are read only, never added to project recents. */
    override suspend fun chooseChatArchive(): List<ChatArchiveDocument>? {
        val chosen = withContext(Dispatchers.Main) {
            val chooser = JFileChooser().apply {
                dialogTitle = "Import chat history"
                fileSelectionMode = JFileChooser.FILES_ONLY
                isAcceptAllFileFilterUsed = true
                fileFilter = FileNameExtensionFilter("Chat history archives", "zip", "json", "jsonl", "ndjson", "txt", "md", "markdown")
            }
            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
        } ?: return null
        return withContext(Dispatchers.IO) { chosen.inputStream().use { readChatArchive(chosen.name, it) } }
    }

    private fun setupChooser(): JFileChooser = JFileChooser().apply {
        isAcceptAllFileFilterUsed = true
        fileSelectionMode = JFileChooser.FILES_ONLY
        fileFilter = FileNameExtensionFilter("The Aive setup (*$SETUP_FILE_EXTENSION)", SETUP_FILE_EXTENSION.removePrefix("."))
    }

    private fun setupDirectory(): Path =
        Path.of(home, "Documents", "The Aive")

    private fun projectChooser(): JFileChooser = JFileChooser().apply {
        isAcceptAllFileFilterUsed = true
        fileSelectionMode = JFileChooser.FILES_ONLY
        fileFilter = FileNameExtensionFilter("The Aive project (*$IVE_FILE_EXTENSION)", "ive")
    }

    private fun projectDirectory(): Path =
        Path.of(home, "Documents", "The Aive", "Projects")

    private fun descriptor(path: Path): ProjectFileDescriptor? = runCatching {
        val absolute = path.toAbsolutePath().normalize()
        ProjectFileDescriptor(
            id = absolute.toString(),
            displayName = absolute.fileName.toString(),
            locationLabel = absolute.parent?.toString() ?: absolute.toString(),
            modifiedAtEpochMillis = Files.getLastModifiedTime(absolute).toMillis(),
        )
    }.getOrNull()

    private fun writeAtomically(destination: Path, content: String) {
        val temporary = destination.resolveSibling(destination.fileName.toString() + ".tmp")
        Files.writeString(temporary, content)
        runCatching {
            Files.move(
                temporary,
                destination,
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        }.getOrElse {
            Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun recentPaths(): Set<String> =
        preferences.get(RECENT_KEY, "")
            .lineSequence()
            .map(String::trim)
            .filter(String::isNotBlank)
            .toCollection(linkedSetOf())

    private fun remember(path: Path) {
        val next = recentPaths().toMutableSet().apply {
            add(path.toAbsolutePath().normalize().toString())
            while (size > MAX_RECENT_FILES) remove(first())
        }
        preferences.put(RECENT_KEY, next.joinToString("\n"))
        preferences.put(LAST_KEY, path.toAbsolutePath().normalize().toString())
        preferences.flush()
    }

    private companion object {
        const val PREFERENCES_NODE = "com/hereliesaz/aive/project-files"
        const val RECENT_KEY = "recent"
        const val LAST_KEY = "last"
        const val MAX_RECENT_FILES = 24
    }
}
