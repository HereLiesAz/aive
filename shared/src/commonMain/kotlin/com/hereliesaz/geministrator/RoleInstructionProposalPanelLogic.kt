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
import org.jetbrains.compose.resources.stringResource

/** The app's one queue of proposed role-instruction edits, kept with the other durable UI state. */
internal object RoleInstructionProposalsHost {
    private const val KEY = "procedural.role-instruction-proposals.v1"

    val ledger: RoleInstructionProposalLedger by lazy {
        RoleInstructionProposalLedger(
            load = { DurableUiState.store.getString(KEY) },
            save = { DurableUiState.store.putString(KEY, it) },
        ).also { if (it.unreadable) appLog("Improvement", "The stored role-instruction proposals could not be read. They are left as they are and nothing new is proposed.") }
    }
}
