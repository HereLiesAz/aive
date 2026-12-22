package com.hereliesaz.geministrator

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class DesktopPlannerModelPinTest {
    @Test
    fun aReleaseThatAgreesWithItselfButNotWithThePinIsNotUnpacked(): Unit = runBlocking {
        val body = "not the published model".encodeToByteArray()
        val digest = MessageDigest.getInstance("SHA-256").digest(body).joinToString("") { "%02x".format(it) }
        val name = DesktopPlannerModel.ARCHIVE_NAME
        val base = "https://github.com/HereLiesAz/aive/releases/download/orchestration-layer-epoch8/"
        val release = """{"assets":[{"name":"$name.part001","browser_download_url":"$base$name.part001","digest":"sha256:$digest","size":${body.size}},""" +
            """{"name":"$name.sha256","browser_download_url":"$base$name.sha256"}]}"""
        val client = HttpClient(
            MockEngine { request ->
                val url = request.url.toString()
                when {
                    url == DesktopPlannerModel.RELEASE_API_URL -> respond(release)
                    url.endsWith(".sha256") -> respond("$digest  $name\n")
                    else -> respond(body)
                }
            },
        )
        val root = Files.createTempDirectory("aive-planner").toFile()
        try {
            val installer = DesktopPlannerModelInstaller(client, root)
            val failure = assertFailsWith<IllegalStateException> { installer.install {} }
            assertTrue("pinned" in failure.message.orEmpty(), failure.message)
            assertNull(installer.installed())
        } finally {
            client.close()
            root.deleteRecursively()
        }
    }
}
