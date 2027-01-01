package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.control.TerminalLock
import java.io.File
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * The desk key, locked with the keeper's terminal passphrase (docs/MCP.md). [file] holds the key sealed with AES-256-GCM under a
 * PBKDF2-HMAC-SHA256 key, beside the SHA-256 of the key itself: a terminal [unlock]s it with what the keeper types, and the host only
 * asks whether a key [opens]. The passphrase is never stored and never sent. A weak one can still be guessed against the file, and a
 * program that can write the file can replace it. `desk_key.rs` reads the same line.
 */
class TerminalPassphrase(private val file: File, private val rounds: Int = ROUNDS) : TerminalLock {
    private class Locked(val rounds: Int, val salt: ByteArray, val nonce: ByteArray, val sealed: ByteArray, val check: ByteArray)

    override val isSet: Boolean get() = read() != null

    /** Makes a new desk key locked with [passphrase], in place of any other; false when it is shorter than [MIN_LENGTH]. */
    fun set(passphrase: String): Boolean {
        val text = passphrase.trim()
        if (text.length < MIN_LENGTH) return false
        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val key = newBearerToken()
        val sealed = cipher(Cipher.ENCRYPT_MODE, text, salt, nonce, rounds).doFinal(key.encodeToByteArray())
        val encoder = Base64.getEncoder()
        val parts = listOf(salt, nonce, sealed, digest(key)).joinToString(":") { encoder.encodeToString(it) }
        OwnerOnlyText.write(file, "$SCHEME:$rounds:$parts")
        return true
    }

    /** The desk key, or null where none is set or [passphrase] is not the one. Slow on purpose. */
    fun unlock(passphrase: String): String? {
        val locked = read() ?: return null
        return try {
            cipher(Cipher.DECRYPT_MODE, passphrase.trim(), locked.salt, locked.nonce, locked.rounds).doFinal(locked.sealed).decodeToString()
        } catch (_: GeneralSecurityException) {
            null
        }
    }

    override fun opens(key: String): Boolean = read()?.let { MessageDigest.isEqual(digest(key), it.check) } == true

    private fun read(): Locked? = runCatching {
        val parts = file.readText().trim().split(':')
        require(parts.size == 6 && parts[0] == SCHEME)
        val count = parts[1].toInt().also { require(it in 1..MAX_ROUNDS) }
        val decoder = Base64.getDecoder()
        Locked(count, decoder.decode(parts[2]), decoder.decode(parts[3]), decoder.decode(parts[4]), decoder.decode(parts[5]))
    }.getOrNull()

    private fun digest(key: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(key.encodeToByteArray())

    private fun cipher(mode: Int, passphrase: String, salt: ByteArray, nonce: ByteArray, rounds: Int): Cipher {
        val derived = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(passphrase.toCharArray(), salt, rounds, KEY_BITS)).encoded
        return Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, SecretKeySpec(derived, "AES"), GCMParameterSpec(TAG_BITS, nonce)) }
    }

    companion object {
        const val MIN_LENGTH = 8
        const val SCHEME = "aive-desk-1"
        private const val ROUNDS = 600_000
        private const val MAX_ROUNDS = 10_000_000
        private const val SALT_BYTES = 16
        private const val NONCE_BYTES = 12
        private const val KEY_BITS = 256
        private const val TAG_BITS = 128
    }
}
