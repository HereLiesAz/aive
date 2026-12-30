package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.Sha256
import com.hereliesaz.geministrator.chat.platformSecureRandomBytesOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * An exported `.ive` project file: the project document ([payload]) and the HMAC-SHA256 of it under the key of the device
 * that saved it (docs/THREAT_MODEL.md, "Persistence"). [keyId] is a digest of that key, so another device can tell whose
 * file it is not. Pure Kotlin over [Sha256], so signing and verification work on every platform without JCE quirks.
 */
@Serializable
data class SignedBundleEnvelope(
    val algorithm: String = ALGORITHM_HMAC_SHA256,
    val payloadSha256: String,
    val signatureHex: String,
    val payload: String,
    val keyId: String,
) {
    companion object {
        const val ALGORITHM_HMAC_SHA256 = "HMAC-SHA256"
    }
}

/** What this device can say about who saved a project file and whether it changed since. */
enum class BundleTrust {
    /** Signed here, and unchanged since. */
    ThisDevice,

    /** Whole, and signed with a key this device does not hold: only the device that saved it can check the signature. */
    UnknownSigner,

    /** No signature. */
    Unsigned,

    /** Its text is not what was signed, or it names this device's key and the signature is not this device's. */
    Altered,
}

/** A project file with its envelope taken off: the project document, and what the signature was worth. */
data class OpenedBundle(val payload: String, val trust: BundleTrust)

object ExportedBundleSignature {
    private const val BLOCK_SIZE = 64
    private const val KEY_ID_CHARS = 16
    private val json = Json { encodeDefaults = true }

    /** A name for [key] that does not give it away. */
    fun keyIdOf(key: ByteArray): String =
        Sha256.hex("aive-bundle-key-v1\n".encodeToByteArray() + key).take(KEY_ID_CHARS)

    /** [payload] signed under [key], as the text of a `.ive` file. */
    fun seal(payload: String, key: ByteArray): String = json.encodeToString(SignedBundleEnvelope.serializer(), sign(payload, key))

    /**
     * Takes the envelope off [content] and says what its signature is worth to a device that holds [key]. Text that is no
     * envelope is an unsigned file and is returned as it is. Nothing is refused: whoever imports it shows [OpenedBundle.trust] first.
     */
    fun open(content: String, key: ByteArray): OpenedBundle {
        val envelope = try {
            json.decodeFromString(SignedBundleEnvelope.serializer(), content)
        } catch (_: IllegalArgumentException) {
            return OpenedBundle(content, BundleTrust.Unsigned)
        }
        val whole = envelope.algorithm == SignedBundleEnvelope.ALGORITHM_HMAC_SHA256 &&
            constantTimeEquals(envelope.payloadSha256.lowercase(), Sha256.hex(envelope.payload.encodeToByteArray()))
        val trust = when {
            !whole -> BundleTrust.Altered
            verify(envelope, key) -> BundleTrust.ThisDevice
            envelope.keyId == keyIdOf(key) -> BundleTrust.Altered
            else -> BundleTrust.UnknownSigner
        }
        return OpenedBundle(envelope.payload, trust)
    }

    fun sign(payload: String, key: ByteArray): SignedBundleEnvelope {
        val bytes = payload.encodeToByteArray()
        val payloadHash = Sha256.hex(bytes)
        val sig = hmacSha256Hex(key, bytes)
        return SignedBundleEnvelope(
            payloadSha256 = payloadHash,
            signatureHex = sig,
            payload = payload,
            keyId = keyIdOf(key),
        )
    }

    /** Returns true iff algorithm, payload SHA-256, and HMAC-SHA256 signature all match in constant time. */
    fun verify(envelope: SignedBundleEnvelope, key: ByteArray): Boolean {
        if (envelope.algorithm != SignedBundleEnvelope.ALGORITHM_HMAC_SHA256) return false
        val bytes = envelope.payload.encodeToByteArray()
        val expectedPayloadHash = Sha256.hex(bytes)
        if (!constantTimeEquals(envelope.payloadSha256.lowercase(), expectedPayloadHash)) return false
        val expectedSig = hmacSha256Hex(key, bytes)
        return constantTimeEquals(envelope.signatureHex.lowercase(), expectedSig)
    }

    internal fun hmacSha256Hex(key: ByteArray, message: ByteArray): String {
        val normalizedKey = if (key.size > BLOCK_SIZE) Sha256.digest(key) else key
        val blockKey = ByteArray(BLOCK_SIZE)
        normalizedKey.copyInto(blockKey)

        val oKeyPad = ByteArray(BLOCK_SIZE) { i -> (blockKey[i].toInt() xor 0x5c).toByte() }
        val iKeyPad = ByteArray(BLOCK_SIZE) { i -> (blockKey[i].toInt() xor 0x36).toByte() }

        val inner = ByteArray(BLOCK_SIZE + message.size)
        iKeyPad.copyInto(inner, 0)
        message.copyInto(inner, BLOCK_SIZE)
        val innerHash = Sha256.digest(inner)

        val outer = ByteArray(BLOCK_SIZE + innerHash.size)
        oKeyPad.copyInto(outer, 0)
        innerHash.copyInto(outer, BLOCK_SIZE)
        return Sha256.hex(outer)
    }

    private fun constantTimeEquals(a: String, b: String): Boolean {
        val aBytes = a.encodeToByteArray()
        val bBytes = b.encodeToByteArray()
        var diff = aBytes.size xor bBytes.size
        val len = maxOf(aBytes.size, bBytes.size)
        for (i in 0 until len) {
            val av = if (i < aBytes.size) aBytes[i].toInt() and 0xff else 0
            val bv = if (i < bBytes.size) bBytes[i].toInt() and 0xff else 0
            diff = diff or (av xor bv)
        }
        return diff == 0
    }
}

/**
 * Persistent device-local HMAC-SHA256 signing key for exported run/project bundles.
 * Stored in [com.hereliesaz.geministrator.persistence.PrivateSettings], outside `.aivesetup` exports.
 */
class BundleSigningKeyStore(
    settings: com.russhwolf.settings.Settings? = null,
    private val key: String = DEFAULT_KEY,
) {
    private val backing: com.russhwolf.settings.Settings by lazy {
        settings ?: com.hereliesaz.geministrator.persistence.PrivateSettings.forKeys(key)
    }

    fun keyHex(): String {
        val existing = backing.getStringOrNull(key)?.trim()?.lowercase()
        if (existing != null && existing.length == KEY_HEX_LENGTH && existing.all(::isHexChar)) return existing
        return rotateKey()
    }

    fun keyBytes(): ByteArray = hexToBytes(keyHex())

    /** Generates, persists, and returns a fresh 32-byte signing key as lowercase hex. */
    fun rotateKey(): String {
        val bytes = checkNotNull(platformSecureRandomBytesOrNull(KEY_BYTES)) { "This device has no source of secure random numbers" }
        val hex = bytes.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
        backing.putString(key, hex)
        return hex
    }

    private fun isHexChar(c: Char): Boolean = c in '0'..'9' || c in 'a'..'f'

    private fun hexToBytes(hex: String): ByteArray = ByteArray(hex.length / 2) { i ->
        hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
    }

    companion object {
        const val DEFAULT_KEY = "aive.export-bundle.signing-key.v1"
        private const val KEY_BYTES = 32
        private const val KEY_HEX_LENGTH = KEY_BYTES * 2
    }
}
