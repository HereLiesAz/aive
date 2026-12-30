package com.hereliesaz.geministrator

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The owner renamed five words in everything the person reads: Timeline -> Story, Provider -> Source,
 * Inbox -> Messages, Hall Monitor -> Nanny, Drifter -> Orphan, the Build view of a swarm -> Edit, and workflow -> swarm (a swarm is the saved workflow, a hive is the goal; docs/Vocabulary.md).
 * The rulings of the decisions page add: the creature meter is Integrity (never HP or Mood), a creature does a step (never a job), a project is a neighborhood,
 * trusted steps are Trust (not Delegations), the local queen is "Queen on this device", the app's own notes are "Good to know" (not Keeper note), the Stable is the Nursery, the Roster is Breeds,
 * the Azphalt Store is the Shop. The person using the app is "you" (D-new, 2026-12-12, never "keeper"; "keeper" is a code name only). A project is a neighborhood; MCP servers keep their engineering name. This scans the user-visible
 * string resources (every `values*` folder of the shared module and of the Android app) for the old words, like
 * [PlaceNamesInStringsTest]. Code identifiers, resource keys, persisted keys and protocol terms are not user text
 * and are not scanned: only the text between `<string ...>` and `</string>` is.
 */
class VocabularyInStringsTest {
    private val retired = Regex("""\b(timelines?|providers?|inbox(es)?|hall[ -]monitors?|drifters?|build|workflows?|hp|mood|stable|roster|azphalt store|jobs?|projects?|delegations?|local planner|keeper note|keepers?)\b""", RegexOption.IGNORE_CASE)

    /**
     * Resource name -> why the old word legitimately stays in that string. Add an entry only for a word that names
     * something else (an external product's own term, a protocol field the person must type, a place's own name), and say why.
     */
    private val allowed: Map<String, String> = mapOf(
        "queen_say_suggest_raise_allowance" to "names the Keeper's room, a place whose name the owner has not yet changed (docs/Keepers-Room.md, PlacePointersLinkedTest)",
        "repo_service_github_id_description" to "names GitHub's own token scope, `workflow`, which the person must tick when they make the token",
        "queen_say_suggest_nanny_template" to "names the Keeper's room, a place whose name the owner has not yet changed (docs/Keepers-Room.md, PlacePointersLinkedTest)",
        "bench_workflow" to "names a GitHub Actions workflow file, GitHub's own term",
        "entire_clone_hint" to "shows the shape of an Entire address, /et/project/repo, which is Entire's own",
        "entire_clone_shape" to "shows the shape of an Entire address, /et/project/repo, which is Entire's own",
    )

    private val stringElement = Regex("""<string\s+name="([^"]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)

    private fun resourceFiles(): List<File> {
        val roots = buildList {
            add(File("src/commonMain/composeResources"))
            File("../androidApp/src").listFiles()?.forEach { add(File(it, "res")) }
        }
        return roots.filter { it.isDirectory }.flatMap { root ->
            root.walkTopDown().filter { it.isFile && it.extension == "xml" && it.parentFile.name.startsWith("values") }.toList()
        }
    }

    @Test
    fun noUserStringUsesAWordTheOwnerRetired() {
        val files = resourceFiles()
        assertTrue(files.any { it.name == "strings.xml" }, "resources not found from ${File(".").absolutePath}")
        val hits = files.flatMap { file ->
            stringElement.findAll(file.readText()).mapNotNull { m ->
                val key = m.groupValues[1]
                val text = m.groupValues[2]
                if (key in allowed) null
                else retired.find(text)?.let { "${file.name}: $key: '${it.value}' in ${text.trim().take(80)}" }
            }.toList()
        }
        assertEquals(emptyList<String>(), hits)
    }

    @Test
    fun theAllowlistHoldsNothingStale() {
        val live = resourceFiles().flatMap { file ->
            stringElement.findAll(file.readText()).filter { retired.containsMatchIn(it.groupValues[2]) }.map { it.groupValues[1] }.toList()
        }.toSet()
        assertEquals(emptySet<String>(), allowed.keys - live, "allowlisted strings that no longer contain a retired word")
    }

    /**
     * D3 (the keeper's ruling): the noun for one execution of a swarm is "swarm", never "run". "Run" stays only as a verb
     * (execute, operate), in a typed bot command, and as the label of an action. Resource name -> why "run" legitimately
     * stays in that string. A string that names one execution must say swarm instead.
     */
    private val runNoun = Regex("""\bruns?\b""", RegexOption.IGNORE_CASE)

    private val runAllowed: Map<String, String> = buildMap {
        for (key in listOf(
            "mcp_servers_lead",
            "mcp_server_command_note",
            "plan_size_reason_parallel",
            "queen_say_wait_escalation",
            "queen_say_watch_budget",
            "queen_say_nanny_froze",
            "queen_say_research_consulted",
            "queen_say_research_skipped",
            "gemini_bridge_disclosure_body",
            "more_a_model_you_run_or_reach_oll",
            "delegation_ask_text",
            "queen_say_hive_rested",
            "catalog_cli_description",
            "catalog_local_model_description",
            "more_cli_allow_config_detail",
            "more_cli_no_phone_way",
            "hive_edit_outcome_wait",
            "catalog_cloudflare_id_description",
            "platform_limit_local_agents_store",
            "hive_edit_several_lead",
            "hive_edit_runs_hive",
            "agents_find_runs_at",
            "agents_suggested_lead",
            "agents_suggested_run_by",
            "store_menu_device",
            "store_device_none",
            "plugin_approve",
        )) put(key, "verb: something runs on a host or model, or a person runs it (execute, operate), not one execution")
        for (key in listOf(
            "lineage_rerun_from_here",
            "lineage_rerun_start",
            "lineage_rerun_start_following",
            "settings_store_run_on_device",
            "settings_store_could_not_run",
            "card_rerun",
            "schedules_run_now",
            "hive_edit_ready_tests",
        )) put(key, "the verb on an action (Run it, Run a cycle now, Run again, Run tests, Run a review, Run on this device)")
    }

    @Test
    fun noUserStringUsesRunAsTheNounForOneExecution() {
        val hits = resourceFiles().flatMap { file ->
            stringElement.findAll(file.readText()).mapNotNull { m ->
                val key = m.groupValues[1]
                val text = m.groupValues[2]
                if (key in runAllowed) null
                else runNoun.find(text)?.let { "${file.name}: $key: '${it.value}' in ${text.trim().take(80)}" }
            }.toList()
        }
        assertEquals(emptyList<String>(), hits)
    }

    @Test
    fun theRunAllowlistHoldsNothingStale() {
        val live = resourceFiles().flatMap { file ->
            stringElement.findAll(file.readText()).filter { runNoun.containsMatchIn(it.groupValues[2]) }.map { it.groupValues[1] }.toList()
        }.toSet()
        assertEquals(emptySet<String>(), runAllowed.keys - live, "allowlisted strings that no longer contain run")
    }
}
