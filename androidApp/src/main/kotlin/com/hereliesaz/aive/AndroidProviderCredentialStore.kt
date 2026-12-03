package com.hereliesaz.aive

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.hereliesaz.geministrator.ProviderCatalog
import com.hereliesaz.geministrator.log.AppLog
import java.security.KeyStore
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class AndroidProviderCredentialStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    fun read(providerId: String): String? = unseal(providerId, "key")

    /** A signed-in web session (the cookies of a chat site, docs/Web-Sessions.md), sealed with the same Keystore key as an API key. */
    fun readSession(providerId: String): String? = unseal(sessionSlot(providerId), "session")

    fun writeSession(providerId: String, cookies: String) {
        val clean = cookies.trim()
        require(clean.isNotEmpty()) { "A session is required" }
        seal(sessionSlot(providerId), clean)
    }

    fun clearSession(providerId: String) = clear(sessionSlot(providerId))

    private fun sessionSlot(providerId: String) = "$providerId.session"

    private fun unseal(providerId: String, what: String): String? {
        val encrypted = preferences.getString(ciphertextKey(providerId), null) ?: return null
        val iv = preferences.getString(ivKey(providerId), null) ?: return null
        // Reading never mints a key: a new key could not decrypt what the old one sealed, and would hide the loss.
        val key = existingKey()
        if (key == null) {
            keyLost(providerId, "its Keystore key is gone", what)
            return null
        }
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, Base64.decode(iv, Base64.NO_WRAP)))
            cipher.doFinal(Base64.decode(encrypted, Base64.NO_WRAP))
                .decodeToString()
                .trim()
                .takeIf(String::isNotEmpty)
        } catch (failure: AEADBadTagException) {
            keyLost(providerId, "it can no longer be decrypted", what)
            null
        } catch (failure: Exception) {
            // Possibly temporary (Keystore busy or locked): keep the saved key and say so.
            AppLog.record("credentials", "The saved $what for $providerId could not be read just now: ${failure::class.simpleName}.")
            null
        }
    }

    /** The unreadable copy is removed so the Source shows as not connected, and the keeper is told to reconnect. */
    private fun keyLost(providerId: String, reason: String, what: String = "key") {
        clear(providerId)
        AppLog.record(
            "credentials",
            "The saved $what for ${providerId.removeSuffix(".session")} was lost ($reason). " +
                if (what == "session") "Sign in to that Source again." else "Reconnect that Source in Settings and enter its key again.",
        )
    }

    fun readAll(): Map<String, String> = buildMap {
        ProviderCatalog.entries.forEach { entry ->
            read(entry.id)?.let { put(entry.id, it) }
        }
    }

    fun write(providerId: String, apiKey: String) {
        require(ProviderCatalog.entry(providerId) != null) { "Unknown provider $providerId" }
        val clean = apiKey.trim()
        require(clean.isNotEmpty()) { "API key is required" }
        seal(providerId, clean)
    }

    private fun seal(providerId: String, clean: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(clean.encodeToByteArray())

        check(
            preferences.edit()
                .putString(ciphertextKey(providerId), Base64.encodeToString(encrypted, Base64.NO_WRAP))
                .putString(ivKey(providerId), Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
                .commit(),
        ) { "Could not persist provider credential" }
    }

    fun clear(providerId: String) {
        preferences.edit()
            .remove(ciphertextKey(providerId))
            .remove(ivKey(providerId))
            .commit()
    }

    private fun ciphertextKey(providerId: String) = "$providerId.ciphertext"
    private fun ivKey(providerId: String) = "$providerId.iv"

    private fun existingKey(): SecretKey? {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return keyStore.getKey(KEY_ALIAS, null) as? SecretKey
    }

    private fun getOrCreateKey(): SecretKey {
        existingKey()?.let { return it }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "aive.provider.api-key"
        const val PREFERENCES_NAME = "aive.credentials"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_BITS = 128
    }
}
