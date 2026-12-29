@file:OptIn(DelicateCryptographyApi::class)

package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.normalizeNfc
import com.hereliesaz.geministrator.setupFileCryptographyProvider
import dev.whyoleg.cryptography.BinarySize.Companion.bits
import dev.whyoleg.cryptography.CryptographySystem
import dev.whyoleg.cryptography.DelicateCryptographyApi
import dev.whyoleg.cryptography.algorithms.AES
import dev.whyoleg.cryptography.algorithms.PBKDF2
import dev.whyoleg.cryptography.algorithms.SHA256
import kotlin.coroutines.cancellation.CancellationException
import kotlin.io.encoding.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/*
 * A memory backup is sealed on the device under a passphrase the keeper chooses, before it goes anywhere: a file the keeper
 * saves, and later a cloud the keeper picks. The passphrase is never stored and never sent; the cloud (or whoever holds the file)
 * sees only the envelope below.
 *
 * The same primitives as the setup file (`SetupFile.kt`) and the same platform providers (`setupFileCryptographyProvider`, so
 * Android uses its bundled BouncyCastle, which has PBKDF2-HMAC-SHA256): PBKDF2-HMAC-SHA256 at 600,000 rounds -> AES-256-GCM, a fresh
 * 16-byte salt and 12-byte nonce for every seal. The envelope's own header (format, version, KDF, rounds, cipher, time) is the
 * cipher's associated data, so an edited header fails like a wrong passphrase. Argon2 is not a dependency of this project, so it is not used.
 */

const val MEMORY_BACKUP_EXTENSION: String = ".aive-memory"
const val MEMORY_BACKUP_MIME_TYPE: String = "application/vnd.theaive.memory"
const val MEMORY_BACKUP_FORMAT: String = "aive.memory-backup"
const val MEMORY_BACKUP_FORMAT_VERSION: Int = 1

/** Why a backup could not be opened. The UI maps each to its own words. */
enum class MemoryBackupFailure {
    NotABackup,
    UnsupportedVersion,
    WrongPassphrase,
    CryptoUnavailable,
}

class MemoryBackupException(val failure: MemoryBackupFailure, message: String, cause: Throwable? = null) :
    IllegalArgumentException(message, cause)

/** The sealed file as stored: everything but the passphrase. */
@Serializable
internal data class MemoryBackupEnvelope(
    val format: String = MEMORY_BACKUP_FORMAT,
    val formatVersion: Int = MEMORY_BACKUP_FORMAT_VERSION,
    val createdAtEpochMillis: Long,
    val kdf: String = KDF_NAME,
    val iterations: Int,
    /** Base64. */
    val salt: String,
    val cipher: String = CIPHER_NAME,
    /** Base64 of the 12-byte nonce. */
    val iv: String,
    /** Base64 of the ciphertext followed by the 16-byte GCM tag. */
    val ciphertext: String,
)

/** A backup opened and authenticated. */
data class OpenedMemoryBackup(val createdAtEpochMillis: Long, val plaintext: String)

private const val KDF_NAME = "PBKDF2-HMAC-SHA256"
private const val CIPHER_NAME = "AES-256-GCM"
private const val SALT_BYTES = 16
private const val IV_BYTES = 12

/** Upper bound on a file's own round count, so a crafted file cannot hang a restore. */
private const val MAX_ITERATIONS = 10_000_000

object MemoryBackupCrypto {
    /** OWASP's 2023 figure for PBKDF2-HMAC-SHA256. */
    const val ITERATIONS: Int = 600_000

    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    /**
     * [plaintext] sealed under [passphrase], as the envelope's JSON text. [iterations] is for tests only; a real backup uses
     * [ITERATIONS]. Throws [IllegalArgumentException] for an empty passphrase and [MemoryBackupException] where the platform has no
     * PBKDF2 or AES-GCM.
     */
    suspend fun seal(
        plaintext: String,
        passphrase: String,
        createdAtEpochMillis: Long,
        iterations: Int = ITERATIONS,
    ): String {
        require(passphrase.isNotEmpty()) { "A passphrase is required" }
        require(iterations in 1..MAX_ITERATIONS) { "Rounds out of range" }
        val random = CryptographySystem.getDefaultRandom()
        val salt = random.nextBytes(SALT_BYTES)
        val iv = random.nextBytes(IV_BYTES)
        val ciphertext = crypto {
            cipherFor(deriveKey(normalizeNfc(passphrase), salt, iterations)).encryptWithIv(
                iv,
                plaintext.encodeToByteArray(),
                associatedData(MEMORY_BACKUP_FORMAT, MEMORY_BACKUP_FORMAT_VERSION, KDF_NAME, iterations, CIPHER_NAME, createdAtEpochMillis),
            )
        }
        return json.encodeToString(
            MemoryBackupEnvelope.serializer(),
            MemoryBackupEnvelope(
                createdAtEpochMillis = createdAtEpochMillis,
                iterations = iterations,
                salt = Base64.encode(salt),
                iv = Base64.encode(iv),
                ciphertext = Base64.encode(ciphertext),
            ),
        )
    }

    /** Validates and opens [encoded]; throws [MemoryBackupException] and has no other effect. */
    suspend fun open(encoded: String, passphrase: String): OpenedMemoryBackup {
        if (encoded.isBlank()) {
            throw MemoryBackupException(MemoryBackupFailure.NotABackup, "The file is empty")
        }
        val envelope = try {
            json.decodeFromString(MemoryBackupEnvelope.serializer(), encoded)
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            throw MemoryBackupException(MemoryBackupFailure.NotABackup, "Not a memory backup", failure)
        }
        if (envelope.format != MEMORY_BACKUP_FORMAT) {
            throw MemoryBackupException(MemoryBackupFailure.NotABackup, "Not a memory backup (format=${envelope.format})")
        }
        if (envelope.formatVersion > MEMORY_BACKUP_FORMAT_VERSION || envelope.formatVersion < 1) {
            throw MemoryBackupException(
                MemoryBackupFailure.UnsupportedVersion,
                "Memory backup version ${envelope.formatVersion} is not supported (max $MEMORY_BACKUP_FORMAT_VERSION)",
            )
        }
        if (envelope.kdf != KDF_NAME || envelope.cipher != CIPHER_NAME || envelope.iterations !in 1..MAX_ITERATIONS) {
            throw MemoryBackupException(MemoryBackupFailure.UnsupportedVersion, "Memory backup encryption is not supported")
        }
        val (salt, iv, ciphertext) = try {
            Triple(Base64.decode(envelope.salt), Base64.decode(envelope.iv), Base64.decode(envelope.ciphertext))
        } catch (failure: IllegalArgumentException) {
            throw MemoryBackupException(MemoryBackupFailure.NotABackup, "Memory backup encoding is damaged", failure)
        }
        if (salt.isEmpty() || iv.size != IV_BYTES) {
            throw MemoryBackupException(MemoryBackupFailure.NotABackup, "Memory backup encoding is damaged")
        }
        val aad = associatedData(envelope.format, envelope.formatVersion, envelope.kdf, envelope.iterations, envelope.cipher, envelope.createdAtEpochMillis)
        // The passphrase is used in Unicode form C, so the same words typed on another keyboard open it.
        val plaintext = try {
            crypto { cipherFor(deriveKey(normalizeNfc(passphrase), salt, envelope.iterations)).decryptWithIv(iv, ciphertext, aad) }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: MemoryBackupException) {
            throw failure
        } catch (failure: Exception) {
            // GCM cannot tell a wrong passphrase from a changed file; both mean "do not trust it".
            throw MemoryBackupException(MemoryBackupFailure.WrongPassphrase, "Wrong passphrase or damaged backup", failure)
        }
        return OpenedMemoryBackup(envelope.createdAtEpochMillis, plaintext.decodeToString())
    }

    /** The bytes the cipher authenticates besides the ciphertext: the header, so none of it can be changed unnoticed. */
    internal fun associatedData(format: String, version: Int, kdf: String, iterations: Int, cipher: String, createdAtEpochMillis: Long): ByteArray =
        "$format|$version|$kdf|$iterations|$cipher|$createdAtEpochMillis".encodeToByteArray()

    /** PBKDF2-HMAC-SHA256 of [passphrase] (as given: no normalization) with [salt], 32 bytes. */
    internal suspend fun deriveKey(passphrase: String, salt: ByteArray, iterations: Int): ByteArray =
        setupFileCryptographyProvider().get(PBKDF2)
            .secretDerivation(SHA256, iterations, 256.bits, salt)
            .deriveSecretToByteArray(passphrase.encodeToByteArray())

    internal suspend fun cipherFor(keyBytes: ByteArray) =
        setupFileCryptographyProvider().get(AES.GCM).keyDecoder().decodeFromByteArray(AES.Key.Format.RAW, keyBytes).cipher()

    /** A missing algorithm (the library throws [IllegalStateException]) is [MemoryBackupFailure.CryptoUnavailable], not a wrong passphrase. */
    private inline fun <T> crypto(block: () -> T): T = try {
        block()
    } catch (failure: CancellationException) {
        throw failure
    } catch (failure: IllegalStateException) {
        throw MemoryBackupException(MemoryBackupFailure.CryptoUnavailable, "Memory backup encryption is not available here", failure)
    }
}

/** "name.aive-memory": [this] cleaned of characters a file name cannot hold, with the extension added once. */
fun String.asMemoryBackupFileName(): String {
    val clean = trim()
        .ifEmpty { "The Aive memory" }
        .replace(Regex("[\\\\/:*?\"<>|]+"), "-")
        .trim('.', ' ')
        .ifEmpty { "The Aive memory" }
    return if (clean.endsWith(MEMORY_BACKUP_EXTENSION, ignoreCase = true)) clean else clean + MEMORY_BACKUP_EXTENSION
}
