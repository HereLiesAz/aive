package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.workflow.improvement.ImprovementProposal
import com.hereliesaz.geministrator.workflow.improvement.ImprovementSource
import com.hereliesaz.geministrator.workflow.improvement.ProposalStatus

/*
 * The queen's suggestions, for a surface of the keeper's own that is outside this module: the terminal of a headless engine it started.
 * Deciding one is the keeper's act; no remote interface may call [decideQueenSuggestion].
 */

/** Her suggestions that wait for the keeper. */
suspend fun ApplicationRuntime.openQueenSuggestions(): List<ImprovementProposal> =
    keptProposals().filter { it.source == ImprovementSource.Queen && it.status == ProposalStatus.Proposed }

/** The keeper's yes or no to one of them. False when nothing changed: it was decided already or no longer stands. */
suspend fun ApplicationRuntime.decideQueenSuggestion(proposalId: String, accept: Boolean): Boolean =
    if (accept) {
        acceptQueenSuggestion(proposalId) == ApplicationRuntime.QueenAccept.Applied
    } else {
        dismissQueenSuggestion(proposalId)
    }
