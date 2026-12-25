package com.hereliesaz.geministrator.chat

import com.hereliesaz.geministrator.queen.QueenLevel
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChatBotManagerTest {
    private class MemorySecrets : ChatSecretStore {
        val stored = mutableMapOf<ChatPlatform, String>()
        override fun read(platform: ChatPlatform): String? = stored[platform]
        override fun write(platform: ChatPlatform, secret: String): Boolean {
            stored[platform] = secret
            return true
        }
        override fun clear(platform: ChatPlatform) { stored.remove(platform) }
    }

    private val secrets = MemorySecrets()
    private val settings = ChatBotSettings(MapSettings())
    private var transportsMade = 0
    private val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
    private val manager = ChatBotManager(
        controlHost = RecordingHost(),
        attention = ChatAttentionSource { emptyList() },
        secretStore = secrets,
        settings = settings,
        level = { QueenLevel.Quiet },
        scope = scope,
        transports = { platform, _ -> transportsMade++; FakeTransport(platform) },
        clock = { 1_000L },
        enabledOverride = { null },
        onCode = { _, _ -> },
    )
    private val platform = ChatPlatform.Telegram
    private val key = "123456789:AAH-abcdefghijklmnopqrstuvwxyz012345"

    @Test
    fun aBotRunsOnlyWithItsSwitchOnAndAKey() {
        try {
            manager.start()
            assertTrue(manager.setToken(platform, "  $key  "))
            assertEquals(key, secrets.stored[platform])
            assertEquals(0, transportsMade, "a key alone opens nothing")

            manager.setEnabled(platform, true)
            assertEquals(1, transportsMade)
            assertTrue(manager.status(platform).value.enabled)

            manager.clearToken(platform)
            assertNull(secrets.stored[platform])
            assertFalse(manager.status(platform).value.hasToken)
            assertEquals(ChatLink.Off, manager.status(platform).value.link)
        } finally {
            manager.stop()
            scope.cancel()
        }
    }

    @Test
    fun aBadKeyIsRefusedAndANewKeyUnpairs() {
        try {
            assertFalse(manager.setToken(platform, "short"))
            assertFalse(manager.setToken(platform, "has a space in it, long enough"))
            assertTrue(secrets.stored.isEmpty())

            settings.setPaired(platform, ChatIdentity("keeper", "keeper"))
            assertTrue(manager.setToken(platform, key))
            assertNull(settings.paired(platform), "whoever was paired to the old bot is not the keeper of this one")
        } finally {
            scope.cancel()
        }
    }
}
