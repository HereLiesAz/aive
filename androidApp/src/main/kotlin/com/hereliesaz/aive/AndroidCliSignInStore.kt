package com.hereliesaz.aive

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The tokens and keys the keeper pasted to sign a vendor CLI in on this phone (docs/Local-CLI-Agents.md, "Signing in on a phone"),
 * one per CLI id, sealed with an Android Keystore key (AES-GCM) like the repository tokens. Read only to set one variable on that
 * CLI's own process for a run.
 */
internal class AndroidCliSignInStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun has(cliId: String): Boolean = preferences.contains("$cliId.ciphertext")

    fun read(cliId: String): String? {
        val encrypted = preferences.getString("$cliId.ciphertext", null) ?: return null
        val iv = preferences.getString("$cliId.iv", null) ?: return null
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, Base64.decode(iv, Base64.NO_WRAP)))
            cipher.doFinal(Base64.decode(encrypted, Base64.NO_WRAP)).decodeToString().trim().takeIf(String::isNotEmpty)
        }.getOrNull()
    }

    fun write(cliId: String, token: String) {
        val clean = token.trim()
        require(clean.isNotEmpty()) { "A sign-in is required" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(clean.encodeToByteArray())
        check(
            preferences.edit()
                .putString("$cliId.ciphertext", Base64.encodeToString(encrypted, Base64.NO_WRAP))
                .putString("$cliId.iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
                .commit(),
        ) { "Could not keep the sign-in" }
    }

    fun clear(cliId: String) {
        preferences.edit().remove("$cliId.ciphertext").remove("$cliId.iv").commit()
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "aive.cli.signin"
        const val PREFERENCES_NAME = "aive.cli.signin"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_BITS = 128
    }
}
