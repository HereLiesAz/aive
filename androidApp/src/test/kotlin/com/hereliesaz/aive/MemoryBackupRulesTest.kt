package com.hereliesaz.aive

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Android's own backup (and device transfer) must carry the agent-memory databases and must not carry a key.
 *
 * Memory is kept by leaving the "database" domain (aive-memory*.db, aive-procedure-*.db) and the default preferences file (the bank list,
 * the memory settings) out of every exclude, and by having no include at all: one include would limit the backup to what it names.
 * The key files are the preferences files the credential stores write; the list below is written out by hand from those stores
 * (AndroidProviderCredentialStore, AndroidRepositoryCredentialStore, AndroidCliSignInStore, AndroidDistributedComputeCredentialStore,
 * AndroidMcpCredentialStore, RemoteRelayStore), not read back from the rules.
 */
class MemoryBackupRulesTest {
    private val keyFiles = listOf(
        "aive.credentials.xml",
        "aive.repository.credentials.xml",
        "aive.cli.signin.xml",
        "aive.distributed-compute.credentials.xml",
        "aive.remote-relay.credentials.xml",
        "aive.relay-owner.credentials.xml",
        "aive.a2a-server.credentials.xml",
        "aive.mcp.credentials.xml",
        "aive.remote-relay.settings.xml",
    )

    private val exclude = Regex("""<exclude\s+domain="([^"]+)"\s+path="([^"]+)"""")

    /** The rule text with its comments removed, so a path named in a comment is not taken for a rule. */
    private fun rules(name: String): String =
        File("src/main/res/xml/$name").readText().replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")

    private fun excludesOf(text: String): List<Pair<String, String>> =
        exclude.findAll(text).map { it.groupValues[1] to it.groupValues[2] }.toList()

    /** Each scope of the rules, by name: the three places Android reads a backup scope from. */
    private fun scopes(): Map<String, String> {
        val extraction = rules("data_extraction_rules.xml")
        fun between(tag: String) = extraction.substringAfter("<$tag>").substringBefore("</$tag>")
        return mapOf(
            "cloud-backup" to between("cloud-backup"),
            "device-transfer" to between("device-transfer"),
            "full-backup-content" to rules("backup_rules.xml"),
        )
    }

    @Test
    fun everyScopeIsFound() {
        assertEquals(setOf("cloud-backup", "device-transfer", "full-backup-content"), scopes().keys)
        scopes().forEach { (name, text) -> assertTrue(excludesOf(text).isNotEmpty(), "no excludes found in $name") }
    }

    @Test
    fun everyKeyFileIsExcludedFromEveryScope() {
        scopes().forEach { (name, text) ->
            val excluded = excludesOf(text).filter { it.first == "sharedpref" }.map { it.second }.toSet()
            keyFiles.forEach { file -> assertTrue(file in excluded, "$file is not excluded from $name") }
        }
    }

    @Test
    fun theMemoryDatabasesAreNotExcludedFromAnyScope() {
        scopes().forEach { (name, text) ->
            val databases = excludesOf(text).filter { it.first == "database" }
            assertEquals(emptyList<Pair<String, String>>(), databases, "a database is excluded from $name")
        }
    }

    @Test
    fun theDefaultPreferencesFileHoldingTheBankListIsNotExcluded() {
        // The default preferences file is named after the package: com.hereliesaz.aive_preferences.xml. No exclude may name it, or any
        // sharedpref path that is not one of the files this project writes on purpose.
        val knownExcluded = keyFiles + listOf("aive_azphalt_models.xml", "aive_remembered_text.xml", "aive_private_settings.xml", "aive_ui_state.xml")
        scopes().forEach { (name, text) ->
            val prefs = excludesOf(text).filter { it.first == "sharedpref" }.map { it.second }
            assertEquals(emptyList<String>(), prefs - knownExcluded.toSet(), "an unexpected preferences file is excluded from $name")
            assertFalse(prefs.any { it.endsWith("_preferences.xml") }, "the default preferences file is excluded from $name")
        }
    }

    @Test
    fun noScopeUsesAnIncludeBecauseThatWouldDropEverythingElse() {
        scopes().forEach { (name, text) -> assertFalse("<include" in text, "$name has an include") }
    }

    @Test
    fun onlyTheDownloadedModelFoldersAreExcludedAsFiles() {
        // files/aive/memory holds the downloaded memory clerk models (AndroidMemoryLayerRuntime), not memory.
        scopes().forEach { (name, text) ->
            val files = excludesOf(text).filter { it.first == "file" }.map { it.second }.toSet()
            assertEquals(setOf("aive/memory", "aive/orchestration-specialists", "azphalt/models"), files, "files excluded from $name")
        }
    }
}
