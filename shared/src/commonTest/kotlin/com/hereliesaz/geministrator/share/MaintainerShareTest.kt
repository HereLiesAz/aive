package com.hereliesaz.geministrator.share

import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class MaintainerShareTest {
    private val settings = MapSettings()
    private val posted = mutableListOf<String>()
    private var status = HttpStatusCode.Created
    private var clock = 1_000_000L
    private val asked = mutableListOf<Pair<Long, Long>>()
    private var rows = listOf(RecallCount("lineage", "summary", "used", "passed", 2))

    private fun share() = MaintainerShare(
        appVersion = "0.92.5.1",
        platform = "desktop",
        recall = { RecallCountSource { since, until -> asked += since to until; rows } },
        settings = settings,
        client = {
            HttpClient(MockEngine { request ->
                posted += (request.body as TextContent).text
                respond("", status)
            })
        },
        now = { clock },
    )

    @Test
    fun aSwitchTurnedOnWhileReportsWerePrivateReadsAsOff() {
        settings.putString("aive.maintainer-share.v1", """{"enabled":true,"daily":true,"notes":["old"]}""")
        val share = share()
        assertFalse(share.enabled)
        assertFalse(share.daily)
        assertTrue(share.notes.isEmpty())
    }

    @Test
    fun nothingIsKeptOrSentUntilTurnedOn() = runTest {
        val share = share()
        assertFalse(share.enabled)
        assertFalse(share.addNote("it broke"))
        assertNull(share.preview())
        clock += 10 * MaintainerShare.DAY_MILLIS
        assertNull(share.sendIfDue())
        assertEquals(ShareOutcome.Off, share.send(PendingShare("{}", clock, emptyList())))
        assertTrue(posted.isEmpty())
        assertTrue(settings.keys.isEmpty())
    }

    @Test
    fun whatIsShownIsWhatIsPostedAndCountsStartAtTheSwitch() = runTest {
        val share = share()
        share.setEnabled(true)
        val turnedOn = clock
        clock += 5
        assertTrue(share.addNote("the chat froze"))
        val pending = share.preview()!!
        assertEquals(turnedOn to clock, asked.last())
        assertEquals(ShareOutcome.Sent, share.send(pending))
        assertEquals(listOf(pending.body), posted)
        assertTrue(share.notes.isEmpty())
        // The next report counts from the one that arrived, and the same one is not posted twice.
        clock += 5
        share.preview()
        assertEquals(pending.asOfEpochMillis, asked.last().first)
        assertEquals(ShareOutcome.Sent, share.send(pending.copy(asOfEpochMillis = turnedOn)))
        // Pressing Send twice on one preview.
        assertEquals(ShareOutcome.Sent, share.send(pending))
        assertEquals(1, posted.size)
    }

    @Test
    fun aFailedSendKeepsTheNotes() = runTest {
        val share = share()
        share.setEnabled(true)
        share.addNote("it broke")
        status = HttpStatusCode.TooManyRequests
        assertEquals(ShareOutcome.Failed, share.send(share.preview()!!))
        assertEquals(listOf("it broke"), share.notes)
    }

    @Test
    fun turningItOffDropsEverything() = runTest {
        val share = share()
        share.setEnabled(true)
        share.addNote("it broke")
        val pending = share.preview()!!
        share.setEnabled(false)
        assertTrue(settings.keys.isEmpty())
        assertEquals(ShareOutcome.Off, share.send(pending))
        assertTrue(posted.isEmpty())
        // Turned on again, the old report is not sent: it was built before.
        clock += 100
        share.setEnabled(true)
        assertEquals(ShareOutcome.Sent, share.send(pending))
        assertTrue(posted.isEmpty())
    }

    @Test
    fun itSendsOnItsOwnOnlyWithTheDailySwitch() = runTest {
        val share = share()
        share.setDaily(true)
        assertFalse(share.daily)
        assertTrue(settings.keys.isEmpty())
        share.setEnabled(true)
        share.addNote("it broke")
        assertFalse(share.daily)
        clock += 10 * MaintainerShare.DAY_MILLIS
        assertNull(share.sendIfDue())
        assertTrue(posted.isEmpty())
    }

    @Test
    fun itSendsOnItsOwnOnceADayWhatSendNowWould() = runTest {
        share().run {
            setEnabled(true)
            addNote("it broke")
        }
        clock += 3 * MaintainerShare.DAY_MILLIS
        share().setDaily(true)
        // Not at once: a day after the switch.
        assertNull(share().sendIfDue())
        clock += MaintainerShare.DAY_MILLIS
        val shown = share().preview()!!
        assertEquals(ShareOutcome.Sent, share().sendIfDue())
        assertEquals(listOf(shown.body), posted)
        // A new instance is a restart: the switch and the day are remembered.
        clock += MaintainerShare.DAY_MILLIS - 1
        assertTrue(share().daily)
        assertNull(share().sendIfDue())
        clock += 1
        assertEquals(ShareOutcome.Sent, share().sendIfDue())
        assertEquals(2, posted.size)
    }

    @Test
    fun aSendByHandPutsOffTheDailyOne() = runTest {
        val share = share()
        share.setEnabled(true)
        share.setDaily(true)
        clock += MaintainerShare.DAY_MILLIS - 1
        assertEquals(ShareOutcome.Sent, share.send(share.preview()!!))
        clock += 1
        assertNull(share.sendIfDue())
        assertEquals(1, posted.size)
    }

    @Test
    fun aFailedDailySendWaitsForTheNextDay() = runTest {
        share().run {
            setEnabled(true)
            setDaily(true)
        }
        status = HttpStatusCode.InternalServerError
        clock += MaintainerShare.DAY_MILLIS
        assertEquals(ShareOutcome.Failed, share().sendIfDue())
        clock += MaintainerShare.DAY_MILLIS - 1
        assertNull(share().sendIfDue())
        assertEquals(1, posted.size)
        status = HttpStatusCode.Created
        clock += 1
        assertEquals(ShareOutcome.Sent, share().sendIfDue())
        assertEquals(2, posted.size)
    }

    @Test
    fun turningSharingOffTurnsTheDailySwitchOff() = runTest {
        val share = share()
        share.setEnabled(true)
        share.setDaily(true)
        share.setEnabled(false)
        share.setEnabled(true)
        assertFalse(share.daily)
    }

    @Test
    fun aNoteIsRedactedAndBounded() {
        val note = MaintainerShare.redactNote(
            "mail a@b.co from 192.168.1.20 with ghp_abcdefghijklmnopqrstuv in /home/sam/x token=abcd1234 " + "y".repeat(5000),
        )
        for (secret in listOf("a@b.co", "192.168", "ghp_", "sam", "abcd1234")) assertFalse(secret in note, "$secret in $note")
        assertEquals(ReportBounds.MAX_BUG_CHARS, note.length)
    }

    @Test
    fun theReportHoldsOnlyFixedWordsAndStaysInBounds() {
        assertNull(encodeReport("1", "desktop", emptyList(), emptyList(), emptyList()))
        val text = encodeReport("1", "desktop", listOf(RecallCount("Sam's password", "tag", "used", "passed", 1)), emptyList(), listOf("n"))!!
        assertFalse("Sam" in text)
        val many = (1..1000).map { RecallCount("o$it", "s".repeat(32), "u".repeat(32), "c".repeat(32), Long.MAX_VALUE) }
        val notes = List(ReportBounds.MAX_BUG_REPORTS) { "語".repeat(ReportBounds.MAX_BUG_CHARS) }
        assertTrue(encodeReport("1", "desktop", many, emptyList(), notes)!!.encodeToByteArray().size <= ReportBounds.MAX_BYTES)
    }
}
