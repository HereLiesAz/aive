package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.queen.QueenVoice
import com.hereliesaz.geministrator.update.GithubRelease
import com.hereliesaz.geministrator.update.GithubReleaseFile
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class DesktopUpdatesTest {
    private val body = "an installer".encodeToByteArray()
    private val sha = MessageDigest.getInstance("SHA-256").digest(body).joinToString("") { "%02x".format(it) }
    private val name = "TheAive-0.105.1.200.deb"

    private fun release(sha256: String = sha) =
        GithubRelease("0.105.1.200", "https://github.com/HereLiesAz/aive/releases/tag/0.105", GithubReleaseFile(name, "https://example.invalid/$name", sha256, body.size.toLong()))

    private class Rig(val updates: DesktopUpdates, val root: File, val opened: MutableList<File>, val requests: () -> Int)

    private fun rig(found: GithubRelease?, packaged: String? = "1.105.100", open: (File) -> Unit = {}, test: suspend Rig.() -> Unit) = runBlocking {
        var requests = 0
        val client = HttpClient(MockEngine { requests++; respond(body) })
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val root = Files.createTempDirectory("aive-updates").toFile()
        val opened = java.util.concurrent.CopyOnWriteArrayList<File>()
        try {
            val updates = DesktopUpdates(
                scope, DesktopResumableFileDownloader(client, maxAttempts = 1, initialRetryDelayMillis = 0L),
                openFile = { opened += it; open(it) }, openPage = {}, packagedVersion = packaged, directory = root, latest = { found },
            )
            withTimeout(20_000L) { Rig(updates, root, opened) { requests }.test() }
        } finally {
            scope.cancel()
            client.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun nothingIsDownloadedUntilThePressAndNothingOpensUntilTheSecond() = rig(release()) {
        updates.check()
        assertEquals(QueenVoice.UpdateDesktop, updates.note(assertNotNull(updates.state.value)).note.voice)
        assertEquals(0, requests())

        updates.note(assertNotNull(updates.state.value)).onAction()
        val ready = updates.state.first { it is DesktopUpdateState.Ready }
        assertContentEquals(body, File(root, name).readBytes())
        assertTrue(opened.isEmpty())

        assertEquals(PlatformNoteAction.OpenInstaller, updates.note(assertNotNull(ready)).action)
        updates.openInstaller()
        while (opened.isEmpty()) kotlinx.coroutines.delay(5L)
        assertEquals(File(root, name), opened.single())
        assertEquals(1, requests(), "the checked file is not downloaded again")
    }

    @Test
    fun aFileThatDoesNotMatchTheDigestIsNeverKeptOrOpened() = rig(release(sha256 = "b".repeat(64))) {
        updates.check()
        updates.download()
        val failed = assertIs<DesktopUpdateState.Failed>(updates.state.first { it is DesktopUpdateState.Failed })
        assertFalse(File(root, name).exists())
        updates.openInstaller()
        assertTrue(opened.isEmpty())
        assertEquals(PlatformNoteAction.DownloadUpdate, updates.note(failed).action)
    }

    @Test
    fun aFileChangedOnDiskAfterTheDownloadIsNotTheOneOpened() = rig(release()) {
        updates.check()
        updates.download()
        updates.state.first { it is DesktopUpdateState.Ready }
        File(root, name).writeText("not it at all")
        updates.openInstaller()
        while (opened.isEmpty()) kotlinx.coroutines.delay(5L)
        assertContentEquals(body, opened.single().readBytes())
    }

    @Test
    fun anInstallerThatCannotBeOpenedSaysSo() = rig(release(), open = { error("no program opens it") }) {
        updates.check()
        updates.download()
        updates.state.first { it is DesktopUpdateState.Ready }
        updates.openInstaller()
        val failed = assertIs<DesktopUpdateState.Failed>(updates.state.first { it is DesktopUpdateState.Failed })
        assertTrue("no program opens it" in failed.reason)
    }

    @Test
    fun aReleaseThatCannotBeCheckedOffersItsPageOnly() = rig(release().copy(file = null)) {
        updates.check()
        assertEquals(PlatformNoteAction.OpenGithubRelease, updates.note(assertNotNull(updates.state.value)).action)
        updates.download()
        assertIs<DesktopUpdateState.Available>(updates.state.value)
    }

    @Test
    fun aDevelopmentRunNeverAsksAndAnInstalledUpdateLeavesNoFile() {
        rig(release(), packaged = null) {
            updates.check()
            assertNull(updates.state.value)
        }
        rig(release(), packaged = "1.105.200") {
            val old = File(root, name).apply { writeBytes(body) }
            updates.check()
            assertNull(updates.state.value)
            assertFalse(old.exists())
        }
    }
}
