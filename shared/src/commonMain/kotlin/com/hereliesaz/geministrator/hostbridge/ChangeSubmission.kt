package com.hereliesaz.geministrator.hostbridge

import com.hereliesaz.geministrator.control.ControlRedaction
import com.hereliesaz.geministrator.domain.RepositoryRef
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** How much a joined session may submit to one step. Small on purpose: it is another program's output. */
data class ChangeLimits(
    val maxFiles: Int = 40,
    val maxPatchChars: Int = 200_000,
    val maxFileChars: Int = 120_000,
    val maxTotalChars: Int = 200_000,
    val maxMessageChars: Int = 120,
    /** How many times one step may be sent changes. */
    val maxSubmissions: Int = 20,
    /** The most characters one file read returns; a longer file is cut and says so. */
    val maxReadChars: Int = 60_000,
    /** The most names one folder listing returns. */
    val maxListEntries: Int = 200,
)

/** A whole file the session wants created or replaced. */
data class SubmittedFile(val path: String, val content: String)

/** What a session sent, before any check. Exactly one of [patch] and [files] is set once it has been parsed. */
data class ChangeSubmission(val patch: String?, val files: List<SubmittedFile>, val message: String)

/** What passed every check, exactly as it was sent; [paths] are the repository-relative paths it touches. */
data class ValidatedChange(val patch: String?, val files: List<SubmittedFile>, val paths: List<String>, val message: String)

/** Why a submission was refused, in plain words. Nothing was written. */
class ChangeRefusal(val reason: String) : RuntimeException(reason)

/** Where the app made a worktree for one step, and what it is based on. */
data class WorkspaceOpened(val branch: String, val base: String)

/** What applying a change did: the commit it made and the paths it changed. */
data class AppliedChange(val commit: String, val paths: List<String>)

/** What reading one path of a step's working copy gave: a file's text (cut at the limit), or a folder's entry names (a folder's end with `/`). */
data class WorkspaceRead(val isFolder: Boolean, val text: String, val entries: List<String>, val truncated: Boolean)

/** The step's whole change once the session is finished: the branch, its base and head commits, and the diff between them. */
data class FinishedWorkspace(val branch: String, val base: String, val head: String, val patch: String)

/**
 * The wrapper a joined session hands its repository work to (docs/MCP.md, "Two-way tie-in"). The session never touches the repository:
 * it sends a change, [com.hereliesaz.geministrator.hostbridge.ChangeValidator] checks it, and the app applies it in a worktree of its own
 * on a branch of its own, through the same machinery a command-line agent's work uses. Nothing is merged or pushed.
 */
interface SessionWorkspaces {
    /** Makes the step's worktree and branch. Throws [IllegalStateException] with plain words when it cannot (no linked Local repository, no commits). */
    suspend fun open(offerId: String, repository: RepositoryRef?, label: String): WorkspaceOpened

    /** Applies one validated change and commits it. Throws [ChangeRefusal] when the change does not apply cleanly; the worktree is left as it was. */
    suspend fun apply(offerId: String, change: ValidatedChange): AppliedChange

    /**
     * Reads one path of the step's working copy as it stands now (the base commit plus every change already sent), for a session that has no copy of its own.
     * [path] is a plain relative path ("" is the top folder). Throws [ChangeRefusal] in plain words for a missing path, a link, a binary or oversize file or Git's own folder.
     */
    suspend fun read(offerId: String, path: String, maxChars: Int, maxEntries: Int): WorkspaceRead

    /** Ends the step's worktree. The branch is kept only when it holds a commit; null when nothing was committed. */
    suspend fun finish(offerId: String): FinishedWorkspace?

    /** Ends the step's worktree and deletes its branch, whatever it holds. */
    suspend fun discard(offerId: String)

    /** Discards every open worktree (the app is closing). */
    suspend fun discardAll()
}

/**
 * Checks what a joined session submitted before the app applies any of it. It is a pure function of the text, so the same refusals
 * hold wherever the change is applied. Refused: a path that leaves the working copy or points into Git's own folder, a symbolic link
 * or a submodule, a rename or a mode change, a binary file, a file that controls Git, a hook or a build pipeline unless the approved
 * plan lists it on a "May change:" line, something shaped like a key in what it adds, and anything over the size limits. Submitted code is never rewritten.
 */
object ChangeValidator {
    /** Files that make Git run commands or fetch other repositories: never accepted, whatever the plan says. */
    private val gitControlNames = setOf(".gitattributes", ".gitmodules")

    /** Folders and files that run on a machine other than this one, or that run commands when something else happens. Accepted only when the approved plan lists the path. */
    private val protectedFirstSegments = setOf(".github", ".githooks", ".husky", ".circleci", ".gitlab", ".buildkite", ".azure-pipelines", ".devcontainer")
    private val protectedNames = setOf(
        ".gitlab-ci.yml", ".gitlab-ci.yaml", "jenkinsfile", "azure-pipelines.yml", ".pre-commit-config.yaml", ".travis.yml", "bitbucket-pipelines.yml",
        "lefthook.yml", ".lefthook.yml", "cloudbuild.yaml", "cloudbuild.yml", "appveyor.yml", ".drone.yml", "codecov.yml",
    )

    /** Reads the tool's arguments: `patch` (a unified diff) or `files` ([{path, content}]), never both, and an optional `message`. */
    fun parse(body: JsonObject): ChangeSubmission {
        val unknown = body.keys - setOf("sessionKey", "taskId", "patch", "files", "message")
        if (unknown.isNotEmpty()) throw ChangeRefusal("Unknown field: ${unknown.first().take(40)}")
        val patch = (body["patch"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val rawFiles = body["files"] as? JsonArray
        if (patch != null && rawFiles != null) throw ChangeRefusal("Send a patch or files, not both")
        if (patch == null && rawFiles == null) throw ChangeRefusal("Send a patch (a unified diff) or files (a list of {path, content})")
        val files = rawFiles?.map { el ->
            val o = el as? JsonObject ?: throw ChangeRefusal("Each file must be an object with a path and content")
            val path = (o["path"] as? JsonPrimitive)?.contentOrNull ?: throw ChangeRefusal("Each file needs a path")
            val content = (o["content"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw ChangeRefusal("Each file needs content (text)")
            SubmittedFile(path, content)
        }.orEmpty()
        val message = HostRequestInbox.clean((body["message"] as? JsonPrimitive)?.contentOrNull.orEmpty(), 120)
        return ChangeSubmission(patch, files, message)
    }

    /**
     * Every check. [approvedPlan] is the text of the plan the person approved for the step: a hook or pipeline file is accepted only when
     * a "May change:" line of it lists the exact path ([listedPaths]), because then the person agreed to exactly that.
     */
    fun validate(submission: ChangeSubmission, approvedPlan: String?, limits: ChangeLimits = ChangeLimits()): ValidatedChange {
        val plan = approvedPlan.orEmpty()
        return if (submission.patch != null) validatePatch(submission, plan, limits) else validateFiles(submission, plan, limits)
    }

    // ---- Whole files ---------------------------------------------------------------------

    private fun validateFiles(s: ChangeSubmission, plan: String, limits: ChangeLimits): ValidatedChange {
        if (s.files.isEmpty()) throw ChangeRefusal("The list of files is empty")
        if (s.files.size > limits.maxFiles) throw ChangeRefusal("At most ${limits.maxFiles} files at a time")
        var total = 0
        val seen = HashSet<String>()
        val clean = s.files.map { f ->
            checkPath(f.path, plan)
            if (!seen.add(f.path.lowercase())) throw ChangeRefusal("The path ${f.path.take(80)} is listed twice")
            if ('\u0000' in f.content) throw ChangeRefusal("${f.path.take(80)} looks like a binary file; only text is accepted")
            if (f.content.length > limits.maxFileChars) throw ChangeRefusal("${f.path.take(80)} is over ${limits.maxFileChars} characters")
            refuseKeys(f.content, f.path)
            total += f.content.length
            if (total > limits.maxTotalChars) throw ChangeRefusal("The files are over ${limits.maxTotalChars} characters in all")
            f
        }
        return ValidatedChange(null, clean, clean.map { it.path }, s.message)
    }

    // ---- A unified diff ------------------------------------------------------------------

    private fun validatePatch(s: ChangeSubmission, plan: String, limits: ChangeLimits): ValidatedChange {
        val raw = s.patch.orEmpty()
        if (raw.isBlank()) throw ChangeRefusal("The patch is empty")
        if (raw.length > limits.maxPatchChars) throw ChangeRefusal("The patch is over ${limits.maxPatchChars} characters")
        if ('\u0000' in raw) throw ChangeRefusal("The patch contains binary data; only text is accepted")
        val patch = if (raw.endsWith("\n")) raw else raw + "\n"
        val paths = parsePatchPaths(patch)
        if (paths.isEmpty()) throw ChangeRefusal("No file changes were found in the patch. It must be a unified diff (git diff format)")
        if (paths.size > limits.maxFiles) throw ChangeRefusal("At most ${limits.maxFiles} files at a time")
        paths.forEach { checkPath(it, plan) }
        // Only what the change adds: a context or removed line is already in the repository.
        refuseKeys(patch.lineSequence().filter { it.startsWith("+") }.joinToString("\n") { it.substring(1) }, "The patch")
        return ValidatedChange(patch, emptyList(), paths, s.message)
    }

    /** The paths a unified diff touches, in order, after refusing everything a diff can carry that is not a plain text edit. */
    internal fun parsePatchPaths(patch: String): List<String> {
        val lines = patch.split('\n').let { if (it.lastOrNull() == "") it.dropLast(1) else it }
        val out = LinkedHashSet<String>()
        var i = 0
        var oldPath: String? = null
        while (i < lines.size) {
            val line = lines[i]
            when {
                line.startsWith("@@") -> {
                    val m = Regex("""^@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@""").find(line) ?: throw ChangeRefusal("A hunk header is malformed: ${line.take(60)}")
                    var oldLeft = m.groupValues[2].ifEmpty { "1" }.toInt()
                    var newLeft = m.groupValues[4].ifEmpty { "1" }.toInt()
                    i++
                    while ((oldLeft > 0 || newLeft > 0) && i < lines.size) {
                        val body = lines[i]
                        when {
                            body.startsWith("\\") -> Unit
                            body.startsWith("+") -> newLeft--
                            body.startsWith("-") -> oldLeft--
                            body.startsWith(" ") || body.isEmpty() -> { oldLeft--; newLeft-- }
                            else -> throw ChangeRefusal("A hunk ends early or is malformed near: ${body.take(60)}")
                        }
                        i++
                    }
                    if (oldLeft != 0 || newLeft != 0) throw ChangeRefusal("A hunk is shorter than its header says")
                    while (i < lines.size && lines[i].startsWith("\\")) i++
                    continue
                }
                line.startsWith("diff --git ") -> oldPath = null
                line.startsWith("--- ") -> oldPath = patchPath(line.removePrefix("--- "), "a/")
                line.startsWith("+++ ") -> {
                    val newPath = patchPath(line.removePrefix("+++ "), "b/")
                    val before = oldPath
                    if (before != null && newPath != null && before != newPath) throw ChangeRefusal("A change that moves or renames a file is not accepted ($before to $newPath)")
                    (newPath ?: before)?.let { out += it }
                    oldPath = null
                }
                line.startsWith("rename ") || line.startsWith("copy ") || line.startsWith("similarity index") || line.startsWith("dissimilarity index") ->
                    throw ChangeRefusal("A change that renames or copies a file is not accepted")
                line.startsWith("old mode") || line.startsWith("new mode") -> throw ChangeRefusal("A change to a file's mode is not accepted")
                line.startsWith("new file mode") || line.startsWith("deleted file mode") -> {
                    val mode = line.substringAfterLast(' ')
                    if (mode != "100644") throw ChangeRefusal("Only ordinary files are accepted (mode $mode is a link, a submodule or an executable)")
                }
                line.startsWith("Binary files") || line.startsWith("GIT binary patch") -> throw ChangeRefusal("A binary change is not accepted; only text")
                line.startsWith("index ") || line.isBlank() -> Unit
                else -> if (out.isEmpty() && oldPath == null) Unit // commit-message style lines before the first file
                else throw ChangeRefusal("Unexpected line in the patch: ${line.take(60)}")
            }
            i++
        }
        return out.toList()
    }

    /** The path in a `---` or `+++` line, or null for /dev/null. A quoted path (one with unusual characters) is refused. */
    private fun patchPath(text: String, prefix: String): String? {
        val t = text.substringBefore('\t').trimEnd()
        if (t == "/dev/null") return null
        if (t.startsWith("\"")) throw ChangeRefusal("A path with unusual characters is not accepted: ${t.take(60)}")
        if (!t.startsWith(prefix)) throw ChangeRefusal("The patch is not in git diff format (expected paths starting with $prefix)")
        return t.removePrefix(prefix)
    }

    private fun refuseKeys(added: String, where: String) {
        if (ControlRedaction.containsKey(added)) {
            throw ChangeRefusal("${where.take(80)} contains text shaped like a key or password. Nothing was rewritten; take it out (read it from the environment) and send the change again")
        }
    }

    // ---- Paths ---------------------------------------------------------------------------

    /**
     * Throws [ChangeRefusal] unless [path] is a plain relative path inside the working copy that may be read: the same plain-path rules as a change,
     * without the hook and pipeline rule (reading one changes nothing). Git's own folder and files are never readable. "" is the top folder.
     */
    fun checkReadPath(path: String): String {
        if (path.isEmpty()) return path
        return checkPlainPath(path).first
    }

    /** Throws [ChangeRefusal] unless [path] is a plain relative path inside the working copy that the change may touch. */
    fun checkPath(path: String, approvedPlan: String): String {
        val (_, lower) = checkPlainPath(path)
        val isProtected = lower.first() in protectedFirstSegments || lower.last() in protectedNames || lower.any { it == "hooks" } && lower.first().startsWith(".")
        if (isProtected && path !in listedPaths(approvedPlan)) {
            throw ChangeRefusal("${path.take(80)} is a hook or build pipeline file. It is accepted only when the plan you approved has the line \"May change: ${path.take(80)}\"")
        }
        return path
    }

    private fun checkPlainPath(path: String): Pair<String, List<String>> {
        val shown = path.take(80)
        if (path.isEmpty() || path.length > 300) throw ChangeRefusal("A path is empty or too long")
        if (path.any { it.isISOControl() || it == '\\' || it == ':' || it == '*' || it == '?' || it == '"' || it == '<' || it == '>' || it == '|' }) {
            throw ChangeRefusal("The path $shown has a character that is not accepted")
        }
        if (path.startsWith("/") || path.startsWith("~")) throw ChangeRefusal("The path $shown is not inside the working copy")
        val segments = path.split('/')
        if (segments.any { it.isEmpty() || it == "." || it == ".." }) throw ChangeRefusal("The path $shown leaves the working copy or is not plain")
        val lower = segments.map { it.lowercase().trimEnd('.', ' ') }
        if (lower.any { it == ".git" || it.startsWith("git~") }) throw ChangeRefusal("The path $shown is inside Git's own folder")
        if (lower.last() in gitControlNames) throw ChangeRefusal("$shown controls how Git behaves and is never accepted")
        return path to lower
    }

    private val mayChangeLine = Regex("""^\s*(?:(?:[-*+]|\d+[.)])\s+)?may change:(.*)$""", RegexOption.IGNORE_CASE)

    /**
     * The paths the plan's "May change:" lines list, comma separated, each bare or in backticks. A path merely mentioned in prose
     * allows nothing: "do not touch x" mentions x too.
     */
    private fun listedPaths(plan: String): Set<String> =
        plan.lineSequence().mapNotNull { mayChangeLine.find(it) }
            .flatMap { it.groupValues[1].split(',') }
            .map { it.trim().removeSurrounding("`") }
            .filter { it.isNotEmpty() }
            .toSet()

    /** The repository a step writes, in words for the session. */
    fun describeRepository(repository: RepositoryRef?): String = repository?.let { "${it.owner}/${it.name}" } ?: "the linked repository"
}
