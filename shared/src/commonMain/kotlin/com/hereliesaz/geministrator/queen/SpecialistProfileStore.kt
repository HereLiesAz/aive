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

/** Skill kind for a task that passed an independent deterministic check: the role plus the check, never a model claim. */
internal fun verifiedSkillKind(roleId: String?, validatorId: String): String =
    "${roleId?.takeIf { it.isNotBlank() } ?: "unassigned"}:$validatorId".take(64)

/** Verified completions of [specialist] under any kind recorded for [roleId]; counts of passed independent checks only. */
internal fun verifiedSkillCount(skills: List<SpecialistSkill>, specialist: String, roleId: String): Long =
    skills.filter { it.specialist == specialist && it.kind.startsWith("$roleId:") }
        .fold(0L) { total, skill -> if (Long.MAX_VALUE - total < skill.verified) Long.MAX_VALUE else total + skill.verified }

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
        val old = book.profiles.singleOrNull { it.id == id } ?: SpecialistProfile(id, role.id.value.take(128), time, time)
        val next = old.copy(lastSeen = time, managedSessions = if (old.managedSessions == Long.MAX_VALUE)
            Long.MAX_VALUE else old.managedSessions + 1)
        // Everything else in the book is kept: binding a session must never drop skills or provisioned identities.
        store.putString(KEY, Json.encodeToString(Book.serializer(), book.copy(
            profiles = (listOf(next) + book.profiles.filterNot { it.id == id }).take(LIMIT),
            bindings = (listOf(Binding(session, id)) + book.bindings).take(BINDING_LIMIT),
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
        val old = book.profiles.singleOrNull { it.id == id }
            ?: SpecialistProfile(id, roleId.take(128), time, time)
        require(old.roleId == roleId.take(128))
        fun inc(value: Long) = if (value == Long.MAX_VALUE) value else value + 1
        val next = old.copy(
            lastSeen = time,
            answered = if (outcome == SpecialistCallOutcome.Answered) inc(old.answered) else old.answered,
            empty = if (outcome == SpecialistCallOutcome.Empty) inc(old.empty) else old.empty,
            failed = if (outcome == SpecialistCallOutcome.Failed) inc(old.failed) else old.failed,
            timedOut = if (outcome == SpecialistCallOutcome.TimedOut) inc(old.timedOut) else old.timedOut,
        )
        store.putString(KEY, Json.encodeToString(Book.serializer(),
            book.copy(profiles = (listOf(next) + book.profiles.filterNot { it.id == id }).take(LIMIT))))
    }

    suspend fun relationships(): List<SpecialistRelationship> = mutex.withLock { read().relationships }

    /** Count one observed event from [from] to [to]; both must be instance ids, and an instance has no relationship with itself. */
    suspend fun observeRelationship(from: String, to: String, event: RelationshipEvent) = mutex.withLock {
        val identity = Regex("[a-f0-9]{64}")
        require(from.matches(identity) && to.matches(identity) && from != to)
        val book = read()
        val time = now()
        val old = book.relationships.singleOrNull { it.from == from && it.to == to } ?: SpecialistRelationship(from, to, time, time)
        fun inc(value: Long) = if (value == Long.MAX_VALUE) value else value + 1
        val next = old.copy(
            lastSeen = time,
            accepted = if (event == RelationshipEvent.Accepted) inc(old.accepted) else old.accepted,
            rejected = if (event == RelationshipEvent.Rejected) inc(old.rejected) else old.rejected,
            uncertain = if (event == RelationshipEvent.Uncertain) inc(old.uncertain) else old.uncertain,
            acknowledged = if (event == RelationshipEvent.Acknowledged) inc(old.acknowledged) else old.acknowledged,
        )
        store.putString(KEY, Json.encodeToString(Book.serializer(), book.copy(
            relationships = (listOf(next) + book.relationships.filterNot { it.from == from && it.to == to }).take(RELATIONSHIP_LIMIT))))
    }

    suspend fun skills(): List<SpecialistSkill> = mutex.withLock { read().skills }

    /**
     * Count one observed completed task of [kind] by [specialist]; [verified] only when an independent check passed.
     * The kind set per instance is bounded, and the least recently seen entry is dropped first.
     */
    suspend fun observeSkill(specialist: String, kind: String, verified: Boolean = false) = mutex.withLock {
        require(specialist.matches(Regex("[a-f0-9]{64}")) && kind.isNotBlank())
        val label = kind.trim().take(64)
        val book = read()
        val time = now()
        val old = book.skills.singleOrNull { it.specialist == specialist && it.kind == label }
            ?: SpecialistSkill(specialist, label, time, time)
        fun inc(value: Long) = if (value == Long.MAX_VALUE) value else value + 1
        val next = old.copy(lastSeen = time, completed = inc(old.completed),
            verified = if (verified) inc(old.verified) else old.verified)
        val others = book.skills.filterNot { it.specialist == specialist && it.kind == label }
        val mine = (listOf(next) + others.filter { it.specialist == specialist }).take(SKILLS_PER_SPECIALIST)
        val rest = others.filter { it.specialist != specialist }
        store.putString(KEY, Json.encodeToString(Book.serializer(), book.copy(skills = (mine + rest).take(SKILL_LIMIT))))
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
        val old = book.provisioned.singleOrNull { it.id == id }
        val next = ProvisionedIdentity(id, old?.name ?: clean, role.id.value.take(128), old?.created ?: time, time)
        store.putString(KEY, Json.encodeToString(Book.serializer(), book.copy(
            provisioned = (listOf(next) + book.provisioned.filterNot { it.id == id }).take(PROVISIONED_LIMIT))))
        next
    }

    suspend fun restrictions(): List<IdentityRestriction> = mutex.withLock { read().restrictions }

    suspend fun restriction(id: String): IdentityRestriction? = mutex.withLock { read().restrictions.singleOrNull { it.id == id } }

    /** Keeper-only (the app calls it from Settings). Setting nothing removes the entry. Never grants: see [narrowAllowedTools]. */
    suspend fun restrict(id: String, noTools: Boolean, tools: List<String> = emptyList()) = mutex.withLock {
        require(id.matches(Regex("[a-f0-9]{64}")))
        val book = read()
        val clean = tools.map { it.trim().take(64) }.filter { it.isNotEmpty() }.distinct().take(32)
        val others = book.restrictions.filterNot { it.id == id }
        val next = if (!noTools && clean.isEmpty()) others else (listOf(IdentityRestriction(id, noTools, clean, now())) + others).take(RESTRICTION_LIMIT)
        store.putString(KEY, Json.encodeToString(Book.serializer(), book.copy(restrictions = next)))
    }

    suspend fun clear() = mutex.withLock { store.remove(KEY) }

    private companion object {
        const val KEY = "aive.collective.specialists.v1"
        const val LIMIT = 128
        const val BINDING_LIMIT = 512
        const val RELATIONSHIP_LIMIT = 256
        const val SKILLS_PER_SPECIALIST = 16
        const val SKILL_LIMIT = 1024
        const val PROVISIONED_LIMIT = 64
        const val RESTRICTION_LIMIT = 128
    }
}
