package com.hereliesaz.geministrator.remotejoin

import java.net.InetAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class RemoteJoinPolicyTest {
    private fun ip(s: String) = InetAddress.getByName(s)

    @Test
    fun anEmptyListMeansYourOwnNetworksOnly() {
        val list = IpAllowlist.parse("")
        assertTrue(list.isDefault)
        for (ok in listOf("127.0.0.1", "10.1.2.3", "172.16.0.9", "172.31.255.255", "192.168.1.50", "169.254.3.4", "::1", "fd12:3456::1", "fe80::1")) assertTrue(list.allows(ip(ok)), ok)
        for (no in listOf("8.8.8.8", "172.32.0.1", "172.15.255.255", "192.169.0.1", "11.0.0.1", "2001:4860:4860::8888", "100.64.0.1")) assertFalse(list.allows(ip(no)), no)
    }

    @Test
    fun anIpv4AddressWrappedInIpv6IsJudgedAsTheIpv4OneItCarries() {
        assertTrue(IpAllowlist.privateOnly.allows(ip("::ffff:192.168.1.5")))
        assertFalse(IpAllowlist.privateOnly.allows(ip("::ffff:8.8.8.8")))
    }

    @Test
    fun anExplicitListAllowsOnlyWhatItNames() {
        val list = IpAllowlist.parse("203.0.113.7, 198.51.100.0/24\n2001:db8::/32")
        assertFalse(list.isDefault)
        assertTrue(list.allows(ip("203.0.113.7")))
        assertFalse(list.allows(ip("203.0.113.8")))
        assertTrue(list.allows(ip("198.51.100.200")))
        assertFalse(list.allows(ip("198.51.101.1")))
        assertTrue(list.allows(ip("2001:db8:1::1")))
        assertFalse(list.allows(ip("192.168.1.1")), "naming a public address does not also allow the private ones")
    }

    @Test
    fun aBadEntryIsRefusedInPlainWordsAndNamesAreNeverLookedUp() {
        for (bad in listOf("example.com", "10.0.0.0/33", "10.0.0.0/x", "999.1.1.1", "::g")) {
            val e = assertFailsWith<IllegalArgumentException>(bad) { IpAllowlist.parse(bad) }
            assertTrue(e.message.orEmpty().isNotBlank(), bad)
        }
        assertFailsWith<IllegalArgumentException> { IpAllowlist.parse((1..40).joinToString(",") { "10.0.0.$it" }) }
    }

    @Test
    fun anythingOutsideThePrivateRangesNeedsTheExtraConfirm() {
        assertFalse(IpAllowlist.allowsPublic(""))
        assertFalse(IpAllowlist.allowsPublic("192.168.1.0/24, 10.0.0.5, fd00::/8"))
        assertTrue(IpAllowlist.allowsPublic("8.8.8.8"))
        assertTrue(IpAllowlist.allowsPublic("0.0.0.0/0"), "everything is public")
        assertTrue(IpAllowlist.allowsPublic("192.168.0.0/8"), "a range wide enough to reach a public address is public")
        assertTrue(IpAllowlist.allowsPublic("10.0.0.1, 203.0.113.0/24"))
        assertTrue(IpAllowlist.allowsPublic("::/0"))
        assertFalse(IpAllowlist.allowsPublic("172.16.0.0/12"))
        assertTrue(IpAllowlist.allowsPublic("172.0.0.0/8"))
    }

    @Test
    fun theSlidingWindowRefusesTheFifthInAMinuteAndForgetsLater() {
        var t = 0L
        val w = SlidingWindow(4, 60_000, { t })
        repeat(4) { assertTrue(w.tryTake("a")) }
        assertFalse(w.tryTake("a"))
        assertTrue(w.tryTake("b"), "another key has its own count")
        t += 60_001
        assertTrue(w.tryTake("a"))
    }

    @Test
    fun aPairingCodeWorksOnceAndOnlyBeforeItExpires() {
        var t = 0L
        val codes = PairingCodes({ t })
        val code = codes.issue()
        assertTrue(Regex("[A-HJ-NP-Z2-9]{4}-[A-HJ-NP-Z2-9]{4}").matches(code), code)
        assertEquals(code, codes.current())
        assertEquals(PairingCodes.Outcome.Accepted, codes.redeem(code.lowercase().replace("-", " "), "10.0.0.2", consume = false), "case and separators do not matter, and a look does not spend it")
        assertEquals(PairingCodes.Outcome.Accepted, codes.redeem(code, "10.0.0.2", consume = true))
        assertEquals(PairingCodes.Outcome.Refused, codes.redeem(code, "10.0.0.2", consume = true), "single use")
        assertEquals(null, codes.current())
        val second = codes.issue()
        t += 5 * 60_000L + 1
        assertEquals(PairingCodes.Outcome.Refused, codes.redeem(second, "10.0.0.2", consume = true), "expired")
    }

    @Test
    fun aNewCodeReplacesTheOldOne() {
        val codes = PairingCodes({ 0L })
        val first = codes.issue()
        val second = codes.issue()
        assertNotEquals(first, second)
        assertEquals(PairingCodes.Outcome.Refused, codes.redeem(first, "10.0.0.2", true))
        assertEquals(PairingCodes.Outcome.Accepted, codes.redeem(second, "10.0.0.2", true))
    }

    @Test
    fun guessingLocksAnAddressOutAndEvenARightCodeIsNotTriedThen() {
        var t = 0L
        // The lock (10 minutes) outlasts the default code expiry (5 minutes), so give the code a longer life to show that the lock, not the clock, ends.
        val codes = PairingCodes({ t }, ttlMillis = 60 * 60_000L, perAddressFailures = 3, overallFailures = 50)
        val code = codes.issue()
        repeat(3) { assertEquals(PairingCodes.Outcome.Refused, codes.redeem("AAAA-AAAA", "10.0.0.9", true)) }
        assertEquals(PairingCodes.Outcome.Locked, codes.redeem(code, "10.0.0.9", true), "locked: the right code is not even compared")
        assertEquals(PairingCodes.Outcome.Accepted, codes.redeem(code, "10.0.0.10", false), "another address is not locked")
        t += 10 * 60_000L + 1
        assertEquals(PairingCodes.Outcome.Accepted, codes.redeem(code, "10.0.0.9", true), "the lock ends")
    }

    @Test
    fun enoughWrongTriesFromAnywhereWithdrawTheCode() {
        val codes = PairingCodes({ 0L }, perAddressFailures = 100, overallFailures = 4)
        val code = codes.issue()
        repeat(4) { i -> codes.redeem("WRONG-$i", "10.0.0.$i", true) }
        assertEquals(null, codes.current(), "the code is withdrawn")
        assertEquals(PairingCodes.Outcome.Locked, codes.redeem(code, "10.0.0.50", true))
        codes.issue() // the person makes a new one on the Host desk
        assertEquals(PairingCodes.Outcome.Accepted, codes.redeem(codes.current()!!, "10.0.0.50", false))
    }

    @Test
    fun theComparisonDoesNotStopAtTheFirstDifferentCharacter() {
        assertTrue(PairingCodes.constantTimeEquals("ABCD2345", "ABCD2345"))
        assertFalse(PairingCodes.constantTimeEquals("ABCD2345", "ABCD2346"))
        assertFalse(PairingCodes.constantTimeEquals("ABCD2345", "ABCD234"))
        assertFalse(PairingCodes.constantTimeEquals("", "A"))
    }
}
