package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.Sha256
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.persistence.ChunkedStringSettings
import com.russhwolf.settings.Settings
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Identity of one configured specialist, distinct from its role or task. A model-route
 * or role revision changes the identity; neither identity nor past activity confers authority.
 * Hash the serialized role and ordered possible model route, never persist its instructions.
 */
internal fun specialistInstanceId(role: RoleDefinition, uses: List<ModelUse>, namespace: String = "advisory-v1"): String {
    val revision = role.copy(
        capabilitiesRequired = role.capabilitiesRequired.sortedBy { it.name }.toSet(),
        authorities = role.authorities.sortedBy { it.name }.toSet(),
    )
    val route = uses.map { listOf(it.sourceId, it.modelId.orEmpty(), it.billsPerToken.toString()) }
    val roleHash = Sha256.hex(Json.encodeToString(RoleDefinition.serializer(), revision).encodeToByteArray())
    val routeHash = Sha256.hex(Json.encodeToString(
        ListSerializer(ListSerializer(String.serializer())), route).encodeToByteArray())
    return Sha256.hex("$namespace:$roleHash:$routeHash".encodeToByteArray())
}

/** Observed completed calls, never inferred accuracy, agreement or epistemic reliability. */
@Serializable
internal data class SpecialistProfile(
    val id: String,
    val roleId: String,
    val firstSeen: Long,
    val lastSeen: Long,
    val answered: Long = 0,
    val empty: Long = 0,
    val failed: Long = 0,
    val timedOut: Long = 0,
    val managedSessions: Long = 0,
)

/** What happened to one peer note between two specialist instances; observed transport and receiver events only. */
internal enum class RelationshipEvent { Accepted, Rejected, Uncertain, Acknowledged }

/**
 * Durable, directional record of notes sent from one specialist instance to another. Unlike the mailbox receipts it does not expire
 * with the retention window, and like them it counts only what was observed: never agreement, accuracy or trust.
 */
@Serializable
internal data class SpecialistRelationship(
    val from: String,
    val to: String,
    val firstSeen: Long,
    val lastSeen: Long,
    val accepted: Long = 0,
    val rejected: Long = 0,
    val uncertain: Long = 0,
    val acknowledged: Long = 0,
)

@Serializable
private data class ProfileSkillKindRequest(val roleId: String?, val validatorId: String)

/** Skill kind for a task that passed an independent deterministic check: the role plus the check, never a model claim. */
internal fun verifiedSkillKind(roleId: String?, validatorId: String): String =
    askQueenRules("evidence.skillKind", ProfileSkillKindRequest(roleId, validatorId))

@Serializable
private data class ProfileSkillCountRequest(val skills: List<SpecialistSkill>, val specialist: String, val roleId: String)

/** Verified completions of [specialist] under any kind recorded for [roleId]; counts of passed independent checks only. */
internal fun verifiedSkillCount(skills: List<SpecialistSkill>, specialist: String, roleId: String): Long =
    askQueenRules("evidence.skillCount", ProfileSkillCountRequest(skills, specialist, roleId))

/**
 * One observed skill entry: how often an instance finished a kind of task, and how often a result
 * was verified by something other than the instance itself. Counts of observed outcomes only; never accuracy.
 */
@Serializable
internal data class SpecialistSkill(
    val specialist: String,
    val kind: String,
    val firstSeen: Long,
    val lastSeen: Long,
    val completed: Long = 0,
    val verified: Long = 0,
)

/**
 * A Keeper-provisioned named identity. The id derives from the name alone, so editing the role it is
 * currently assigned to never changes it. Provisioning confers no authority.
 */
@Serializable
internal data class ProvisionedIdentity(val id: String, val name: String, val roleId: String, val created: Long, val updated: Long)

/**
 * A Keeper-set limit on one identity. It can only NARROW: the effective tools are what the role and the step already allow, cut down
 * by this (`effectiveAllowedTools`, the same resolution a role's own tool ceiling uses); it can never add a tool. Unset means exactly
 * as before. [noTools] means no tool at all; otherwise a non-empty [tools] keeps only those.
 */
@Serializable
internal data class IdentityRestriction(val id: String, val noTools: Boolean = false, val tools: List<String> = emptyList(), val updated: Long = 0)

/** [allowed] (null = the run's whole toolbox) narrowed by [restriction]; null restriction or an empty one changes nothing. */
internal fun narrowAllowedTools(allowed: List<String>?, restriction: IdentityRestriction?): List<String>? = when {
    restriction == null -> allowed
    restriction.noTools -> emptyList()
    restriction.tools.isEmpty() -> allowed
    else -> com.hereliesaz.geministrator.domain.effectiveAllowedTools(allowed, restriction.tools.distinct())
}

/*
 * What the queen's counting rules (Rust, `aive-queen`, `evidence`) are asked and answer: which record a new one continues
 * (`old`, a position), what its counts become and which others stay behind it (`keep`, positions in order).
 */

@Serializable
private data class ProfileBoundRequest(val profiles: List<SpecialistProfile>, val bindings: Int, val id: String)

@Serializable
private data class ProfileBoundReply(val old: Int?, val managedSessions: Long, val keep: List<Int>, val keepBindings: Int)

@Serializable
private data class ProfileOutcomeRequest(val profiles: List<SpecialistProfile>, val id: String, val roleId: String,
    val outcome: String)

@Serializable
private data class ProfileOutcomeReply(val refused: Boolean, val old: Int?, val answered: Long, val empty: Long,
    val failed: Long, val timedOut: Long, val keep: List<Int>)

@Serializable
private data class ProfileRelationshipRequest(val relationships: List<SpecialistRelationship>, val from: String, val to: String,
    val event: String)

@Serializable
private data class ProfileRelationshipReply(val old: Int?, val accepted: Long, val rejected: Long, val uncertain: Long,
    val acknowledged: Long, val keep: List<Int>)

@Serializable
private data class ProfileSkillRequest(val skills: List<SpecialistSkill>, val specialist: String, val kind: String,
    val verified: Boolean)

@Serializable
private data class ProfileSkillReply(val kind: String, val old: Int?, val completed: Long, val verified: Long,
    val keep: List<Int>)

@Serializable
private data class ProfileProvisionRequest(val ids: List<String>, val id: String)

@Serializable
private data class ProfileProvisionReply(val old: Int?, val keep: List<Int>)

@Serializable
private data class ProfileLimitRequest(val ids: List<String>, val id: String, val noTools: Boolean, val tools: List<String>)

@Serializable
private data class ProfileLimitReply(val set: Boolean, val tools: List<String>, val keep: List<Int>)

/**
 * Local bounded metadata ledger. No prompt, reply, private memory, or permission is stored.
 * Profiles outlive a conversation; current roster validation remains mandatory for each call.
 */
internal class SpecialistProfileStore(settings: Settings, private val now: () -> Long) {
    private val store = ChunkedStringSettings.unbounded(settings)
    private val mutex = Mutex()

    @Serializable
    private data class Binding(val session: String, val specialist: String)

    @Serializable
    private data class Book(
        val profiles: List<SpecialistProfile> = emptyList(),
        val bindings: List<Binding> = emptyList(),
        val relationships: List<SpecialistRelationship> = emptyList(),
        val skills: List<SpecialistSkill> = emptyList(),
        val provisioned: List<ProvisionedIdentity> = emptyList(),
        /** Absent in books written before it existed; reads as none, so older data behaves exactly as before. */
        val restrictions: List<IdentityRestriction> = emptyList(),
    )

    /**
     * Bind a real provider session once. Only hashes and metadata survive restart; an existing
     * binding is never reinterpreted against a later role revision. No authority is conveyed.
     */
    suspend fun bindManaged(session: String, role: RoleDefinition, provider: String): String = mutex.withLock {
        require(session.isNotBlank() && provider.isNotBlank())
        val book = read()
        book.bindings.singleOrNull { it.session == session }?.let { return@withLock it.specialist }
        val id = specialistInstanceId(role, listOf(ModelUse(provider, null, false)), "managed-v1")
        val time = now()
        val counted = askQueenRules<ProfileBoundRequest, ProfileBoundReply>("evidence.managedBound",
            ProfileBoundRequest(book.profiles, book.bindings.size, id))
        val old = counted.old?.let(book.profiles::get) ?: SpecialistProfile(id, role.id.value.take(128), time, time)
        val next = old.copy(lastSeen = time, managedSessions = counted.managedSessions)
        // Everything else in the book is kept: binding a session must never drop skills or provisioned identities.
        store.putString(KEY, Json.encodeToString(Book.serializer(), book.copy(
            profiles = listOf(next) + counted.keep.map(book.profiles::get),
            bindings = listOf(Binding(session, id)) + book.bindings.take(counted.keepBindings),
        )))
        id
    }

    /** Unknown or evicted sessions remain unknown; do not invent historical identities. */
    suspend fun managedIdentity(session: String): String? = mutex.withLock {
        read().bindings.singleOrNull { it.session == session }?.specialist
    }

    private fun read(): Book = store.getStringOrNull(KEY)?.let {
        Json.decodeFromString(Book.serializer(), it)
    } ?: Book()

    suspend fun profiles(): List<SpecialistProfile> = mutex.withLock { read().profiles }

    /** Record only a returned invocation outcome, with saturating counters. */
    suspend fun observe(id: String, roleId: String, outcome: SpecialistCallOutcome) = mutex.withLock {
        require(id.matches(Regex("[a-f0-9]{64}")) && roleId.isNotBlank())
        val book = read()
        val time = now()
        val counted = askQueenRules<ProfileOutcomeRequest, ProfileOutcomeReply>("evidence.callOutcome",
            ProfileOutcomeRequest(book.profiles, id, roleId, outcome.name))
        require(!counted.refused)
        val old = counted.old?.let(book.profiles::get) ?: SpecialistProfile(id, roleId.take(128), time, time)
        val next = old.copy(lastSeen = time, answered = counted.answered, empty = counted.empty, failed = counted.failed,
            timedOut = counted.timedOut)
        store.putString(KEY, Json.encodeToString(Book.serializer(),
            book.copy(profiles = listOf(next) + counted.keep.map(book.profiles::get))))
    }

    suspend fun relationships(): List<SpecialistRelationship> = mutex.withLock { read().relationships }

    /** Count one observed event from [from] to [to]; both must be instance ids, and an instance has no relationship with itself. */
    suspend fun observeRelationship(from: String, to: String, event: RelationshipEvent) = mutex.withLock {
        val identity = Regex("[a-f0-9]{64}")
        require(from.matches(identity) && to.matches(identity) && from != to)
        val book = read()
        val time = now()
        val counted = askQueenRules<ProfileRelationshipRequest, ProfileRelationshipReply>("evidence.relationship",
            ProfileRelationshipRequest(book.relationships, from, to, event.name))
        val old = counted.old?.let(book.relationships::get) ?: SpecialistRelationship(from, to, time, time)
        val next = old.copy(lastSeen = time, accepted = counted.accepted, rejected = counted.rejected,
            uncertain = counted.uncertain, acknowledged = counted.acknowledged)
        store.putString(KEY, Json.encodeToString(Book.serializer(),
            book.copy(relationships = listOf(next) + counted.keep.map(book.relationships::get))))
    }

    suspend fun skills(): List<SpecialistSkill> = mutex.withLock { read().skills }

    /**
     * Count one observed completed task of [kind] by [specialist]; [verified] only when an independent check passed.
     * The kind set per instance is bounded, and the least recently seen entry is dropped first.
     */
    suspend fun observeSkill(specialist: String, kind: String, verified: Boolean = false) = mutex.withLock {
        require(specialist.matches(Regex("[a-f0-9]{64}")) && kind.isNotBlank())
        val book = read()
        val time = now()
        val counted = askQueenRules<ProfileSkillRequest, ProfileSkillReply>("evidence.skill",
            ProfileSkillRequest(book.skills, specialist, kind, verified))
        val old = counted.old?.let(book.skills::get) ?: SpecialistSkill(specialist, counted.kind, time, time)
        val next = old.copy(lastSeen = time, completed = counted.completed, verified = counted.verified)
        store.putString(KEY, Json.encodeToString(Book.serializer(),
            book.copy(skills = listOf(next) + counted.keep.map(book.skills::get))))
    }

    suspend fun provisioned(): List<ProvisionedIdentity> = mutex.withLock { read().provisioned }

    /**
     * Keeper-initiated: create a named identity, or reassign the role of an existing one. The id never changes
     * for a name, so skills and relationships recorded under it survive role edits. No authority is conveyed.
     */
    suspend fun provision(name: String, role: RoleDefinition): ProvisionedIdentity = mutex.withLock {
        val clean = name.trim().take(64)
        require(clean.isNotBlank())
        val book = read()
        val time = now()
        val id = Sha256.hex("provisioned-v1:${clean.lowercase()}".encodeToByteArray())
        val placed = askQueenRules<ProfileProvisionRequest, ProfileProvisionReply>("evidence.provisioned",
            ProfileProvisionRequest(book.provisioned.map { it.id }, id))
        val old = placed.old?.let(book.provisioned::get)
        val next = ProvisionedIdentity(id, old?.name ?: clean, role.id.value.take(128), old?.created ?: time, time)
        store.putString(KEY, Json.encodeToString(Book.serializer(), book.copy(
            provisioned = listOf(next) + placed.keep.map(book.provisioned::get))))
        next
    }

    suspend fun restrictions(): List<IdentityRestriction> = mutex.withLock { read().restrictions }

    suspend fun restriction(id: String): IdentityRestriction? = mutex.withLock { read().restrictions.singleOrNull { it.id == id } }

    /** Keeper-only (the app calls it from Settings). Setting nothing removes the entry. Never grants: see [narrowAllowedTools]. */
    suspend fun restrict(id: String, noTools: Boolean, tools: List<String> = emptyList()) = mutex.withLock {
        require(id.matches(Regex("[a-f0-9]{64}")))
        val book = read()
        val limited = askQueenRules<ProfileLimitRequest, ProfileLimitReply>("evidence.restricted",
            ProfileLimitRequest(book.restrictions.map { it.id }, id, noTools, tools))
        val others = limited.keep.map(book.restrictions::get)
        val next = if (!limited.set) others else listOf(IdentityRestriction(id, noTools, limited.tools, now())) + others
        store.putString(KEY, Json.encodeToString(Book.serializer(), book.copy(restrictions = next)))
    }

    suspend fun clear() = mutex.withLock { store.remove(KEY) }

    private companion object {
        const val KEY = "aive.collective.specialists.v1"
    }
}
