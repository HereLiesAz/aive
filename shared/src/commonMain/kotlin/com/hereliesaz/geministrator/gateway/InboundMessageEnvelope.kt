package com.hereliesaz.geministrator.gateway

import com.hereliesaz.geministrator.chat.ChatInbound
import com.hereliesaz.geministrator.chat.ChatPlatform
import com.hereliesaz.geministrator.duplex.DuplexPeer

/** Where an inbound message came from. Set by the transport that received it, never read from the text. */
sealed interface MessageOrigin {
    val label: String

    /** A direct message on a chat platform, from [userId]. */
    data class Chat(val platform: ChatPlatform, val userId: String) : MessageOrigin {
        override val label get() = "chat:${platform.id}:$userId"
    }

    /** A duplex peer (an MCP or agent bus peer). */
    data class Duplex(val peer: DuplexPeer) : MessageOrigin {
        override val label get() = "duplex:${peer.name}"
    }

    /** A remote agent or mesh node, named by [name]. */
    data class External(val name: String) : MessageOrigin {
        override val label get() = "external:$name"
    }
}

/** What the sender has proved. Assigned by the receiving transport only; content cannot change it. */
enum class MessageTrust { Untrusted, Paired }

/** The decision for one message: what the gateway may do with the text. */
enum class GatewayRoute {
    /** A paired Keeper's direct message, still parsed as a bounded command, never as free instructions. */
    KeeperCommand,

    /** Passed on as data to an agent; it carries no authority. */
    DataOnly,

    /** Dropped (bot echo, stranger in a group). */
    Refuse,
}

/** One inbound message with its origin and trust fixed at construction. [text] is untrusted whatever the trust. */
class InboundMessageEnvelope private constructor(
    val origin: MessageOrigin,
    val trust: MessageTrust,
    val text: String,
    val direct: Boolean,
    val fromBot: Boolean,
) {
    /** The route. Trust is never raised here, and external text is never a Keeper instruction. */
    fun route(): GatewayRoute = when {
        fromBot -> GatewayRoute.Refuse
        origin is MessageOrigin.Chat && trust == MessageTrust.Paired && direct -> GatewayRoute.KeeperCommand
        origin is MessageOrigin.Chat && !direct -> GatewayRoute.Refuse
        else -> GatewayRoute.DataOnly
    }

    companion object {
        /** From a chat message; [pairedUserId] is the identity the pairing flow recorded, if any. */
        fun fromChat(inbound: ChatInbound, pairedUserId: String?): InboundMessageEnvelope = InboundMessageEnvelope(
            origin = MessageOrigin.Chat(inbound.platform, inbound.identity.userId),
            trust = if (pairedUserId != null && pairedUserId == inbound.identity.userId) MessageTrust.Paired else MessageTrust.Untrusted,
            text = inbound.text,
            direct = inbound.isDirect,
            fromBot = inbound.fromBot,
        )

        /** Duplex and external peers are always untrusted: their text is data. */
        fun fromPeer(origin: MessageOrigin, text: String): InboundMessageEnvelope {
            require(origin !is MessageOrigin.Chat) { "use fromChat for chat messages" }
            return InboundMessageEnvelope(origin, MessageTrust.Untrusted, text, direct = false, fromBot = false)
        }
    }
}
