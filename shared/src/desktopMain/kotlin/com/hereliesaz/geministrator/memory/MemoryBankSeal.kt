@file:OptIn(DelicateCryptographyApi::class)

package com.hereliesaz.geministrator.memory

import dev.whyoleg.cryptography.DelicateCryptographyApi
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.Base64
import kotlin.coroutines.cancellation.CancellationException

/*
 * Sealing for memory banks and whole chats that leave the bank directory for a git commit (docs/architecture/MEMORY_GIT_BANKS.md).
 *
 * The cipher and the key derivation are the memory backup's ([MemoryBackupCrypto]): PBKDF2-HMAC-SHA256 and AES-256-GCM. A backup's
 * 600,000 rounds make a typed passphrase slow to guess. This key comes from a seed of 256 random bits, which cannot be guessed at any
 * speed, so one round is used, only to give each purpose and each file its own key.
 *
 * A bank can be large, so it is sealed a chunk at a time and never held whole in RAM.
 */

/** A sealed file could not be opened: another seed sealed it, or it was changed, cut or put under another name. */
class MemoryBankSealException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

/** The one seed: 32 random bytes. Its text is only for the credential store, the repository secret and a file the user asks for. */
class MemoryBankSeed private constructor(private val text: String) {
    /** The seed as it is stored. Never print or log it, and never pass it as an argument. */
    fun secretText(): String = text

    override fun toString(): String = "MemoryBankSeed(hidden)"
    override fun equals(other: Any?): Boolean = other is MemoryBankSeed && other.text == text
    override fun hashCode(): Int = text.hashCode()

    companion object {
        private const val PREFIX = "aive-bank-seed-1-"
        private const val BYTES = 32

        fun generate(): MemoryBankSeed {
            val bytes = ByteArray(BYTES).also { SecureRandom().nextBytes(it) }
            return MemoryBankSeed(PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes))
        }

        /** The seed [text] holds, or null when it is not one: a phrase somebody chose is refused, as it could be guessed. */
        fun parse(text: String): MemoryBankSeed? {
            val clean = text.trim()
            if (!clean.startsWith(PREFIX)) return null
            val bytes = runCatching { Base64.getUrlDecoder().decode(clean.removePrefix(PREFIX)) }.getOrNull() ?: return null
            return if (bytes.size == BYTES) MemoryBankSeed(clean) else null
        }
    }
}

/** Seals and opens streams under one seed. */
class MemoryBankSealer private constructor(
    private val sealKey: String,
    private val nameKey: String,
    /** Says which seed sealed a branch without giving anything of the seed away. */
    val fingerprint: String,
) {
    /** The name [id] has outside this device: the same for every device with the seed, and saying nothing to anyone else. */
    suspend fun opaqueName(id: String): String = derive(nameKey, id.toByteArray(Charsets.UTF_8)).hex().take(32)

    /** Seals all of [input] into [output] as the file [name]; it opens only under that name. */
    suspend fun seal(input: InputStream, output: OutputStream, name: String) {
        val fileId = ByteArray(FILE_ID_BYTES).also { random.nextBytes(it) }
        val cipher = MemoryBackupCrypto.cipherFor(derive(sealKey, fileId))
        val out = DataOutputStream(output)
        out.write(MAGIC)
        out.write(fileId)
        var chunk = input.readNBytes(CHUNK_BYTES)
        var index = 0
        while (true) {
            val next = if (chunk.size < CHUNK_BYTES) ByteArray(0) else input.readNBytes(CHUNK_BYTES)
            val last = next.isEmpty()
            val sealed = cipher.encryptWithIv(nonce(index, last), chunk, associatedData(name))
            out.writeInt(sealed.size)
            out.write(sealed)
            if (last) break
            chunk = next
            index = Math.addExact(index, 1)
        }
        out.flush()
    }

    /** Opens what [seal] made. Text already written to [output] must be thrown away when this throws. */
    suspend fun open(input: InputStream, output: OutputStream, name: String) {
        val source = DataInputStream(input)
        try {
            if (!source.readNBytes(MAGIC.size).contentEquals(MAGIC)) throw MemoryBankSealException("$name is not a sealed memory file")
            val fileId = ByteArray(FILE_ID_BYTES).also { source.readFully(it) }
            val cipher = MemoryBackupCrypto.cipherFor(derive(sealKey, fileId))
            var sealed: ByteArray? = readChunk(source, name) ?: throw EOFException()
            var index = 0
            while (sealed != null) {
                val next = readChunk(source, name)
                // Which chunk is the last is part of its nonce, so a file cut at a chunk's end does not open.
                output.write(cipher.decryptWithIv(nonce(index, last = next == null), sealed, associatedData(name)))
                sealed = next
                index = Math.addExact(index, 1)
            }
            output.flush()
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: MemoryBankSealException) {
            throw failure
        } catch (failure: Exception) {
            throw MemoryBankSealException("$name does not open: it was sealed with another seed, or changed", failure)
        }
    }

    private fun readChunk(source: DataInputStream, name: String): ByteArray? {
        val first = source.read()
        if (first < 0) return null
        val rest = ByteArray(3).also { source.readFully(it) }
        val size = ByteBuffer.wrap(byteArrayOf(first.toByte()) + rest).int
        if (size !in TAG_BYTES..CHUNK_BYTES + TAG_BYTES) throw MemoryBankSealException("$name is damaged")
        return ByteArray(size).also { source.readFully(it) }
    }

    companion object {
        private val MAGIC = "AIVEBANK1\n".toByteArray(Charsets.US_ASCII)
        private const val FILE_ID_BYTES = 16
        private const val TAG_BYTES = 16
        internal const val CHUNK_BYTES = 1 shl 20
        private val random = SecureRandom()

        suspend fun of(seed: MemoryBankSeed): MemoryBankSealer {
            suspend fun key(purpose: String) = derive(seed.secretText(), "aive.memory-banks/v1/$purpose".toByteArray(Charsets.UTF_8)).hex()
            return MemoryBankSealer(key("seal"), key("name"), key("fingerprint").take(16))
        }

        private suspend fun derive(key: String, label: ByteArray): ByteArray = MemoryBackupCrypto.deriveKey(key, label, 1)

        private fun associatedData(name: String): ByteArray = MAGIC + name.toByteArray(Charsets.UTF_8)

        private fun nonce(index: Int, last: Boolean): ByteArray =
            ByteBuffer.allocate(12).putInt(0).putInt(if (last) 1 else 0).putInt(index).array()

        private fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }
    }
}
