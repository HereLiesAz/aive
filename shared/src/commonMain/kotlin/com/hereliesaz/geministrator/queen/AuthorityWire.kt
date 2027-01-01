package com.hereliesaz.geministrator.queen

import kotlinx.serialization.Serializable

/*
 * What an agent queen may change herself (docs/architecture/REWARD_LEARNING.md, "Ruled 2026-12-30"). The set of changes,
 * what is denied, the prompt and the reading of her reply are in Rust (`aive-queen/src/authority.rs`).
 */

@Serializable
internal data class AuthorityRun(
    val live: Boolean,
    val awaitingPlan: Boolean,
    val frozen: Boolean,
    val keeperPaused: Boolean,
    val pausedByQueen: Boolean,
    val untrusted: Boolean,
    /** How many of its steps may run at once. */
    val atOnce: Int = 0,
)

@Serializable
internal data class AuthorityStep(
    val id: String,
    val name: String,
    val status: String,
    val roleId: String?,
    val dependsOn: List<String>,
    val objective: String,
    val acceptance: List<String>,
    val approved: Boolean,
    val requiresAuthority: String?,
)

@Serializable
internal data class AuthorityCreature(
    val id: String,
    val name: String,
    val enabled: Boolean,
    val agent: Boolean,
    val source: String?,
    val capabilities: List<String>,
    val authorities: List<String>,
    val tools: List<String>,
    val surfaces: List<String>,
    val instructions: String,
    /** Echo and trophic reserve in hundredths; null where the creature holds none or they are not known. */
    val echo: Int? = null,
    val reserve: Int? = null,
)

@Serializable
internal data class AuthoritySituation(
    val objective: String,
    val run: AuthorityRun,
    val steps: List<AuthorityStep>,
    val creatures: List<AuthorityCreature>,
    val sources: List<String>,
    val values: Map<String, Int>,
)

/** One change she may make; a field that does not belong to [op] is empty. */
@Serializable
internal data class QueenChange(
    val op: String,
    val step: String? = null,
    val creature: String? = null,
    val role: String? = null,
    val name: String? = null,
    val description: String? = null,
    val objective: String? = null,
    val acceptance: List<String>? = null,
    val instructions: String? = null,
    val after: List<String> = emptyList(),
    val then: List<String> = emptyList(),
    val source: String? = null,
    val parent: String? = null,
    val value: String? = null,
    val number: Int? = null,
    val was: Int? = null,
    val gate: Boolean = false,
    val why: String = "",
)

@Serializable
internal enum class QueenRefusalReason { Scoring, Approvals, Permissions, Tools, Spend, Rule, Outside, NotPossible, Unknown }

@Serializable
internal data class QueenRefusal(
    val op: String,
    val target: String,
    val reason: QueenRefusalReason,
    val why: String = "",
)

@Serializable
internal data class AuthorityVerdict(
    val readable: Boolean,
    val accepted: List<QueenChange>,
    val refused: List<QueenRefusal>,
)

@Serializable
private data class AuthorityReviewAsk(val situation: AuthoritySituation, val reply: String)

@Serializable
private data class AuthorityCheckAsk(val situation: AuthoritySituation, val changes: List<QueenChange>)

/** Changes a rule chose, against the same deny list as her words. */
internal fun authorityCheck(situation: AuthoritySituation, changes: List<QueenChange>): AuthorityVerdict =
    askQueenRules("authority.check", AuthorityCheckAsk(situation, changes))

internal fun authorityPrompt(situation: AuthoritySituation): String = askQueenRules("authority.prompt", situation)

/** Her reply as the changes that are hers to make and those that are not. */
internal fun authorityReview(situation: AuthoritySituation, reply: String): AuthorityVerdict =
    askQueenRules("authority.review", AuthorityReviewAsk(situation, reply))

/** Every change of a fixed shape that would be accepted as things stand: what a queen that chooses by rule picks from. */
internal fun authorityOptions(situation: AuthoritySituation): List<QueenChange> =
    askQueenRules("authority.options", situation)
