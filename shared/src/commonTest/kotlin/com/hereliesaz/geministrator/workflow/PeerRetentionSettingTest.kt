package com.hereliesaz.geministrator.workflow

import com.russhwolf.settings.MapSettings
import kotlin.test.Test
import kotlin.test.assertEquals

class PeerRetentionSettingTest {
    @Test
    fun defaultsToOneDayAndPersistsEveryChoiceInsideTheMailboxClamp() {
        val settings = MapSettings()
        assertEquals(PeerRetentionChoice.OneDay, PeerRetentionSetting(settings).choice())
        PeerRetentionChoice.entries.forEach { choice ->
            assertEquals(choice.millis, choice.millis.coerceIn(PeerMailbox.MIN_RETENTION_MILLIS, PeerMailbox.MAX_RETENTION_MILLIS))
            PeerRetentionSetting(settings).set(choice)
            assertEquals(choice, PeerRetentionSetting(settings).choice())
        }
        PeerRetentionSetting(settings).clear()
        assertEquals(86_400_000L, PeerRetentionSetting(settings).millis())
    }

    @Test
    fun anOddStoredValueReadsAsTheNearestShorterChoice() {
        assertEquals(PeerRetentionChoice.OneDay, peerRetentionChoiceFor(3L * 86_400_000L))
        assertEquals(PeerRetentionChoice.OneHour, peerRetentionChoiceFor(10L))
        assertEquals(PeerRetentionChoice.ThirtyDays, peerRetentionChoiceFor(Long.MAX_VALUE))
    }
}
