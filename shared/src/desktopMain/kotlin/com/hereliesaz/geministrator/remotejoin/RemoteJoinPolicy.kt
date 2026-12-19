package com.hereliesaz.geministrator.remotejoin

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.security.SecureRandom

/** One allowed range: an address and how many leading bits must match. */
internal class IpRange(private val network: ByteArray, private val bits: Int) {
    fun contains(address: InetAddress): Boolean {
        val bytes = normalize(address)
        if (bytes.size != network.size) return false
        var left = bits
        for (i in bytes.indices) {
            if (left <= 0) break
            val take = left.coerceAtMost(8)
            val mask = (0xFF shl (8 - take)) and 0xFF
            if ((bytes[i].toInt() and mask) != (network[i].toInt() and mask)) return false
            left -= take
        }
        return true
    }

    companion object {
        /** An IPv4-mapped IPv6 address is judged as the IPv4 address it carries. */
        fun normalize(address: InetAddress): ByteArray {
            val b = address.address
            return if (address is Inet6Address && b.size == 16 && b.take(10).all { it == 0.toByte() } && b[10] == 0xFF.toByte() && b[11] == 0xFF.toByte()) b.copyOfRange(12, 16) else b
        }

        fun parse(text: String): IpRange {
            val t = text.trim()
            val slash = t.indexOf('/')
            val host = if (slash < 0) t else t.substring(0, slash)
            // Only literal addresses: a name would be looked up over the network, and what it answers is not the person's to trust.
            val v4 = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""").matchEntire(host)
            val literal = (v4 != null && v4.groupValues.drop(1).all { it.toInt() in 0..255 }) || (':' in host && host.all { it in "0123456789abcdefABCDEF:." })
            require(literal) { "\u201C$t\u201D is not an address" }
            val address = try { InetAddress.getByName(host) } catch (_: java.net.UnknownHostException) { throw IllegalArgumentException("\u201C$t\u201D is not an address") }
            val bytes = normalize(address)
            val max = bytes.size * 8
            val bits = if (slash < 0) max else t.substring(slash + 1).toIntOrNull() ?: throw IllegalArgumentException("\u201C$t\u201D has no number after the slash")
            require(bits in 0..max) { "\u201C$t\u201D: the number after the slash must be 0 to $max" }
            return IpRange(bytes, bits)
        }
    }
}

/**
 * The addresses allowed to connect to the remote join listener. Empty text means **private networks only**: the ranges a home or office
 * network uses, link-local addresses and this computer. Anything else (a public address, or a range wide enough to include one) is a
 * public allowlist, which the person must confirm separately before the listener starts.
 */
class IpAllowlist private constructor(private val ranges: List<IpRange>, val isDefault: Boolean) {
    fun allows(address: InetAddress): Boolean = ranges.any { it.contains(address) }

    companion object {
        private val privateRanges: List<IpRange> by lazy {
            listOf("127.0.0.0/8", "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "169.254.0.0/16", "::1/128", "fc00::/7", "fe80::/10").map(IpRange::parse)
        }

        val privateOnly: IpAllowlist get() = IpAllowlist(privateRanges, true)

        /** Reads entries separated by commas, spaces or new lines. Throws [IllegalArgumentException] in plain words for a bad one. */
        fun parse(text: String): IpAllowlist {
            val parts = text.split(',', ' ', '\n', '\t', ';').map(String::trim).filter(String::isNotEmpty)
            if (parts.isEmpty()) return privateOnly
            require(parts.size <= 32) { "At most 32 entries" }
            return IpAllowlist(parts.map(IpRange::parse), false)
        }

        /** True when [text] lets in anything that is not inside the private ranges. */
        fun allowsPublic(text: String): Boolean {
            val parts = text.split(',', ' ', '\n', '\t', ';').map(String::trim).filter(String::isNotEmpty)
            if (parts.isEmpty()) return false
            return parts.any { entry ->
                IpRange.parse(entry) // a bad entry throws here, in plain words
                // An entry is private only when every address in it is: its first and last address both fall in a private range.
                val slash = entry.indexOf('/')
                val host = if (slash < 0) entry else entry.substring(0, slash)
                val bytes = IpRange.normalize(InetAddress.getByName(host))
                val bits = if (slash < 0) bytes.size * 8 else entry.substring(slash + 1).toInt()
                val first = bytes.copyOf().also { b -> for (i in b.indices) { val keep = (bits - i * 8).coerceIn(0, 8); b[i] = (b[i].toInt() and ((0xFF shl (8 - keep)) and 0xFF)).toByte() } }
                val last = bytes.copyOf().also { b -> for (i in b.indices) { val keep = (bits - i * 8).coerceIn(0, 8); val mask = (0xFF shl (8 - keep)) and 0xFF; b[i] = ((b[i].toInt() and mask) or (mask.inv() and 0xFF)).toByte() } }
                val firstPrivate = privateRanges.any { it.contains(addressOf(first)) }
                val lastPrivate = privateRanges.any { it.contains(addressOf(last)) }
                !(firstPrivate && lastPrivate)
            }
        }

        private fun addressOf(bytes: ByteArray): InetAddress = InetAddress.getByAddress(bytes)
    }
}

/** A sliding-window counter: at most [max] events in [windowMillis], per key. */
internal class SlidingWindow(private val max: Int, private val windowMillis: Long, private val now: () -> Long) {
    private val events = HashMap<String, ArrayDeque<Long>>()

    @Synchronized
    fun tryTake(key: String): Boolean {
        val q = events.getOrPut(key) { ArrayDeque() }
        val cutoff = now() - windowMillis
        while (q.isNotEmpty() && q.first() <= cutoff) q.removeFirst()
        if (q.size >= max) return false
        q.addLast(now())
        if (events.size > 2_000) events.entries.removeAll { it.value.isEmpty() || it.value.last() <= cutoff }
        return true
    }

    /** Counts without refusing; true once the key has reached [max] in the window. */
    @Synchronized
    fun record(key: String): Boolean {
        val q = events.getOrPut(key) { ArrayDeque() }
        val cutoff = now() - windowMillis
        while (q.isNotEmpty() && q.first() <= cutoff) q.removeFirst()
        q.addLast(now())
        return q.size >= max
    }

    @Synchronized
    fun full(key: String): Boolean {
        val q = events[key] ?: return false
        val cutoff = now() - windowMillis
        while (q.isNotEmpty() && q.first() <= cutoff) q.removeFirst()
        return q.size >= max
    }

    @Synchronized
    fun clear() = events.clear()
}

/**
 * The one-time pairing code the person reads off the Host desk and types on the other computer. Single use, short expiry, compared in
 * constant time, and guarded against guessing: failed tries are counted per address and overall, a few wrong tries from one address lock
 * that address out, and a few overall withdraw the code (the person must make a new one).
 */
class PairingCodes(
    private val now: () -> Long,
    private val random: () -> SecureRandom = { shared },
    private val ttlMillis: Long = 5 * 60_000L,
    perAddressFailures: Int = 5,
    overallFailures: Int = 12,
    private val lockMillis: Long = 10 * 60_000L,
) {
    private var code: String? = null
    private var expiresAt: Long = 0
    private val addressFailures = SlidingWindow(perAddressFailures, lockMillis, now)
    private val overall = SlidingWindow(overallFailures, lockMillis, now)

    sealed interface Outcome {
        data object Accepted : Outcome
        /** The code was wrong, expired, used or withdrawn; the caller is told nothing more. */
        data object Refused : Outcome
        /** Too many wrong tries from this address or overall: no try is even compared. */
        data object Locked : Outcome
    }

    /** A fresh code in groups of four letters and digits (no 0, 1, O or I): about 40 bits. The previous code stops working. */
    @Synchronized
    fun issue(): String {
        val r = random()
        val value = (0 until 8).map { ALPHABET[r.nextInt(ALPHABET.length)] }.joinToString("")
        code = value
        expiresAt = now() + ttlMillis
        overall.clear()
        return display(value)
    }

    @Synchronized
    fun current(): String? = code?.takeIf { now() < expiresAt }?.let(::display)

    @Synchronized
    fun secondsLeft(): Long = if (code == null) 0 else ((expiresAt - now()) / 1000).coerceAtLeast(0)

    @Synchronized
    fun withdraw() { code = null }

    /**
     * Checks [attempt] from [address]. With [consume] a right code is used up; without, it is only checked (the roles list is read with
     * the code before it is spent on a join).
     */
    @Synchronized
    fun redeem(attempt: String, address: String, consume: Boolean): Outcome {
        if (addressFailures.full(address) || overall.full("*")) return Outcome.Locked
        val live = code?.takeIf { now() < expiresAt }
        val given = attempt.uppercase().filter { it.isLetterOrDigit() }
        val ok = live != null && constantTimeEquals(live, given)
        if (!ok) {
            addressFailures.record(address)
            if (overall.record("*")) code = null
            return Outcome.Refused
        }
        if (consume) code = null
        return Outcome.Accepted
    }

    companion object {
        private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        private val shared = SecureRandom()
        private fun display(value: String) = value.chunked(4).joinToString("-")

        fun constantTimeEquals(a: String, b: String): Boolean {
            var diff = a.length xor b.length
            for (i in 0 until maxOf(a.length, b.length)) diff = diff or ((a.getOrElse(i) { '\u0000' }.code) xor (b.getOrElse(i) { '\u0001' }.code))
            return diff == 0
        }
    }
}
