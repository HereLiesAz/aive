package com.hereliesaz.geministrator

const val IVE_FILE_EXTENSION: String = ".ive"
const val IVE_MIME_TYPE: String = "application/vnd.theaive.project"

/** The name offered for exported training examples, and its type. */
const val TRAINING_EXAMPLES_FILE_NAME: String = "aive-training-examples.jsonl"
const val TRAINING_EXAMPLES_MIME_TYPE: String = "application/x-ndjson"

data class ProjectFileDescriptor(
    /** Stable location token understood by the platform service. */
    val id: String,
    val displayName: String,
    val locationLabel: String,
    val modifiedAtEpochMillis: Long? = null,
)

data class ProjectFileReadResult(
    val descriptor: ProjectFileDescriptor,
    val content: String,
)

data class IveProjectExport(
    val projectId: String,
    val projectName: String,
    val fileName: String,
    /** The `.ive` file's text: the project under this device's signature ([com.hereliesaz.geministrator.workflow.ExportedBundleSignature]). */
    val content: String,
)

/** A project file that was found and read but not imported, because this device did not sign it as it now stands. */
data class HeldProjectFile(
    val fileName: String,
    val projectName: String,
    val trust: com.hereliesaz.geministrator.workflow.BundleTrust,
    val content: String,
)

/**
 * Platform file bridge for portable The Aive project documents.
 *
 * [detected] returns project files from the platform's normal Aive project location plus remembered
 * user-selected files. [chooseAndRead] must always provide an unrestricted system file chooser so a
 * project can be opened from a location that is not in the detected set.
 */
interface ProjectFileService {
    suspend fun detected(): List<ProjectFileDescriptor>
    suspend fun saveDefault(fileName: String, content: String): ProjectFileDescriptor
    suspend fun saveAs(fileName: String, content: String): ProjectFileDescriptor?
    suspend fun read(descriptor: ProjectFileDescriptor): ProjectFileReadResult?
    suspend fun chooseAndRead(): ProjectFileReadResult?

    /** Whether [chooseAttachments] has a picker here. */
    val canAttach: Boolean get() = false

    /** What to put on a goal: picked files or photos, or everything under one picked folder. Empty on cancellation. */
    suspend fun chooseAttachments(kind: AttachmentKind): List<PromptAttachment> = emptyList()

    /**
     * Save picker for a `.aivesetup` file ([SETUP_FILE_MIME_TYPE]). Null when the user cancelled or
     * the platform has no save picker. Setup files are not remembered as project files.
     */
    suspend fun saveSetupFileAs(fileName: String, content: String): ProjectFileDescriptor? = null

    /** Local history picker, separate from project/setup recents. Null on cancellation or unsupported platform. */
    suspend fun chooseChatArchive(): List<com.hereliesaz.geministrator.memory.ChatArchiveDocument>? = null

    /** Open picker for a setup file; also not remembered as a project file. */
    suspend fun chooseAndReadSetupFile(): ProjectFileReadResult? = null

    /**
     * Save picker for a sealed memory backup (`.aive-memory`, [com.hereliesaz.geministrator.memory.MEMORY_BACKUP_MIME_TYPE]). Null when the keeper
     * cancelled or the platform has no save picker. Not remembered as a project file.
     */
    suspend fun saveMemoryBackupAs(fileName: String, content: String): ProjectFileDescriptor? = null

    /** Whether [saveJsonAs] has a save picker here. */
    val canSaveJson: Boolean get() = false

    /** Save picker for a plain `.json` file. Null when the keeper cancelled or the platform has no save picker. Not remembered as a project file. */
    suspend fun saveJsonAs(fileName: String, content: String): ProjectFileDescriptor? = null

    /**
     * Save picker for training examples ([TRAINING_EXAMPLES_FILE_NAME], one JSON object per line). Null when the keeper cancelled or the platform
     * has no save picker. Not remembered as a project file.
     */
    suspend fun saveTrainingExamplesAs(fileName: String, content: String): ProjectFileDescriptor? = null

    /** Open picker for a sealed memory backup; read once, not remembered. Null on cancellation or where the platform has no picker. */
    suspend fun chooseAndReadMemoryBackup(): ProjectFileReadResult? = null
}

/**
 * A file name made of [text]: every path separator (`/` and `\`, which Windows treats as one), the characters Windows forbids and control
 * characters become `-`, then leading and trailing dots and spaces go, and [fallback] stands for an empty result. The name never
 * names a folder, so a title from outside (a keeper's project, an agent's `startRun`) cannot write elsewhere.
 */
internal fun fileNameStem(text: String, fallback: String): String =
    text.trim()
        .ifEmpty { fallback }
        .replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]+"), "-")
        .trim('.', ' ')
        .ifEmpty { fallback }

fun String.asJsonFileName(): String {
    val clean = fileNameStem(this, "data")
    return if (clean.endsWith(".json", ignoreCase = true)) clean else "$clean.json"
}

fun String.asIveFileName(): String {
    val clean = fileNameStem(this, "project")
    return if (clean.endsWith(IVE_FILE_EXTENSION, ignoreCase = true)) clean else clean + IVE_FILE_EXTENSION
}
