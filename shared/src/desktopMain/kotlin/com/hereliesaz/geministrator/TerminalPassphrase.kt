package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.control.TerminalLock
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * The keeper's terminal passphrase (docs/MCP.md). The desk key is made from it (PBKDF2-HMAC-SHA256) and is kept nowhere: [file] holds
 * only the salt and the SHA-256 of the key, which check a key and open nothing. A terminal [unlock]s the key from what the keeper
 * types and sends that, never the passphrase. A weak passphrase can still be guessed against the file, and a program that can write
 * the file can put its own check there. `desk_key.rs` reads the same line.
 */
class TerminalPassphrase(private val file: File, private val rounds: Int = ROUNDS) : TerminalLock {
    private class Check(val rounds: Int, val salt: ByteArray, val digest: ByteArray)

    override val isSet: Boolean get() = read() != null

    /** Keeps a check of [passphrase], in place of any other; false when it is shorter than [MIN_LENGTH]. */
    fun set(passphrase: String): Boolean {
        val text = passphrase.trim()
        if (text.length < MIN_LENGTH) return false
        val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
        val encoder = Base64.getEncoder()
        val kept = encoder.encodeToString(salt) + ":" + encoder.encodeToString(digest(derive(text, salt, rounds)))
        OwnerOnlyText.write(file, "$SCHEME:$rounds:$kept")
        return true
    }

    /** The desk key, or null where none is set or [passphrase] is not the one. Slow on purpose. */
    fun unlock(passphrase: String): String? {
        val check = read() ?: return null
        return derive(passphrase.trim(), check.salt, check.rounds).takeIf { matches(it, check) }
    }

    override fun opens(key: String): Boolean = read()?.let { matches(key, it) } == true

    private fun matches(key: String, check: Check): Boolean = MessageDigest.isEqual(digest(key), check.digest)

    private fun read(): Check? = runCatching {
        val parts = file.readText().trim().split(':')
        require(parts.size == 4 && parts[0] == SCHEME)
        val count = parts[1].toInt().also { require(it in 1..MAX_ROUNDS) }
        val decoder = Base64.getDecoder()
        Check(count, decoder.decode(parts[2]), decoder.decode(parts[3]))
    }.getOrNull()

    private fun digest(key: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(key.encodeToByteArray())

    private fun derive(passphrase: String, salt: ByteArray, rounds: Int): String {
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(passphrase.toCharArray(), salt, rounds, KEY_BITS)).encoded
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    companion object {
        const val MIN_LENGTH = 8
        const val SCHEME = "aive-desk-check-1"
        private const val ROUNDS = 600_000
        private const val MAX_ROUNDS = 10_000_000
        private const val SALT_BYTES = 16
        private const val KEY_BITS = 256
    }
}
