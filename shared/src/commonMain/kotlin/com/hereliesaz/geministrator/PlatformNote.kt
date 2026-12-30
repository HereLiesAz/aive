package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.queen.QueenNote

/** What a [PlatformNote]'s one link does; the words of it are the app's own, in the person's language. */
enum class PlatformNoteAction { OpenGithubRelease, OpenPlayStore, DownloadUpdate, OpenInstaller }

/**
 * Something the platform has to say in the message box (a newer version, say), as a queen-style [note] with at most one way to
 * act on it. It asks nothing and blocks nothing; the note's id is stable for the same state, so it is said once.
 */
class PlatformNote(val note: QueenNote, val action: PlatformNoteAction? = null, val onAction: () -> Unit = {}) {
    /** Whether this is the update notice (its ids all begin "update-"): its older notes are taken out of the log when the update state changes (see [WorldLog.retire]). */
    val updateKind: Boolean get() = note.id.startsWith("update-")
}
