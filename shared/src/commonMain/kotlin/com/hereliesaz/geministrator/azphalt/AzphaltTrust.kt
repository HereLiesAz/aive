package com.hereliesaz.geministrator.azphalt

import com.hereliesaz.geministrator.Sha256
import com.russhwolf.settings.Settings
import io.ktor.http.Url
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** The purpose of a key that signs packages, and of one that signs proof of purchase (which vouches for no package). */
const val AZPHALT_PACKAGE_KEY_PURPOSE = "package-catalog"
const val AZPHALT_ENTITLEMENT_KEY_PURPOSE = "entitlement"

/**
 * The official store's keys, as this build of the app knows them (docs/THREAT_MODEL.md, "Updates and packages"). Nothing the network
 * says adds to them: a new one reaches a device in an update of the app.
 */
val AZPHALT_STORE_PINNED_KEYS: List<AzphaltSigningKey> = listOf(
    AzphaltSigningKey(
        publicKey = "MCowBQYDK2VwAyEAyVAYLhxRY2tGPdbjjKQ1j8GxVa1whJSjA79dKH7dum8=",
        keyId = "store-v1",
        purpose = AZPHALT_ENTITLEMENT_KEY_PURPOSE,
    ),
    AzphaltSigningKey(
        publicKey = "MCowBQYDK2VwAyEAWNptGhJCdyjabJ/pEnw+nh41woxC01z6mS8XnL8Cv+M=",
        keyId = "packages-v1",
        purpose = AZPHALT_PACKAGE_KEY_PURPOSE,
    ),
)

/** The keys shipped for [repositoryUrl]: the official store's, by its host however the address is written; null for any other. */
fun azphaltPinnedKeys(repositoryUrl: String): List<AzphaltSigningKey>? {
    val host = Url(repositoryUrl).host.trimEnd('.')
    return AZPHALT_STORE_PINNED_KEYS.takeIf { host.equals(Url(AZPHALT_STORE_URL).host, ignoreCase = true) }
}

/** A publisher whose add-ons the person chose to trust, whatever the store says of them. */
@Serializable
data class AzphaltTrustedPublisher(val publicKey: String, val name: String)

/**
 * Whose signatures count on this device (docs/THREAT_MODEL.md, "Updates and packages"). A package repository names its own signing keys, so
 * its word alone would let whoever controls it, or its answers, vouch for anything. The official store's keys therefore come with the app
 * ([AZPHALT_STORE_PINNED_KEYS]). Those another repository named the first time are kept here, and one it names later counts only after the
 * person accepts it.
 */
interface AzphaltTrustStore {
    /** The keys kept for [repositoryUrl]; null when it has never named any. */
    suspend fun repositoryKeys(repositoryUrl: String): List<AzphaltSigningKey>?
    suspend fun keepRepositoryKeys(repositoryUrl: String, keys: List<AzphaltSigningKey>)
    suspend fun publishers(): List<AzphaltTrustedPublisher>
    suspend fun trustPublisher(publisher: AzphaltTrustedPublisher)
    suspend fun forgetPublisher(publicKey: String)
}

class SettingsAzphaltTrustStore(private val settings: Settings = Settings()) : AzphaltTrustStore {
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun repositoryKeys(repositoryUrl: String): List<AzphaltSigningKey>? = mutex.withLock { readKeys()[repositoryUrl] }

    override suspend fun keepRepositoryKeys(repositoryUrl: String, keys: List<AzphaltSigningKey>) = mutex.withLock {
        settings.putString(REPOSITORY_KEYS, json.encodeToString(keysSerializer, readKeys() + (repositoryUrl to keys)))
    }

    override suspend fun publishers(): List<AzphaltTrustedPublisher> = mutex.withLock { readPublishers() }

    override suspend fun trustPublisher(publisher: AzphaltTrustedPublisher) = mutex.withLock {
        writePublishers(readPublishers().filterNot { it.publicKey == publisher.publicKey } + publisher)
    }

    override suspend fun forgetPublisher(publicKey: String) = mutex.withLock {
        writePublishers(readPublishers().filterNot { it.publicKey == publicKey })
    }

    // An unreadable record throws: reading it as empty would make the next answer of the repository a "first" one.
    private fun readKeys(): Map<String, List<AzphaltSigningKey>> =
        settings.getStringOrNull(REPOSITORY_KEYS)?.let { json.decodeFromString(keysSerializer, it) }.orEmpty()

    private fun readPublishers(): List<AzphaltTrustedPublisher> =
        settings.getStringOrNull(PUBLISHERS)?.let { json.decodeFromString(publishersSerializer, it) }.orEmpty()

    private fun writePublishers(next: List<AzphaltTrustedPublisher>) =
        settings.putString(PUBLISHERS, json.encodeToString(publishersSerializer, next))

    private companion object {
        const val REPOSITORY_KEYS = "aive.azphalt.repository-keys.v1"
        const val PUBLISHERS = "aive.azphalt.trusted-publishers.v1"
        val keysSerializer = MapSerializer(String.serializer(), ListSerializer(AzphaltSigningKey.serializer()))
        val publishersSerializer = ListSerializer(AzphaltTrustedPublisher.serializer())
    }
}

/**
 * Signing keys the store names now that this device does not hold to. None counts. The person can accept another repository's; with
 * [needsAppUpdate] they are the official store's, and only an update of the app can bring them.
 */
data class AzphaltStoreKeyChange(val added: List<AzphaltSigningKey>, val needsAppUpdate: Boolean = false)

/** A key in a form two people can compare: the first 80 bits of its SHA-256, in groups of four. */
fun azphaltKeyFingerprint(publicKey: String): String =
    Sha256.hex(publicKey.filterNot(Char::isWhitespace).encodeToByteArray()).take(20).uppercase().chunked(4).joinToString(" ")
