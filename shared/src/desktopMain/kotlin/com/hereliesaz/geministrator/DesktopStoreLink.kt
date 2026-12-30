package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.azphalt.AzphaltPackageVerifier
import com.hereliesaz.geministrator.azphalt.AzphaltRepositoryClient
import com.hereliesaz.geministrator.azphalt.AzphaltStoreService
import com.hereliesaz.geministrator.azphalt.AzphaltWorkflowPackageInstaller
import com.hereliesaz.geministrator.azphalt.KmpZipAzphaltArchiveReader
import com.hereliesaz.geministrator.azphalt.SettingsAzphaltInstallStore
import com.hereliesaz.geministrator.azphalt.SettingsAzphaltPublisherPinStore
import com.hereliesaz.geministrator.azphalt.SettingsAzphaltTrustStore
import com.hereliesaz.geministrator.azphalt.defaultAzphaltEd25519Verifier
import com.hereliesaz.geministrator.hostbridge.HostBridgeLinks
import com.hereliesaz.geministrator.persistence.InMemoryWorkflowPersistence
import io.ktor.client.HttpClient

/**
 * The desktop has no Store screen, so nothing linked the Store to the tie-in and a host asking for packages was told "the Store is not
 * open". This makes a service for the tie-in alone: it can search and read listings (a public, read-only request to the Store's own
 * address) and nothing else. Nothing is prepared or installed through it: its installer writes only to memory, never to the person's
 * saved swarms or settings, and the tie-in has no member that calls it. Installing stays the person's, on a screen that shows who signed it.
 */
object DesktopStoreLink {
    fun service(httpClient: HttpClient): AzphaltStoreService {
        val pins = SettingsAzphaltPublisherPinStore(com.hereliesaz.geministrator.persistence.InMemorySettings())
        val installs = SettingsAzphaltInstallStore(com.hereliesaz.geministrator.persistence.InMemorySettings())
        return AzphaltStoreService(
            repository = AzphaltRepositoryClient(httpClient),
            verifier = AzphaltPackageVerifier(archiveReader = KmpZipAzphaltArchiveReader(), ed25519 = defaultAzphaltEd25519Verifier(), publisherPins = pins),
            installer = AzphaltWorkflowPackageInstaller(persistence = InMemoryWorkflowPersistence(), installStore = installs, publisherPins = pins),
            installStore = installs,
            trust = SettingsAzphaltTrustStore(com.hereliesaz.geministrator.persistence.InMemorySettings()),
        )
    }

    fun install(httpClient: HttpClient) = HostBridgeLinks.linkStandaloneStore(service(httpClient))
}
