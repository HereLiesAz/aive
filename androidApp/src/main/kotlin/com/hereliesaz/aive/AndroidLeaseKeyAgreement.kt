package com.hereliesaz.aive

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.annotation.RequiresApi
import com.hereliesaz.geministrator.distributed.LeaseKeyAgreement
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.KeyAgreement

/**
 * This device's ECDH P-256 key for sealed compute leases (docs/architecture/COMPUTE_RELAY_E2E.md), generated inside the Android Keystore beside the
 * signing key; the private key is not exportable. The Keystore can agree on a key only from Android 12 (API 31), so distributed compute is offered
 * there and above.
 */
@RequiresApi(Build.VERSION_CODES.S)
internal class AndroidLeaseKeyAgreement private constructor(
    private val privateKey: PrivateKey,
    override val publicKey: String,
) : LeaseKeyAgreement {
    override fun agree(peerPublicKey: String): ByteArray = KeyAgreement.getInstance("ECDH").run {
        init(privateKey)
        doPhase(KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.decode(peerPublicKey, Base64.NO_WRAP))), true)
        generateSecret()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "aive.distributed-compute.lease-key-agreement"

        fun loadOrCreate(): AndroidLeaseKeyAgreement {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.PrivateKeyEntry
            val entry = existing ?: run {
                KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ANDROID_KEYSTORE).apply {
                    initialize(
                        KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_AGREE_KEY)
                            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                            .build(),
                    )
                }.generateKeyPair()
                keyStore.getEntry(KEY_ALIAS, null) as KeyStore.PrivateKeyEntry
            }
            return AndroidLeaseKeyAgreement(
                privateKey = entry.privateKey,
                publicKey = Base64.encodeToString(entry.certificate.publicKey.encoded, Base64.NO_WRAP),
            )
        }
    }
}
