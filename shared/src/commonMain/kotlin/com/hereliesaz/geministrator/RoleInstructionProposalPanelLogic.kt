package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.memory.procedural.RoleInstructionApproval
import com.hereliesaz.geministrator.memory.procedural.RoleInstructionEvidenceKind
import com.hereliesaz.geministrator.memory.procedural.RoleInstructionProposalLedger
import com.hereliesaz.geministrator.memory.procedural.RoleObservation
import com.hereliesaz.geministrator.memory.procedural.RoleObservationKind
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.mind_proposal_approve
import com.hereliesaz.geministrator.resources.mind_proposal_diff
import com.hereliesaz.geministrator.resources.mind_proposal_dismiss
import com.hereliesaz.geministrator.resources.mind_proposal_evidence
import com.hereliesaz.geministrator.resources.mind_proposal_evidence_failure
import com.hereliesaz.geministrator.resources.mind_proposal_evidence_fix
import com.hereliesaz.geministrator.resources.mind_proposal_evidence_keeper
import com.hereliesaz.geministrator.resources.mind_proposal_kind_failures_then_fix
import com.hereliesaz.geministrator.resources.mind_proposal_kind_keeper_correction
import com.hereliesaz.geministrator.resources.mind_proposal_kind_repeated_failure
import com.hereliesaz.geministrator.resources.mind_proposal_stale
import com.hereliesaz.geministrator.resources.mind_proposals_hint
import com.hereliesaz.geministrator.resources.mind_proposals_title
import org.jetbrains.compose.resources.stringResource

/** The app's one queue of proposed role-instruction edits, kept with the other durable UI state. */
internal object RoleInstructionProposalsHost {
    private const val KEY = "procedural.role-instruction-proposals.v1"

    val ledger: RoleInstructionProposalLedger by lazy {
        RoleInstructionProposalLedger(
            load = { DurableUiState.store.getString(KEY) },
            save = { DurableUiState.store.putString(KEY, it) },
        )
    }
}
