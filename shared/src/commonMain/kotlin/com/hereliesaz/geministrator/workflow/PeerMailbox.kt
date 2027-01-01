package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.EcologyValueBook
import com.hereliesaz.geministrator.PEER_MAX_PENDING
import com.hereliesaz.geministrator.Sha256
import com.hereliesaz.geministrator.control.ControlRedaction
import com.hereliesaz.geministrator.persistence.ChunkedStringSettings
import com.russhwolf.settings.Settings
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

/** Transport acceptance is not proof of reading, agreement or work. */
@Serializable
internal enum class PeerDelivery { Queued, Claimed, Accepted, Rejected, Uncertain, Expired }

/** Directional Keeper consent for two exact runs and roles on one provider. No wildcard scope. */
@Serializable
internal data class PeerRoute(
    val project: String,
    val provider: String,
    val sourceRun: String,
    val sourceRole: String,
    val targetRun: String,
    val targetRole: String,
    /** Separate permission to invoke one dormant same-run advisory specialist. */
    val activation: Boolean = false,
    /** Separate explicit permission to incur reserved paid advisory usage. Without it a grant is free-only. */
    val paidActivation: Boolean = false,
)

/**
 * Directional, scoped observations from retained consultation receipts. Counts are per distinct
 * initial inquiry/request, not per message or vote. Missing replies are censored observations,
 * not failures; a returned objection counts exactly like a returned supporting opinion.
 */
internal data class PeerCollaborationEvidence(
    val senderRole: String,
    val senderSpecialist: String,
    val recipientRole: String,
    val recipientSpecialist: String,
    val accepted: Int,
    val rejected: Int,
    val uncertain: Int,
    val claimed: Int,
    val replied: Int,
    val returned: Int,
)

/** A grant generation is never reused after revocation. */
@Serializable
internal data class PeerRouteGrant(val route: PeerRoute, val generation: Long)

/** A redacted advisory note addressed to a specialist, not a provider session. */
@Serializable
internal data class PeerMail(
    val project: String,
    val run: String,
    val provider: String,
    val senderRole: String,
    val senderTask: String,
    val recipientRole: String,
    val text: String,
    val createdAt: Long,
    val senderSession: String? = null,
    val senderInvocation: String? = null,
    val delivery: PeerDelivery = PeerDelivery.Queued,
    val recipientSession: String? = null,
    val intent: PeerIntent = PeerIntent.Inquiry,
    val replyTo: String? = null,
    val correlationId: String? = null,
    val targetRun: String? = null,
    val grantGeneration: Long? = null,
    /** Host-derived deduplication identity for an expertise request, independent of selected peer. */
    val recruitmentKey: String? = null,
    val groupAction: PeerGroupAction? = null,
    val groupId: String? = null,
    val groupCreatedAt: Long? = null,
    /** Exact invited/member session for directed group traffic; null for initial invitations. */
    val requiredRecipientSession: String? = null,
    val activation: Boolean = false,
    val senderSpecialist: String? = null,
    val recipientSpecialist: String? = null,
    val paidActivation: Boolean = false,
    /** Envelope schema; not part of [id], so deduplication is unchanged. */
    val schemaVersion: Int = SCHEMA_VERSION,
    /** Set only by the receiving session itself, after transport accepted the note: the one record that it was seen, still not agreement or work. Not part of [id]. */
    val acknowledgedAt: Long? = null,
    /** References the sender cited; part of the note's meaning, so part of [id]. */
    val evidence: List<String> = emptyList(),
    /** Sender-declared basis; part of [id] only when evidence is also cited. */
    val basis: com.hereliesaz.geministrator.queen.DeclaredBasis? = null,
    /** Further causes besides [replyTo] (schema 2): validated by the mailbox, bounded, and part of [id]. Mail stored before it reads as none. */
    val alsoCauses: List<String> = emptyList(),
) {
    companion object {
        /** Schema 1: no extra causes. Mail with [alsoCauses] is written as schema 2; a reader that knows only 1 simply ignores the field. */
        const val SCHEMA_VERSION = 1
        const val SCHEMA_WITH_CAUSES = 2
    }

    /** Stable content-derived identifier for this scoped, deduplicated envelope. */
    val id: String get() = Sha256.hex(Json.encodeToString(listOf(project, run, provider, senderRole,
        senderTask, recipientRole, text, intent.name, replyTo.orEmpty()) +
        (targetRun?.let { listOf(it, grantGeneration.toString()) } ?: emptyList()) +
        (groupAction?.let { listOf(it.name, groupId.orEmpty()) } ?: emptyList()) +
        (if (activation) listOf("activation", grantGeneration.toString()) else emptyList()) +
        (if (paidActivation) listOf("paid") else emptyList()) +
        (if (evidence.isEmpty()) emptyList() else listOf("evidence") + evidence + listOfNotNull(basis?.name)) +
        (if (alsoCauses.isEmpty()) emptyList() else listOf("also") + alsoCauses)).encodeToByteArray())
    val destinationRun: String get() = targetRun ?: run
    val route: PeerRoute get() = PeerRoute(project, provider, run, senderRole, destinationRun, recipientRole, activation, paidActivation)
}

/**
 * Durable bounded queue and receipt ledger. A claim is persisted before transport: a crash cannot
 * replay an ambiguous send. Claimed notes remain visible until retention expires; rejected and
 * uncertain sends are not retried automatically. Scope is deliberately
 * restricted to the originating project and provider; a different run requires an exact, current Keeper grant.
 */
internal class PeerMailbox(settings: Settings, retentionMillis: Long = DEFAULT_RETENTION_MILLIS, private val now: () -> Long) {
    /** How long a note, a receipt and a group invitation stay; clamped so a bad setting can neither drop mail at once nor keep it forever. */
    private var ttl = retentionMillis.coerceIn(MIN_RETENTION_MILLIS, MAX_RETENTION_MILLIS)

    /**
     * Change the retention window for later expiry checks. Notes are never removed here; a note simply counts as
     * expired once it is older than the window, so lengthening the window brings no stored note back or loses none.
     */
    fun setRetention(retentionMillis: Long) { ttl = retentionMillis.coerceIn(MIN_RETENTION_MILLIS, MAX_RETENTION_MILLIS) }
    private val store = ChunkedStringSettings.unbounded(settings)
    private val mutex = Mutex()
    private val json = Json
    companion object {
        const val DEFAULT_RETENTION_MILLIS = 86_400_000L
        const val MIN_RETENTION_MILLIS = 3_600_000L
        const val MAX_RETENTION_MILLIS = 30L * 86_400_000L
        const val KEY = "hive.peer.mailbox.v1"
        const val GRANTS = "hive.peer.grants.v1"
        const val WAKES = "hive.peer.wakes.v1"
        const val MAX_WAKE_ROLES = 64
        const val GENERATION = "hive.peer.grant-generation.v1"
        const val MAX_GRANTS = 64
        const val LIMIT = 128
        const val PER_SENDER = 4
        /** What stands unless an agent queen sets another number. */
        const val MAX_PENDING_PER_ROLE = PEER_MAX_PENDING
        const val MAX_INVITEES = 3
    }

    private fun read(): List<PeerMail> =
        store.getStringOrNull(KEY)?.let { json.decodeFromString<List<PeerMail>>(it) }.orEmpty()

    private fun live(entries: List<PeerMail>, time: Long): List<PeerMail> =
        entries.filter { it.createdAt <= time && time - it.createdAt < ttl }

    private fun save(entries: List<PeerMail>) = store.putString(KEY, json.encodeToString(entries))

    private fun grants(): List<PeerRouteGrant> =
        store.getStringOrNull(GRANTS)?.let { json.decodeFromString<List<PeerRouteGrant>>(it) }.orEmpty()

    /** Only a local Keeper surface may call this; route values must be verified against the run catalog there. */
    suspend fun grant(route: PeerRoute): Boolean = mutex.withLock {
        if ((route.sourceRun == route.targetRun) != route.activation || route.sourceRole == route.targetRole ||
            (route.paidActivation && !route.activation) ||
            listOf(route.project, route.provider, route.sourceRun, route.sourceRole, route.targetRun, route.targetRole)
                .any { !Regex("[A-Za-z0-9_.:-]{1,128}").matches(it) }) return@withLock false
        val current = grants()
        if (current.any { it.route == route }) return@withLock true
        if (current.size >= MAX_GRANTS) return@withLock false
        val generation = store.getLong(GENERATION, 0L) + 1L
        check(generation > 0L)
        store.putLong(GENERATION, generation)
        store.putString(GRANTS, json.encodeToString(current + PeerRouteGrant(route, generation)))
        true
    }

    /** Revoking a route invalidates every queued note under that grant, including after re-grant. */
    suspend fun revoke(route: PeerRoute) = mutex.withLock {
        store.putString(GRANTS, json.encodeToString(grants().filterNot { it.route == route }))
    }

    suspend fun routes(): List<PeerRoute> = mutex.withLock { grants().map { it.route } }

    /** Forget local consent and mail before replacing workflow data. Keep the grant counter monotonic. */
    suspend fun clear() = mutex.withLock {
        store.remove(GRANTS)
        store.remove(KEY)
        store.remove(WAKES)
    }

    /**
     * Admit a dormant-role wake under [PeerWakePolicy] using wake times that survive restarts. [roleKey]
     * is project/run/role. Only admitted wakes are recorded; entries outside the window are pruned and
     * at most [MAX_WAKE_ROLES] roles are kept (oldest activity dropped first).
     */
    suspend fun admitWake(roleKey: String, nowMillis: Long): Boolean = mutex.withLock {
        val values = EcologyValueBook.now()
        val window = values.peerWakeWindowMinutes * 60_000L
        val all = store.getStringOrNull(WAKES)?.let { json.decodeFromString<Map<String, List<Long>>>(it) }.orEmpty()
            .mapValues { (_, v) -> v.filter { nowMillis - it in 0 until window } }
            .filterValues { it.isNotEmpty() }
        val times = all[roleKey].orEmpty()
        val ok = PeerWakePolicy.mayWake(
            times, nowMillis, values.peerWakes, window, values.peerWakeCooldownSeconds * 1000L,
        )
        val next = if (ok) all + (roleKey to (times + nowMillis)) else all
        val bounded = if (next.size <= MAX_WAKE_ROLES) next
            else next.entries.sortedByDescending { it.value.max() }.take(MAX_WAKE_ROLES).associate { it.key to it.value }
        store.putString(WAKES, json.encodeToString(bounded))
        ok
    }

    /** Forget consent and messages for a replaced project without touching other projects. */
    suspend fun forgetProject(project: String) = mutex.withLock {
        store.putString(GRANTS, json.encodeToString(grants().filterNot { it.route.project == project }))
        save(read().filterNot { it.project == project })
        store.getStringOrNull(WAKES)?.let { raw ->
            store.putString(WAKES, json.encodeToString(json.decodeFromString<Map<String, List<Long>>>(raw)
                .filterKeys { !it.startsWith("$project/") }))
        }
    }

    /** Forget only the wake timestamps, leaving consent and mail; used when collective records are erased. */
    suspend fun clearWakes() = mutex.withLock { store.remove(WAKES) }

    /** Called again immediately before provider delivery; a stale grant is not authority. */
    suspend fun authorized(mail: PeerMail): Boolean = mutex.withLock {
        mail in live(read(), now()) && mail.delivery == PeerDelivery.Claimed &&
            (mail.groupCreatedAt?.let { now() - it < ttl } ?: true) &&
            ((mail.destinationRun == mail.run && !mail.activation) || grants().any { it.route == mail.route && it.generation == mail.grantGeneration })
    }

    /**
     * Unused exact activation grants for one originating role/run/provider. The generation travels
     * with automatic recruitment and must still match at enqueue; a new grant cannot revive it.
     */
    suspend fun eligibleActivationGrants(origin: PeerConsultationContext, provider: String): List<PeerRouteGrant> =
        mutex.withLock {
            val used = live(read(), now()).filter {
                it.activation && it.project == origin.projectId && it.run == origin.runId && it.provider == provider
            }.map { it.recipientRole }.toSet()
            grants().filter {
                val route = it.route
                route.activation && route.project == origin.projectId && route.provider == provider &&
                    route.sourceRun == origin.runId && route.targetRun == origin.runId &&
                    route.sourceRole == origin.roleId && route.targetRole !in used
            }
        }

    /** Exact outgoing cross-run disclosure grants, not memory-read or reverse-route permissions. */
    suspend fun eligibleDisclosureGrants(origin: PeerConsultationContext, provider: String): List<PeerRouteGrant> =
        mutex.withLock {
            grants().filter {
                val route = it.route
                !route.activation && route.project == origin.projectId && route.provider == provider &&
                    route.sourceRun == origin.runId && route.sourceRole == origin.roleId &&
                    route.targetRun != origin.runId
            }
        }

    /** Retained receipt history for one exact scope; no payload crosses project or provider boundaries. */
    suspend fun receipts(scope: PeerConsultationContext, provider: String): List<PeerMail> = mutex.withLock {
        live(read(), now()).filter {
            it.project == scope.projectId && it.provider == provider &&
                ((it.run == scope.runId && it.senderRole == scope.roleId) ||
                    (it.destinationRun == scope.runId && it.recipientRole == scope.roleId))
        }
    }

    /**
     * Read-only projection of the bounded receipt ledger, never a second reputation database.
     * Only exact same-project/run/provider ordinary consultations with host-attributed instances
     * and sessions qualify. Exclude invitations, wakes, cross-run routes and unattributed history.
     * Count at most one authored reply and one delivered return per accepted initial inquiry.
     */
    suspend fun collaborationEvidence(project: String, run: String, provider: String): List<PeerCollaborationEvidence> =
        mutex.withLock {
            val entries = live(read(), now()).filter {
                it.project == project && it.run == run && it.destinationRun == run &&
                    it.provider == provider && !it.activation && it.groupAction == null
            }
            val identity = Regex("[a-f0-9]{64}")
            val initial = entries.filter {
                it.replyTo == null && it.intent in setOf(PeerIntent.Inquiry, PeerIntent.Request) &&
                    it.senderSpecialist?.matches(identity) == true && it.recipientSpecialist?.matches(identity) == true &&
                    !it.senderSession.isNullOrBlank() && !it.recipientSession.isNullOrBlank() &&
                    it.delivery in setOf(PeerDelivery.Claimed, PeerDelivery.Accepted, PeerDelivery.Rejected, PeerDelivery.Uncertain)
            }
            val repliesByParent = entries.filter { it.replyTo != null }.groupBy { it.replyTo }
            initial.groupBy { listOf(it.senderRole, checkNotNull(it.senderSpecialist),
                it.recipientRole, checkNotNull(it.recipientSpecialist)) }.map { (pair, requests) ->
                val accepted = requests.filter { it.delivery == PeerDelivery.Accepted }
                var replied = 0
                var returned = 0
                for (request in accepted) {
                    val replies = repliesByParent[request.id].orEmpty().filter {
                        it.senderRole == request.recipientRole && it.recipientRole == request.senderRole &&
                            it.senderSession == request.recipientSession &&
                            it.senderSpecialist == request.recipientSpecialist &&
                            it.createdAt >= request.createdAt &&
                            it.intent in setOf(PeerIntent.Observation, PeerIntent.Hypothesis, PeerIntent.Objection,
                                PeerIntent.Proposal, PeerIntent.Verdict, PeerIntent.Resolution)
                    }
                    if (replies.isNotEmpty()) replied++
                    if (replies.any { it.delivery == PeerDelivery.Accepted &&
                            it.recipientSession == request.senderSession &&
                            it.recipientSpecialist == request.senderSpecialist }) returned++
                }
                PeerCollaborationEvidence(pair[0], pair[1], pair[2], pair[3],
                    accepted.size, requests.count { it.delivery == PeerDelivery.Rejected },
                    requests.count { it.delivery == PeerDelivery.Uncertain },
                    requests.count { it.delivery == PeerDelivery.Claimed }, replied, returned)
            }.sortedWith(compareBy<PeerCollaborationEvidence> { it.senderRole }.thenBy { it.recipientRole }
                .thenBy { it.senderSpecialist }.thenBy { it.recipientSpecialist })
        }

    /** Pending advisory pressure, not a claim about the specialist's compute utilization. */
    suspend fun pendingCount(scope: PeerConsultationContext, provider: String): Int = mutex.withLock {
        live(read(), now()).count { it.project == scope.projectId && it.destinationRun == scope.runId &&
            it.provider == provider && it.recipientRole == scope.roleId &&
            it.delivery in setOf(PeerDelivery.Queued, PeerDelivery.Claimed) }
    }

    /** Persist a note before returning success. Duplicate pending messages are not enqueued. */
    suspend fun enqueue(origin: PeerConsultationContext, provider: String, senderTask: String, note: PeerConsultationNote, senderSession: String? = null, senderInvocation: String? = null, senderSpecialist: String? = null): Boolean =
        mutex.withLock {
            if (note.roleId.isBlank() || origin.roleId == note.roleId) return@withLock false
            if (note.expertise != null && note.replyTo != null) return@withLock false
            val recruitedCrossRun = note.expertise != null && note.targetRun != null
            if (recruitedCrossRun && (note.activation || note.groupAction != null || note.groupId != null ||
                    note.intent != PeerIntent.Request || note.targetRun == origin.runId ||
                    note.crossRunGrantGeneration == null || note.recruitedRecipientSession.isNullOrBlank() ||
                    senderSession.isNullOrBlank())) return@withLock false
            if (!recruitedCrossRun && (note.crossRunGrantGeneration != null || note.recruitedRecipientSession != null))
                return@withLock false
            val time = now()
            val entries = live(read(), time)
            val targetRun = note.targetRun ?: origin.runId
            if (note.paidActivation && !note.activation) return@withLock false
            if (note.activationGrantGeneration != null && (!note.activation || note.expertise == null)) return@withLock false
            if (note.activation && (note.targetRun != null || note.replyTo != null || note.groupAction != null ||
                    senderSession.isNullOrBlank() || note.intent != PeerIntent.Request ||
                    (note.expertise != null && note.activationGrantGeneration == null))) return@withLock false
            val route = PeerRoute(origin.projectId, provider, origin.runId, origin.roleId, targetRun, note.roleId, note.activation, note.paidActivation)
            val generation = if (targetRun == origin.runId && !note.activation) null else
                grants().singleOrNull { it.route == route }?.generation ?: return@withLock false
            if (note.activationGrantGeneration != null && note.activationGrantGeneration != generation) return@withLock false
            val parent = note.replyTo?.let { id ->
                entries.singleOrNull { it.id == id && it.project == origin.projectId && it.destinationRun == origin.runId && it.run == targetRun &&
                    it.provider == provider && it.recipientRole == origin.roleId && it.senderRole == note.roleId &&
                    it.recipientSession == senderSession && it.delivery in setOf(PeerDelivery.Claimed, PeerDelivery.Accepted) }
                    ?: return@withLock false
            }
            if (note.crossRunGrantGeneration != null && note.crossRunGrantGeneration != generation) return@withLock false
            var requiredRecipientSession: String? = note.recruitedRecipientSession
            var groupCreatedAt: Long? = null
            val groupId = when (note.groupAction) {
                null -> {
                    if (note.groupId != null) return@withLock false
                    null
                }
                PeerGroupAction.Invite -> {
                    if (note.targetRun != null || note.replyTo != null || note.expertise != null ||
                        senderSession.isNullOrBlank()) return@withLock false
                    val id = note.groupId ?: Sha256.hex(Json.encodeToString(listOf("group", origin.projectId,
                        origin.runId, provider, origin.roleId, senderTask, senderSession, note.roleId,
                        ControlRedaction.scrub(note.body))).encodeToByteArray())
                    val invitations = entries.filter { it.groupId == id && it.groupAction == PeerGroupAction.Invite }
                    if (note.groupId != null && invitations.isEmpty()) return@withLock false
                    groupCreatedAt = invitations.firstOrNull()?.groupCreatedAt ?: time
                    if (time - checkNotNull(groupCreatedAt) >= ttl) return@withLock false
                    if (invitations.any { it.project != origin.projectId || it.run != origin.runId ||
                            it.provider != provider || it.senderRole != origin.roleId ||
                            it.senderTask != senderTask || it.senderSession != senderSession } ||
                        invitations.size >= MAX_INVITEES || invitations.any { it.recipientRole == note.roleId }) return@withLock false
                    id
                }
                PeerGroupAction.Volunteer, PeerGroupAction.Decline -> {
                    if (note.targetRun != null || note.groupId != null || note.expertise != null ||
                        senderSession.isNullOrBlank() || parent == null || parent.groupAction != PeerGroupAction.Invite ||
                        parent.groupId == null || parent.senderSession.isNullOrBlank()) return@withLock false
                    if (entries.any { it.replyTo == parent.id &&
                            it.groupAction in setOf(PeerGroupAction.Volunteer, PeerGroupAction.Decline) }) return@withLock false
                    groupCreatedAt = parent.groupCreatedAt ?: return@withLock false
                    if (time - checkNotNull(groupCreatedAt) >= ttl) return@withLock false
                    requiredRecipientSession = parent.senderSession
                    parent.groupId
                }
                PeerGroupAction.Note -> {
                    if (note.targetRun != null || note.replyTo != null || note.expertise != null ||
                        senderSession.isNullOrBlank() || note.groupId == null) return@withLock false
                    val invitations = entries.filter { it.project == origin.projectId && it.run == origin.runId &&
                        it.provider == provider && it.groupId == note.groupId && it.groupAction == PeerGroupAction.Invite }
                    val first = invitations.firstOrNull() ?: return@withLock false
                    groupCreatedAt = first.groupCreatedAt ?: return@withLock false
                    if (time - checkNotNull(groupCreatedAt) >= ttl) return@withLock false
                    val members = mutableMapOf(first.senderRole to first.senderSession)
                    invitations.forEach { invitation ->
                        val accepted = entries.singleOrNull { it.replyTo == invitation.id &&
                            it.groupId == note.groupId && it.groupAction == PeerGroupAction.Volunteer &&
                            it.delivery == PeerDelivery.Accepted }
                        if (accepted != null) members[invitation.recipientRole] = invitation.recipientSession
                    }
                    if (members[origin.roleId] != senderSession) return@withLock false
                    requiredRecipientSession = members[note.roleId]?.takeIf { it.isNotBlank() } ?: return@withLock false
                    note.groupId
                }
            }
            val recruitmentKey = note.expertise?.let {
                Sha256.hex(Json.encodeToString(listOf(origin.projectId, origin.runId, provider, origin.roleId,
                    senderTask, ControlRedaction.scrub(it), ControlRedaction.scrub(note.body))).encodeToByteArray())
            }
            // Extra causes: only messages of this project and Source that this role in this run sent or received, never the main cause twice; the
            // rest are dropped. One end may be another run, because such a message only exists along a route the keeper granted.
            val extraCauses = note.alsoCauses.distinct().take(PeerConsultationNote.MAX_ALSO).filter { id ->
                id != parent?.id && entries.any { it.id == id && it.project == origin.projectId && it.provider == provider &&
                    ((it.run == origin.runId && it.senderRole == origin.roleId) ||
                        (it.destinationRun == origin.runId && it.recipientRole == origin.roleId)) }
            }
            val mail = PeerMail(origin.projectId, origin.runId, provider, origin.roleId, senderTask,
                note.roleId, ControlRedaction.scrub(note.body), time, senderSession, senderInvocation,
                intent = note.intent, replyTo = parent?.id, correlationId = parent?.correlationId ?: parent?.id,
                targetRun = targetRun.takeIf { it != origin.runId }, grantGeneration = generation,
                recruitmentKey = recruitmentKey, groupAction = note.groupAction, groupId = groupId,
                requiredRecipientSession = requiredRecipientSession, groupCreatedAt = groupCreatedAt,
                activation = note.activation, senderSpecialist = senderSpecialist, paidActivation = note.paidActivation,
                evidence = note.evidence.take(PeerConsultationNote.MAX_EVIDENCE), basis = note.basis,
                alsoCauses = extraCauses,
                schemaVersion = if (extraCauses.isEmpty()) PeerMail.SCHEMA_VERSION else PeerMail.SCHEMA_WITH_CAUSES)
            if (note.activation && entries.any { it.activation && it.project == mail.project && it.run == mail.run &&
                    it.provider == provider && it.recipientRole == mail.recipientRole }) return@withLock false
            if (entries.size >= LIMIT || entries.count {
                    it.project == mail.project && it.run == mail.run && it.provider == provider && it.senderTask == senderTask
                } >= PER_SENDER || entries.any { it.id == mail.id ||
                    (recruitmentKey != null && it.recruitmentKey == recruitmentKey) } || entries.count {
                    it.project == mail.project && it.destinationRun == mail.destinationRun && it.provider == provider &&
                        it.recipientRole == mail.recipientRole && it.delivery in setOf(PeerDelivery.Queued, PeerDelivery.Claimed)
                } >= EcologyValueBook.now().peerMaxPending) return@withLock false
            save(entries + mail)
            true
        }

    /** Persist claims before transport, preventing replay even after an interrupted send. */
    suspend fun claim(recipient: PeerConsultationContext, provider: String, session: String? = null, specialist: String? = null): List<PeerMail> = mutex.withLock {
        val entries = live(read(), now())
        val activeGrants = grants()
        val claimed = mutableListOf<PeerMail>()
        val updated = entries.map {
            if (!it.activation && it.delivery == PeerDelivery.Queued && it.project == recipient.projectId && it.destinationRun == recipient.runId &&
                it.provider == provider && it.recipientRole == recipient.roleId) {
                if ((it.groupCreatedAt?.let { created -> now() - created >= ttl } ?: false) ||
                    (it.requiredRecipientSession != null && it.requiredRecipientSession != session)) {
                    it.copy(delivery = PeerDelivery.Rejected)
                } else if (it.run != it.destinationRun && activeGrants.none { grant -> grant.route == it.route && grant.generation == it.grantGeneration }) {
                    it.copy(delivery = PeerDelivery.Rejected)
                } else it.copy(delivery = PeerDelivery.Claimed, recipientSession = session, recipientSpecialist = specialist).also(claimed::add)
            } else it
        }
        save(updated)
        claimed
    }

    /**
     * Claim an exact sender's dormant invocation before inference. Ordinary live delivery cannot
     * claim this note; revocation or restart cannot turn an old claim into fresh inference.
     */
    suspend fun claimActivation(origin: PeerConsultationContext, provider: String, task: String,
        session: String, target: String): PeerMail? = mutex.withLock {
        val entries = live(read(), now())
        val note = entries.singleOrNull {
            it.activation && it.delivery == PeerDelivery.Queued && it.project == origin.projectId &&
                it.run == origin.runId && it.provider == provider && it.senderRole == origin.roleId &&
                it.senderTask == task && it.senderSession == session && it.recipientRole == target
        } ?: return@withLock null
        val allowed = grants().any { it.route == note.route && it.generation == note.grantGeneration }
        val next = note.copy(delivery = if (allowed) PeerDelivery.Claimed else PeerDelivery.Rejected)
        save(entries.map { if (it == note) next else it })
        next.takeIf { allowed }
    }

    /** Record the transport outcome only for an exact persisted claim; never requeue it. */
    /**
     * The receiver's acknowledgement of an accepted note. Only the exact recipient session that took the note may acknowledge it,
     * only once, and only while it is still retained; returns whether the acknowledgement was recorded.
     */
    suspend fun acknowledge(messageId: String, recipientSession: String): Boolean = mutex.withLock {
        val time = now()
        val entries = live(read(), time)
        val target = entries.firstOrNull {
            it.id == messageId && it.delivery == PeerDelivery.Accepted && it.recipientSession == recipientSession && it.acknowledgedAt == null
        } ?: return@withLock false
        save(entries.map { if (it == target) it.copy(acknowledgedAt = time) else it })
        true
    }

    /** Notes the transport accepted but the receiver has not acknowledged. */
    suspend fun unacknowledged(project: String, run: String, provider: String): List<PeerMail> = mutex.withLock {
        live(read(), now()).filter {
            it.project == project && it.run == run && it.provider == provider &&
                it.delivery == PeerDelivery.Accepted && it.acknowledgedAt == null
        }
    }

    suspend fun finish(claim: PeerMail, outcome: PeerDelivery, specialist: String? = null) = mutex.withLock {
        require(outcome in setOf(PeerDelivery.Accepted, PeerDelivery.Rejected, PeerDelivery.Uncertain))
        require(claim.delivery == PeerDelivery.Claimed)
        val entries = live(read(), now())
        save(entries.map { if (it == claim) it.copy(delivery = outcome, recipientSpecialist = specialist ?: it.recipientSpecialist) else it })
    }
}
