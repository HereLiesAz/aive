package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.azphalt.AzphaltPackageVerifier
import com.hereliesaz.geministrator.azphalt.AzphaltRepositoryClient
import com.hereliesaz.geministrator.azphalt.AzphaltStoreService
import com.hereliesaz.geministrator.azphalt.AzphaltWorkflowPackageInstaller
import com.hereliesaz.geministrator.azphalt.FileInstalledModelRecords
import com.hereliesaz.geministrator.azphalt.KmpZipAzphaltArchiveReader
import com.hereliesaz.geministrator.azphalt.LocalModelPackageInstaller
import com.hereliesaz.geministrator.azphalt.SettingsAzphaltInstallStore
import com.hereliesaz.geministrator.azphalt.SettingsAzphaltPublisherPinStore
import com.hereliesaz.geministrator.azphalt.SettingsAzphaltTrustStore
import com.hereliesaz.geministrator.azphalt.defaultAzphaltEd25519Verifier
import com.hereliesaz.geministrator.inference.LiteRtLmContainer
import com.hereliesaz.geministrator.persistence.WorkflowPersistenceFactory
import com.hereliesaz.geministrator.providers.gguf.LocalModelRunnerHost
import com.hereliesaz.geministrator.providers.llm.LocalLfmModels
import io.ktor.client.HttpClient
import java.io.File

/** The Store on a computer: the same verified installs as a phone's, with its models under `~/.aive/models/store`. */
internal object DesktopStore {
    fun defaultModelRoot(): File = File(System.getProperty("user.home"), ".aive/models/store")

    /** GGUF files, for the computer's own llama.cpp ([DesktopLlamaRunner]), and LiteRT-LM files, for the runtime in the app. */
    fun modelInstaller(downloadClient: HttpClient, root: File = defaultModelRoot()): LocalModelPackageInstaller {
        val downloader = DesktopResumableFileDownloader(downloadClient)
        return LocalModelPackageInstaller(
            root = root,
            records = FileInstalledModelRecords(File(root, "installed.v1.json")),
            download = { url, output, sha256, size -> downloader.downloadVerified(url, output, sha256, size) },
            platform = "desktop",
            supportedAssetTypes = setOf("gguf", "model"),
            hasRuntime = LiteRtLmContainer::isRuntime,
            release = { packageId ->
                LocalLfmModels.release(packageId)
                LocalModelRunnerHost.runner?.stop(packageId)
            },
        )
    }

    /** [httpClient] reads the Store; [downloadClient] fetches the models, which are far larger. */
    fun service(httpClient: HttpClient, downloadClient: HttpClient): AzphaltStoreService {
        val installStore = SettingsAzphaltInstallStore()
        val publisherPins = SettingsAzphaltPublisherPinStore()
        return AzphaltStoreService(
            repository = AzphaltRepositoryClient(httpClient),
            verifier = AzphaltPackageVerifier(
                archiveReader = KmpZipAzphaltArchiveReader(),
                ed25519 = defaultAzphaltEd25519Verifier(),
                publisherPins = publisherPins,
            ),
            installer = AzphaltWorkflowPackageInstaller(
                persistence = WorkflowPersistenceFactory.durable,
                installStore = installStore,
                publisherPins = publisherPins,
            ),
            installStore = installStore,
            trust = SettingsAzphaltTrustStore(),
            modelInstaller = modelInstaller(downloadClient),
        )
    }
}
