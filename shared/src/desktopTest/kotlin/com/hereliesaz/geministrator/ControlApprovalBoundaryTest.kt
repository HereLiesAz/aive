package com.hereliesaz.geministrator

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A tripwire for THREAT_MODEL, Control API: nothing under `control/` may call anything that
 * decides an approval gate, lifts a spend stop, or reads a key store. The behavioural proof is in
 * RuntimeControlHostTest; this keeps a later edit from quietly adding such a call.
 */
class ControlApprovalBoundaryTest {
    /**
     * The one deliberate exception, decided by the owner: the keeper desk (`aive desk`, docs/MCP.md "A desk for the headless engine"). Its routes
     * are dispatched through `host.deskBridge.<member>(...)` in ControlApi.kt, behind a second credential that no MCP tool holds, and the interface
     * is `DeskBridge`. Only lines of ControlApi.kt that go through `deskBridge.` are exempt; every other line of every control source is still held
     * to the rules below, and [theDeskDoorIsOnlyReachableWithItsOwnCredential] pins the exemption in place.
     */
    private fun withoutTheDeskDispatch(file: File, lines: List<String>): List<String> =
        if (file.name == "ControlApi.kt") lines.filterNot { it.contains("deskBridge.") } else lines

    private val forbidden = listOf(
        "approveTask", "ApprovalGateCoordinator", "WorkflowApprovalService", "liftSpendStop", "liftSpendPause",
        "ProgressiveDelegation", "recordPlanRejection", "PlanRejectionService", "\\.approve\\(", "\\.reject\\(", "\\.applying\\(",
        "ApprovalDecisionIntent", "CredentialStore", "SecretStore", "approveDelegatedGates",
    ).map { Regex(it) }

    @Test
    fun noControlSourceCanDecideAGateOrReadAKey() {
        val dir = File("src/commonMain/kotlin/com/hereliesaz/geministrator/control")
        val files = dir.walkTopDown().filter { it.extension == "kt" }.toList()
        assertTrue(files.size >= 5, "control sources not found under ${dir.absolutePath}")
        for (file in files) {
            val code = withoutTheDeskDispatch(file, file.readLines()).filterNot { line ->
                val t = line.trim()
                t.startsWith("*") || t.startsWith("//") || t.startsWith("/*")
            }
            for (pattern in forbidden) {
                // The one owner-gated call (THREAT_MODEL invariant 8): RuntimeControlHost.approveCreature approves, never rejects.
                val allowed = file.name == "RuntimeControlHost.kt" && pattern.pattern == "approveTask"
                val hit = code.filter { pattern.containsMatchIn(it) }.let { if (allowed) it.drop(1) else it }.firstOrNull()
                assertTrue(hit == null, "${file.name} uses ${pattern.pattern}: $hit")
            }
        }
    }

    @Test
    fun theHostInterfaceHasNoMemberThatDecidesAnApprovalButTheOneOwnerGatedApprove() {
        val verbs = Regex("approve|reject|resolve|decide|release|lift|grant|allow", RegexOption.IGNORE_CASE)
        // Since #1006 a plan may be approved over the control API, but only through one member, and only when the owner has
        // allowed it (AIVE_ALLOW_REMOTE_APPROVAL): approveCreature, gated by remoteApprovalOn. Nothing else decides.
        val allowed = setOf("listApprovals", "approveCreature", "getRemoteApprovalAllowed")
        // The compiler adds synthetic accessors and default-method bridges (access$x$jd, x$suspendImpl): same member, not a new one.
        val names = com.hereliesaz.geministrator.control.ControlHost::class.java.methods
            .map { it.name.removePrefix("access$").substringBefore('$') }
            .toSet()
        assertTrue(names.none { verbs.containsMatchIn(it) && it !in allowed }, "ControlHost members: $names")
        assertTrue("approveCreature" in names, "the one owner-gated approve is gone: $names")
    }

    /**
     * The two-way tie-in (docs/MCP.md): hosts file requests, the person answers them on the Host desk. Nothing under `control/` may refer to the
     * answering side (`HostDesk`, the inbox's `answer`, the board's `activate`, `revoke` or `turnAway`), and the host-facing interface may have no member
     * that answers, activates, removes or declines.
     */
    @Test
    fun theTieInHasNoWayToAnswerARequestFromTheControlApi() {
        val answering = listOf("HostDesk", "\\.answer\\(", "\\.activate\\(", "\\.revoke\\(", "\\.turnAway\\(", "HostRequestInbox", "ExternalSessionBoard").map { Regex(it) }
        val dir = File("src/commonMain/kotlin/com/hereliesaz/geministrator/control")
        for (file in dir.walkTopDown().filter { it.extension == "kt" }) {
            val code = withoutTheDeskDispatch(file, file.readLines()).filterNot { val t = it.trim(); t.startsWith("*") || t.startsWith("//") || t.startsWith("/*") }
            for (pattern in answering) {
                val hit = code.firstOrNull { pattern.containsMatchIn(it) }
                assertTrue(hit == null, "${file.name} refers to the answering side (${pattern.pattern}): $hit")
            }
        }
        val verbs = Regex("approve|reject|resolve|decide|release|lift|grant|allow|answer|activate|revoke|remove|decline|turnAway", RegexOption.IGNORE_CASE)
        val names = com.hereliesaz.geministrator.control.HostBridge::class.java.methods.map { it.name.removePrefix("access$").substringBefore('$') }.toSet()
        assertTrue(names.any { it == "sessionJoin" }, "the host interface was not found: $names")
        assertTrue(names.none { verbs.containsMatchIn(it) }, "HostBridge members: $names")
    }

    /** The exemption above is only as wide as it says: the desk is reached through its own credential check, and the bridge has no tool for it. */
    @Test
    fun theDeskDoorIsOnlyReachableWithItsOwnCredential() {
        val api = File("src/commonMain/kotlin/com/hereliesaz/geministrator/control/ControlApi.kt").readText()
        assertTrue("if (route.name.startsWith(\"desk_\")) checkDesk(headers)" in api, "every desk route checks the desk credential before it dispatches")
        val desk = api.lines().filter { it.contains("deskBridge.") }
        assertTrue(desk.isNotEmpty() && desk.all { Regex("\"desk_[a-z_]+\" ->").containsMatchIn(it) || it.trim().startsWith("host.deskBridge.") }, "deskBridge is only called from desk_ branches: $desk")
        val tools = File("../mcpBridge/src/main/kotlin/com/hereliesaz/geministrator/mcpbridge/Tools.kt").readText()
        assertTrue("/desk" !in tools, "the bridge has no tool for a desk route")
        assertTrue("if (route.name.startsWith(\"keeper_\")) checkDesk(headers)" in api, "every keeper route checks the same credential")
        val keeper = api.lines().filter { it.contains("keeperBridge.") }
        assertTrue(keeper.isNotEmpty() && keeper.all { "\"keeper_" in it || it.trim().startsWith("host.keeperBridge.") }, "keeperBridge is only called from keeper_ branches: $keeper")
        assertTrue("/keeper" !in tools, "the bridge has no tool for a keeper route")
        val verbs = Regex("approve|reject|resolve|decide|release|lift|grant|allow|answer|activate|revoke|remove|decline|turnAway", RegexOption.IGNORE_CASE)
        // approveCreature, listApprovals and removeCreature are the named exceptions: the first two are the approvals surface itself, and removeCreature edits a hive's authoring (like deleteHive), it decides nothing.
        val hostMembers = com.hereliesaz.geministrator.control.ControlHost::class.java.methods.map { it.name.removePrefix("access$").substringBefore('$') }.toSet()
        assertTrue("getDeskBridge" in hostMembers && hostMembers.none { it != "approveCreature" && it != "listApprovals" && it != "removeCreature" && verbs.containsMatchIn(it) }, "ControlHost members: $hostMembers")
    }
}
