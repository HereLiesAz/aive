package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.resources.specialists_role_pick
import com.hereliesaz.geministrator.resources.specialists_not_added
import com.hereliesaz.geministrator.resources.confirm_forget_claim
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.queen.DeclaredBasis
import com.hereliesaz.geministrator.queen.EvidenceBook
import com.hereliesaz.geministrator.queen.ProvisionedIdentity
import com.hereliesaz.geministrator.queen.IdentityRestriction
import com.hereliesaz.geministrator.queen.SpecialistProfile
import com.hereliesaz.geministrator.queen.SpecialistRelationship
import com.hereliesaz.geministrator.queen.SpecialistSkill
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.agentclaims_basis_inference
import com.hereliesaz.geministrator.resources.agentclaims_basis_observation
import com.hereliesaz.geministrator.resources.agentclaims_basis_opinion
import com.hereliesaz.geministrator.resources.agentclaims_forget
import com.hereliesaz.geministrator.resources.agentclaims_lead
import com.hereliesaz.geministrator.resources.agentclaims_links
import com.hereliesaz.geministrator.resources.agentclaims_none
import com.hereliesaz.geministrator.resources.agentclaims_refs
import com.hereliesaz.geministrator.resources.agentclaims_row
import com.hereliesaz.geministrator.resources.agentclaims_title
import com.hereliesaz.geministrator.resources.specialists_lead
import com.hereliesaz.geministrator.resources.specialists_limit
import com.hereliesaz.geministrator.resources.specialists_limited
import com.hereliesaz.geministrator.resources.specialists_tool_allowed
import com.hereliesaz.geministrator.resources.specialists_tool_removed
import com.hereliesaz.geministrator.resources.specialists_unlimit
import com.hereliesaz.geministrator.resources.specialists_name_hint
import com.hereliesaz.geministrator.resources.specialists_none
import com.hereliesaz.geministrator.resources.specialists_provision
import com.hereliesaz.geministrator.resources.specialists_reliability
import com.hereliesaz.geministrator.resources.specialists_reliability_row
import com.hereliesaz.geministrator.resources.specialists_role_hint
import com.hereliesaz.geministrator.resources.specialists_row
import com.hereliesaz.geministrator.resources.specialists_skill
import com.hereliesaz.geministrator.resources.specialists_title
import com.hereliesaz.geministrator.workflow.improvement.WorkerReliability
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/*
 * Settings > Memory > Agents' notes: claims the agents sent one another. Evolve > Specialists: the specialists behind them (docs/roadmap.md, shared working memory
 * and evidence ledger). Read-only except forgetting a claim and giving a specialist a name. Labels are the sender's own, never a verdict.
 */

/** Where the claims panel reads and erases; null where no workflow runtime is at hand. */
internal class AgentClaimActions(val book: suspend () -> EvidenceBook, val forget: suspend (String) -> Unit)

/** Where the specialists panel reads; [provision] returns false when the name is empty or the role is unknown. */
internal class SpecialistActions(
    val profiles: suspend () -> List<SpecialistProfile>, val provisioned: suspend () -> List<ProvisionedIdentity>,
    val relationships: suspend () -> List<SpecialistRelationship>, val skills: suspend () -> List<SpecialistSkill>,
    val provision: suspend (name: String, roleId: String) -> Boolean,
    /** The Keeper's limits (an identity listed here has no tools); empty where none is wired. */
    val restrictions: suspend () -> List<IdentityRestriction> = { emptyList() },
    /** Limit one identity to no tools, or lift it. Null function where none is wired. */
    val restrict: (suspend (id: String, noTools: Boolean) -> Unit)? = null,
    /** The tools a role names (what the picker offers), and keeping only the checked ones of it for an identity. Null where not wired. */
    val roleTools: (suspend (roleId: String) -> List<String>)? = null,
    val restrictTools: (suspend (id: String, roleId: String, checked: Set<String>) -> Unit)? = null,
    /** The roles one can be provisioned as, id to the name the keeper reads; where there are none to pick from, the id is typed. */
    val roles: suspend () -> List<Pair<String, String>> = { emptyList() },
    /** How each creature's closed results stand, the most reliable first; one with too few is left out. */
    val reliability: suspend () -> List<WorkerReliability> = { emptyList() },
)

private fun basisLabel(basis: DeclaredBasis): StringResource = when (basis) {
    DeclaredBasis.Observation -> Res.string.agentclaims_basis_observation
    DeclaredBasis.Inference -> Res.string.agentclaims_basis_inference
    DeclaredBasis.Opinion -> Res.string.agentclaims_basis_opinion
}

@Composable
internal fun AgentClaimsPanel(claims: AgentClaimActions) {
    var book by remember { mutableStateOf<EvidenceBook?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(reload) { book = runCatchingCancellable { claims.book() }.getOrDefault(EvidenceBook()) }
    val rows = book?.let { peerClaimRows(it) }.orEmpty()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(Res.string.agentclaims_lead), style = deviceDim)
        if (book != null && rows.isEmpty()) Text(stringResource(Res.string.agentclaims_none), style = deviceDim)
        rows.forEach { row ->
            SectionItem {
            Text(stringResource(Res.string.agentclaims_row, row.sender, stringResource(basisLabel(row.basis))), style = deviceDim)
            Text(row.text, style = deviceDim, maxLines = 4)
            if (row.refs.isNotEmpty()) Text(stringResource(Res.string.agentclaims_refs, row.refs.joinToString(", ")), style = deviceDim)
            if (row.supportedBy.isNotEmpty() || row.contradictedBy.isNotEmpty()) Text(
                stringResource(Res.string.agentclaims_links, row.supportedBy.size, row.contradictedBy.size), style = deviceDim)
            ConfirmAction(stringResource(Res.string.agentclaims_forget), stringResource(Res.string.confirm_forget_claim), "agent-claim-forget-${row.id}") {
                scope.launch { runCatchingCancellable { claims.forget(row.id) }; reload++ }
            }
            }
        }
    }
}

@Composable
internal fun SpecialistsPanel(specialists: SpecialistActions) {
    var rows by remember { mutableStateOf<List<SpecialistRow>?>(null) }
    var limits by remember { mutableStateOf<Set<String>>(emptySet()) }
    var restrictions by remember { mutableStateOf<List<IdentityRestriction>>(emptyList()) }
    var roleTools by remember { mutableStateOf<Map<String, List<String>>>(emptyMap()) }
    var reload by remember { mutableIntStateOf(0) }
    var name by remember { mutableStateOf("") }
    var role by remember { mutableStateOf("") }
    var roles by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var refused by remember { mutableStateOf(false) }
    var reliability by remember { mutableStateOf<List<WorkerReliability>>(emptyList()) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(reload) {
        reliability = runCatchingCancellable { specialists.reliability() }.getOrDefault(emptyList())
        rows = runCatchingCancellable {
            specialistRows(specialists.profiles(), specialists.provisioned(), specialists.relationships(), specialists.skills())
        }.getOrDefault(emptyList())
        roles = runCatchingCancellable { specialists.roles() }.getOrDefault(emptyList())
        restrictions = runCatchingCancellable { specialists.restrictions() }.getOrDefault(emptyList())
        limits = restrictions.filter { it.noTools }.map { it.id }.toSet()
        roleTools = specialists.roleTools?.let { load ->
            rows.orEmpty().map { it.roleId }.distinct().associateWith { runCatchingCancellable { load(it) }.getOrDefault(emptyList()) }
        }.orEmpty()
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(Res.string.specialists_lead), style = deviceDim)
        if (rows != null && rows.orEmpty().isEmpty()) Text(stringResource(Res.string.specialists_none), style = deviceDim)
        rows.orEmpty().forEach { row ->
            SectionItem {
            Text(stringResource(Res.string.specialists_row, specialistLabel(row), roles.firstOrNull { it.first == row.roleId }?.second ?: row.roleId, row.answered, row.failed,
                row.notesSent, row.notesReceived), style = deviceDim)
            row.skills.forEach { Text(stringResource(Res.string.specialists_skill, it.kind, it.completed, it.verified), style = deviceDim) }
            specialists.restrict?.let { restrict ->
                val limited = row.id in limits
                if (limited) Text(stringResource(Res.string.specialists_limited), style = deviceDim)
                HudAction(stringResource(if (limited) Res.string.specialists_unlimit else Res.string.specialists_limit), {
                    scope.launch { runCatchingCancellable { restrict(row.id, !limited) }; reload++ }
                }, tag = "specialist-limit-${row.id.take(8)}")
            }
            // Pick tool by tool, from the role's own list only; what is left unchecked becomes this identity's limit.
            val offered = roleTools[row.roleId].orEmpty()
            val pick = specialists.restrictTools
            if (pick != null && offered.isNotEmpty()) {
                val choices = toolChoices(offered, restrictions.firstOrNull { it.id == row.id })
                choices.forEach { choice ->
                    val toolWords = stringResource(if (choice.allowed) Res.string.specialists_tool_allowed else Res.string.specialists_tool_removed, choice.tool)
                    ChoiceItem(choice.allowed, {
                        val checked = choices.filter { it.allowed != (it.tool == choice.tool) }.map { it.tool }.toSet()
                        scope.launch { runCatchingCancellable { pick(row.id, row.roleId, checked) }; reload++ }
                    }, toolWords, tag = "specialist-tool-${row.id.take(8)}-${choice.tool}", role = androidx.compose.ui.semantics.Role.Checkbox) {
                        Text(toolWords, style = deviceDim)
                    }
                }
            }
            }
        }
        if (reliability.isNotEmpty()) {
            HudCaption(stringResource(Res.string.specialists_reliability))
            reliability.forEach { row ->
                SectionItem {
                    Text(stringResource(Res.string.specialists_reliability_row, roles.firstOrNull { it.first == row.roleId }?.second ?: row.roleId.orEmpty(),
                        row.providerId.orEmpty(), row.held, row.results, row.retries), style = deviceDim)
                }
            }
        }
        HudField(name, { name = it; refused = false }, stringResource(Res.string.specialists_name_hint), stringResource(Res.string.specialists_name_hint))
        if (roles.isEmpty()) HudField(role, { role = it; refused = false }, stringResource(Res.string.specialists_role_hint), stringResource(Res.string.specialists_role_hint))
        else {
            HudCaption(stringResource(Res.string.specialists_role_pick))
            roles.forEach { (id, words) -> ChoiceRow(words, role == id, { role = id; refused = false }, tag = "specialist-role-$id") }
        }
        HudAction(stringResource(Res.string.specialists_provision), {
            scope.launch {
                refused = !runCatchingCancellable { specialists.provision(name, role.trim()) }.getOrDefault(false)
                if (!refused) { name = ""; role = "" }
                reload++
            }
        }, enabled = name.isNotBlank() && role.isNotBlank(), tag = "specialist-provision")
        if (refused) Text(stringResource(Res.string.specialists_not_added), style = deviceDim)
    }
}
