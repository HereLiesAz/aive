package com.hereliesaz.geministrator.workflow

import com.russhwolf.settings.Settings

/** The retention choices offered to the Keeper; every one lies inside the mailbox's clamp. */
internal enum class PeerRetentionChoice(val millis: Long) {
    OneHour(PeerMailbox.MIN_RETENTION_MILLIS),
    OneDay(PeerMailbox.DEFAULT_RETENTION_MILLIS),
    SevenDays(7L * 86_400_000L),
    ThirtyDays(PeerMailbox.MAX_RETENTION_MILLIS),
}

/** Nearest offered choice at or below [millis] (so a stored odd value never reads as longer than it is); default one day. */
internal fun peerRetentionChoiceFor(millis: Long?): PeerRetentionChoice =
    PeerRetentionChoice.entries.lastOrNull { millis != null && it.millis <= millis } ?: PeerRetentionChoice.OneDay.takeIf { millis == null }
        ?: PeerRetentionChoice.OneHour

/** One small settings-backed value: the chosen retention. Only expiry changes; no note is removed by choosing. */
internal class PeerRetentionSetting(private val settings: Settings) {
    fun choice(): PeerRetentionChoice = peerRetentionChoiceFor(settings.getLongOrNull(KEY))
    fun millis(): Long = choice().millis
    fun set(choice: PeerRetentionChoice) = settings.putLong(KEY, choice.millis)
    fun clear() = settings.remove(KEY)

    private companion object { const val KEY = "aive.peer.mailbox.retention.v1" }
}
