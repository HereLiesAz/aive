package com.hereliesaz.geministrator.azphalt

import com.hereliesaz.geministrator.Sha256
import com.hereliesaz.geministrator.memory.BisociationSeedPack
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AzphaltTextAssetInstallerTest {
    private val rows = "shifting_the_burden\tMECHANISM_BRIDGE\t\t\n"
    private val definitions = "shifting_the_burden\tA symptomatic remedy erodes the lasting fix.\n"
    private val devices = "chiasmus\tChiasmus\tAn ABBA reversal.\n"

    private fun entries(
        kind: String = "asset", version: String = "0.1.0", tamper: Boolean = false, path: String = "seed/system-archetypes.rows.tsv",
    ): Map<String, ByteArray> {
        val license = "MIT".encodeToByteArray()
        val payload = mapOf(
            "seed/system-archetypes.rows.tsv" to rows, "seed/system-archetypes.definitions.tsv" to definitions, "seed/rhetorical-devices.tsv" to devices,
        ).mapValues { it.value.encodeToByteArray() }
        val files = (payload.map { it.key to "sha256-${Sha256.hex(it.value)}" } + ("LICENSE" to "sha256-${Sha256.hex(license)}"))
            .joinToString(",") { "\"${it.first}\":\"${it.second}\"" }
        val assets = payload.keys.joinToString(",") { "{\"type\":\"seed\",\"path\":\"${if (it == "seed/system-archetypes.rows.tsv") path else it}\"}" }
        val manifest = """{"azphalt":"1.0","id":"seed.pack","name":"n","version":"$version","kind":"$kind","license":"MIT","compat":">=0.1","files":{$files},"assets":[$assets]}"""
        val body = if (tamper) payload + ("seed/system-archetypes.rows.tsv" to "x".encodeToByteArray()) else payload
        return mapOf("manifest.json" to manifest.encodeToByteArray(), "LICENSE" to license) + body
    }

    private fun installer(entries: Map<String, ByteArray>, store: AzphaltTextAssetStore) = AzphaltTextAssetInstaller(
        AzphaltPackageVerifier(
            archiveReader = object : AzphaltArchiveReader { override suspend fun read(bytes: ByteArray) = entries },
            ed25519 = object : AzphaltEd25519Verifier { override suspend fun verify(publicKeySpki: ByteArray, message: ByteArray, signature: ByteArray) = true },
            publisherPins = SettingsAzphaltPublisherPinStore(MapSettings()),
        ),
        store,
    )

    @Test fun anUnsignedPackageIsRefusedUnlessAllowedThenTheSeedPackLoads() = runBlocking<Unit> {
        val store = SettingsAzphaltTextAssetStore(MapSettings())
        assertFailsWith<IllegalArgumentException> { installer(entries(), store).install(byteArrayOf(1)) }
        assertNull(store.version("seed.pack"))
        assertEquals("seed.pack", installer(entries(), store).install(byteArrayOf(1), allowUntrusted = true))
        assertNotNull(BisociationSeedPack.fromInstalled(store.files("seed.pack")))
    }

    @Test fun aDigestMismatchStoresNothing() = runBlocking<Unit> {
        val store = SettingsAzphaltTextAssetStore(MapSettings())
        assertFailsWith<IllegalArgumentException> { installer(entries(tamper = true), store).install(byteArrayOf(1), allowUntrusted = true) }
        assertNull(store.version("seed.pack"))
    }

    @Test fun nonTextAssetsAndOtherKindsAreRefused() = runBlocking<Unit> {
        val store = SettingsAzphaltTextAssetStore(MapSettings())
        assertFailsWith<IllegalArgumentException> { installer(entries(kind = "workflow"), store).install(byteArrayOf(1), allowUntrusted = true) }
        assertFailsWith<IllegalArgumentException> { installer(entries(path = "seed/model.gguf"), store).install(byteArrayOf(1), allowUntrusted = true) }
    }

    private fun skillEntries(declared: String = "notes", extraBlock: String = ""): Map<String, ByteArray> {
        val payload = mapOf("LICENSE" to "MIT", "skills/notes/SKILL.md" to "# Notes", "skills/notes/scripts/run.sh" to "echo hi").mapValues { it.value.encodeToByteArray() }
        val files = payload.entries.joinToString(",") { "\"${it.key}\":\"sha256-${Sha256.hex(it.value)}\"" }
        val manifest = """{"azphalt":"1.0","id":"skill.pack","name":"n","version":"1.0.0","kind":"skill","license":"MIT","compat":">=0.1","files":{$files}$extraBlock,"skill":{"skills":[{"id":"$declared"}]}}"""
        return payload + ("manifest.json" to manifest.encodeToByteArray())
    }

    @Test fun aSkillPackageKeepsOnlyTheTextOfItsDeclaredSkills() = runBlocking<Unit> {
        val store = SettingsAzphaltTextAssetStore(MapSettings())
        installer(skillEntries(), store).install(byteArrayOf(1), allowUntrusted = true)
        assertEquals(mapOf("skills/notes/SKILL.md" to "# Notes"), store.files("skill.pack"))
    }

    @Test fun aSkillPackageThatDeclaresAMissingSkillAnUnsafeIdOrACapabilityIsRefused() = runBlocking<Unit> {
        val store = SettingsAzphaltTextAssetStore(MapSettings())
        listOf(skillEntries(declared = "absent"), skillEntries(declared = "../notes"), skillEntries(extraBlock = ""","capabilities":{"net":[]}""")).forEach { entries ->
            assertFailsWith<IllegalArgumentException> { installer(entries, store).install(byteArrayOf(1), allowUntrusted = true) }
        }
        assertNull(store.version("skill.pack"))
    }

    @Test fun anOlderVersionNeverReplacesANewerOne() = runBlocking<Unit> {
        val store = SettingsAzphaltTextAssetStore(MapSettings())
        installer(entries(version = "0.2.0"), store).install(byteArrayOf(1), allowUntrusted = true)
        assertFailsWith<IllegalArgumentException> { installer(entries(version = "0.1.0"), store).install(byteArrayOf(1), allowUntrusted = true) }
        assertEquals("0.2.0", store.version("seed.pack"))
    }
}
