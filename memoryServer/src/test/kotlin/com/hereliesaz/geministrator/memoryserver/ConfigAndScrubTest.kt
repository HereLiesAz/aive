package com.hereliesaz.geministrator.memoryserver

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConfigAndScrubTest {
    @Test fun parsesPlainFileAndIgnoresComments() {
        val m = MemoryConfig.parse("# note\nenabled=off\n\nhost.claude = off\nbad line\n")
        assertEquals(mapOf("enabled" to "off", "host.claude" to "off"), m)
    }

    @Test fun environmentBeatsFileAndDefaultsAreOn() {
        val c = MemoryConfig(File("/nonexistent"), mapOf("host.claude" to "off", "auto.save" to "off"), mapOf("AIVE_MEMORY_HOST_CLAUDE" to "on"))
        assertTrue(c.enabled); assertTrue(c.hostOn("claude")); assertFalse(c.autoSave); assertTrue(c.autoRecall)
        assertFalse(c.appBank, "the app bank is off unless switched on")
        assertFalse(MemoryConfig(File("/x"), emptyMap(), mapOf("AIVE_MEMORY" to "off")).enabled)
        assertFalse(MemoryConfig(File("/x"), emptyMap(), mapOf("AIVE_MEMORY_BANK_P_AB12" to "off")).bankOn("p-ab12"))
    }

    @Test fun limitsAreClampedBelowTheHostTimeout() {
        val c = MemoryConfig(File("/x"), mapOf("hook.timeout.ms" to "99999", "hook.max.memories" to "500"), emptyMap())
        assertEquals(1_900, c.hookTimeoutMs); assertEquals(12, c.hookMaxMemories)
    }

    @Test fun setWritesOnlyKnownKeysAndShortPlainValues() {
        val rig = Rig()
        try {
            val c = rig.config.set("host.codex", "off").set("auto.save", "off")
            assertEquals("off", MemoryConfig.parse(File(rig.home, "aive-memory.properties").readText())["host.codex"])
            assertFalse(c.hostOn("codex")); assertFalse(c.autoSave)
            assertFailsWith<IllegalArgumentException> { c.set("api.key", "x") }
            assertFailsWith<IllegalArgumentException> { c.set("enabled", "has space") }
        } finally { rig.close() }
    }

    @Test fun idsAreValidatedBeforeAnyPathIsBuilt() {
        for (bad in listOf("../x", "..", "/etc/passwd", "", "a/b", "x".repeat(200), "A.db", "a b")) {
            assertFalse(MemoryConfig.validBankId(bad), bad); assertFalse(MemoryConfig.validSessionId(bad), bad)
        }
        assertTrue(MemoryConfig.validSessionId("3f2b1c9e-aaaa-4bbb-8ccc-0123456789ab"))
        assertTrue(MemoryConfig.validBankId("w-1a2b3c-session-abc"))
        assertTrue(MemoryConfig.defaultHome(emptyMap()).path.endsWith(".aive/memory"), "the app's own memory folder")
    }

    @Test fun scrubRemovesKeyShapesAndSecretsFilesAreRefused() {
        val key = "sk-" + "a1b2c3d4e5f6g7h8i9j0k1l2"
        assertFalse(MemoryScrub.clean("use $key now").contains(key))
        assertTrue(MemoryScrub.looksLikeSecretsFile("DB_PASSWORD=hunter2hunter2\nAPI_HOST=example.internal\nSOME_OTHER=value12345"))
        assertTrue(MemoryScrub.looksLikeSecretsFile("-----BEGIN PRIVATE KEY-----\nabc\n-----END PRIVATE KEY-----"))
        assertFalse(MemoryScrub.looksLikeSecretsFile("We chose SQLite for the cache because it is simple."))
        assertEquals(11, MemoryScrub.clip("x".repeat(50), 10).length)
    }
}
