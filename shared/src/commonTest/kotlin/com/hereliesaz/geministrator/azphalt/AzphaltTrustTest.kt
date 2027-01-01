package com.hereliesaz.geministrator.azphalt

import com.hereliesaz.geministrator.Sha256
import com.hereliesaz.geministrator.persistence.InMemoryWorkflowPersistence
import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Whose signature counts is decided on this device, not by what the store says today. */
class AzphaltTrustTest {
    private val first = "Zmlyc3Q="
    private val second = "c2Vjb25k"
    private val entitlementKey = AZPHALT_STORE_PINNED_KEYS.single { it.keyId == "store-v1" }.publicKey
    private val packageKey = AZPHALT_STORE_PINNED_KEYS.single { it.keyId == "packages-v1" }.publicKey
    private var signer = first
    private var version = "1.0.0"
    private var named = listOf(first)
    private var purposes = emptyMap<String, String>()
    private var repositoryUrl = "https://repo.example"
    private var revoked = false
    private val trust = SettingsAzphaltTrustStore(MapSettings())
    private val pins = SettingsAzphaltPublisherPinStore(MapSettings())
    private val texts = SettingsAzphaltTextAssetStore(MapSettings())

    private fun entries(): Map<String, ByteArray> {
        val license = "MIT".encodeToByteArray()
        val seed = "a\tb\n".encodeToByteArray()
        val manifest = """{"azphalt":"1.0","id":"seed.pack","name":"Seeds","author":"Ada","version":"$version","kind":"asset","license":"MIT",""" +
            """"compat":">=0.1","files":{"seed.tsv":"sha256-${Sha256.hex(seed)}","LICENSE":"sha256-${Sha256.hex(license)}"},""" +
            """"assets":[{"type":"seed","path":"seed.tsv"}]}"""
        val signature = """{"alg":"ed25519","publicKey":"$signer","signature":"c2ln"}"""
        return mapOf(
            "manifest.json" to manifest.encodeToByteArray(), "LICENSE" to license, "seed.tsv" to seed,
            "signature.json" to signature.encodeToByteArray(),
        )
    }

    /** A new service each time, as after a restart: only what is stored carries over. */
    private fun service(): AzphaltStoreService {
        val installs = SettingsAzphaltInstallStore(MapSettings())
        val engine = MockEngine { request ->
            val path = request.url.encodedPath
            respond(
                when {
                    path.endsWith("azphalt-repository.json") ->
                        """{"name":"s","version":"1","signingKeys":[${named.joinToString(",") { key ->
                            """{"publicKey":"$key"${purposes[key]?.let { ",\"purpose\":\"$it\"" }.orEmpty()}}"""
                        }}]}"""
                    path.endsWith("/revocations") ->
                        if (revoked) """{"revocations":[{"id":"seed.pack","version":"$version"}]}""" else """{"revocations":[]}"""
                    path.endsWith("/download") -> "archive"
                    else -> """{"id":"seed.pack","name":"Seeds","version":"$version","kind":"asset"}"""
                },
            )
        }
        return AzphaltStoreService(
            repository = AzphaltRepositoryClient(HttpClient(engine), repositoryUrl),
            verifier = AzphaltPackageVerifier(
                archiveReader = AzphaltArchiveReader { entries() },
                ed25519 = AzphaltEd25519Verifier { _, _, _ -> true },
                publisherPins = pins,
            ),
            installer = AzphaltWorkflowPackageInstaller(InMemoryWorkflowPersistence(), installs, pins),
            installStore = installs,
            trust = trust,
            textAssetStoreOverride = texts,
        )
    }

    @Test
    fun aKeyTheStoreNamesLaterCountsOnlyOnceAccepted() = runBlocking<Unit> {
        assertTrue(service().prepareTextAssetInstall("seed.pack").verification.trusted)
        assertNull(service().storeKeyChange())

        named = listOf(first, second)
        signer = second
        val prepared = service().prepareTextAssetInstall("seed.pack")
        assertFalse(prepared.verification.trusted)
        assertFailsWith<IllegalArgumentException> { service().installTextAsset(prepared) }

        val change = assertNotNull(service().storeKeyChange())
        assertEquals(listOf(second), change.added.map { it.publicKey })
        service().acceptStoreKeys(change)
        assertNull(service().storeKeyChange())
        assertTrue(service().prepareTextAssetInstall("seed.pack").verification.trusted)
    }

    @Test
    fun aKeyTheStoreWithdrewStopsCounting() = runBlocking<Unit> {
        named = listOf(first, second)
        assertTrue(service().prepareTextAssetInstall("seed.pack").verification.trusted)
        named = listOf(second)
        assertFalse(service().prepareTextAssetInstall("seed.pack").verification.trusted)
    }

    @Test
    fun aPublisherThePersonTrustsCountsUntilTheyStop() = runBlocking<Unit> {
        signer = second
        val prepared = service().prepareTextAssetInstall("seed.pack")
        assertFalse(prepared.verification.signerTrusted)

        val now = service().trustPublisher(prepared.verification)
        assertTrue(now.trusted)
        // Trusting the signer says nothing about whether the store withdrew the version.
        assertFalse(service().trustPublisher(prepared.verification, revocationStatusVerified = false).trusted)
        assertEquals(listOf(AzphaltTrustedPublisher(second, "Ada")), service().trustedPublishers())
        assertTrue(service().prepareTextAssetInstall("seed.pack").verification.trusted)
        assertEquals("seed.pack", service().installTextAsset(prepared))

        service().forgetPublisher(second)
        assertFalse(service().prepareTextAssetInstall("seed.pack").verification.trusted)
    }

    @Test
    fun aDataPackageRemembersItsPublisherFromTheFirstInstall() = runBlocking<Unit> {
        named = listOf(first, second)
        service().installTextAsset(service().prepareTextAssetInstall("seed.pack"))

        signer = second
        version = "1.1.0"
        val changed = service().prepareTextAssetInstall("seed.pack")
        assertTrue(changed.verification.publisherChanged)
        assertFailsWith<IllegalArgumentException> { service().installTextAsset(changed) }
        assertEquals("1.0.0", texts.version("seed.pack"))
        service().installTextAsset(changed, allowPublisherChange = true)
        assertEquals("1.1.0", texts.version("seed.pack"))
    }

    @Test
    fun aDataPackageWithdrawnAfterItWasPreparedIsNotInstalled() = runBlocking<Unit> {
        val prepared = service().prepareTextAssetInstall("seed.pack")
        revoked = true
        assertFailsWith<IllegalArgumentException> { service().installTextAsset(prepared) }
        assertNull(texts.version("seed.pack"))
    }

    @Test
    fun aFirstVisitCannotSubstituteTheOfficialStoresKeys() = runBlocking<Unit> {
        repositoryUrl = AZPHALT_STORE_URL
        named = listOf(first)
        assertFalse(service().prepareTextAssetInstall("seed.pack").verification.trusted)
        assertNull(trust.repositoryKeys(AZPHALT_STORE_URL))

        signer = packageKey
        named = listOf(entitlementKey, packageKey)
        assertTrue(service().prepareTextAssetInstall("seed.pack").verification.trusted)
    }

    @Test
    fun whatADeviceKeptForTheOfficialStoreNoLongerCounts() = runBlocking<Unit> {
        repositoryUrl = AZPHALT_STORE_URL
        trust.keepRepositoryKeys(AZPHALT_STORE_URL, listOf(AzphaltSigningKey(first)))
        named = listOf(first, packageKey)
        assertFalse(service().prepareTextAssetInstall("seed.pack").verification.trusted)
    }

    @Test
    fun theEntitlementKeyVouchesForNoPackageWhateverTheStoreCallsIt() = runBlocking<Unit> {
        repositoryUrl = AZPHALT_STORE_URL
        named = listOf(entitlementKey, packageKey)
        purposes = mapOf(entitlementKey to AZPHALT_PACKAGE_KEY_PURPOSE)
        signer = entitlementKey
        assertFalse(service().prepareTextAssetInstall("seed.pack").verification.trusted)
    }

    @Test
    fun aPinnedKeyTheStoreWithdrewStopsCounting() = runBlocking<Unit> {
        repositoryUrl = AZPHALT_STORE_URL
        named = listOf(entitlementKey)
        signer = packageKey
        assertFalse(service().prepareTextAssetInstall("seed.pack").verification.trusted)
    }

    @Test
    fun aNewKeyOfTheOfficialStoreWaitsForAnUpdateOfTheApp() = runBlocking<Unit> {
        repositoryUrl = AZPHALT_STORE_URL
        named = listOf(entitlementKey, packageKey, second)
        purposes = mapOf(entitlementKey to AZPHALT_ENTITLEMENT_KEY_PURPOSE, packageKey to AZPHALT_PACKAGE_KEY_PURPOSE, second to AZPHALT_PACKAGE_KEY_PURPOSE)
        signer = second
        assertFalse(service().prepareTextAssetInstall("seed.pack").verification.trusted)
        val change = assertNotNull(service().storeKeyChange())
        assertTrue(change.needsAppUpdate)
        assertEquals(listOf(second), change.added.map { it.publicKey })
        assertFailsWith<IllegalArgumentException> { service().acceptStoreKeys(change) }

        // A new key that signs no packages is not the app's business.
        purposes = purposes + (second to AZPHALT_ENTITLEMENT_KEY_PURPOSE)
        assertNull(service().storeKeyChange())
    }

    @Test
    fun theOfficialStoreIsKnownByItsHostHoweverItIsWritten() {
        listOf(AZPHALT_STORE_URL, "HTTPS://Azphalt.Store", "https://azphalt.store:443", "https://azphalt.store.", "https://azphalt.store/repo").forEach {
            assertNotNull(azphaltPinnedKeys(it), it)
        }
        listOf("https://repo.example", "https://azphalt.store.example", "https://azphalt.store@repo.example").forEach {
            assertNull(azphaltPinnedKeys(it), it)
        }
    }

    @Test
    fun aKeyIsReadOnlyInItsOneSpelling() = runBlocking<Unit> {
        listOf("Zm=y", "Zg===", "====").forEach { bad ->
            signer = bad
            assertFailsWith<IllegalArgumentException>(bad) { service().prepareTextAssetInstall("seed.pack") }
        }
    }

    @Test
    fun aPathWithADriveOrAControlCharacterIsUnsafe() {
        listOf("C:/x", "a/b:c", "a\u0000b", "../a", "/a", "a\\b").forEach {
            assertFalse(AzphaltWorkflowPackageInstaller.isSafePackagePath(it), it)
        }
        assertTrue(AzphaltWorkflowPackageInstaller.isSafePackagePath("seed/system archetypes.tsv"))
    }
}
