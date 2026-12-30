package com.hereliesaz.geministrator.providers.llm

import com.hereliesaz.geministrator.WebSessionAccounts
import com.hereliesaz.geministrator.WebSessionAccountsHost
import com.hereliesaz.geministrator.ModelChoice
import com.hereliesaz.geministrator.ModelChoices
import com.hereliesaz.geministrator.WebVendor
import io.ktor.client.HttpClient
import kotlinx.coroutines.delay
import kotlin.concurrent.Volatile

/**
 * What a platform provides for the web-session Sources: a window to sign in with, a secure place to keep the session, and an unseen page to
 * fall back to. Installed once at start-up ([WebSessionHost]); where there is none, the Sources are not listed.
 */
interface WebSessionPlatform : WebSessionAccounts {
    /** The `Cookie` header for [vendor]'s session, or null when none is kept. Read from the secure store at the moment it is used. */
    fun cookieHeader(vendor: WebVendor): String?

    /**
     * Runs [read] on the chat page of [vendor] in an unseen browser view that carries the kept session, and discards the view (and every
     * cookie it was given) when [read] returns. A view whose page asked to sign in again reports it through [WebChatDriver]. With [guest]
     * the view carries no session at all, kept or not.
     */
    suspend fun <T> withChat(vendor: WebVendor, guest: Boolean = false, read: suspend (AiModePage) -> T): T
}

/** The chat site could not answer; [message] says why in words fit for the keeper. Its wording is what the error classifier reads. */
class WebSessionUnavailable(message: String) : Exception(message)

/** The session is no longer good: the site wants the keeper to sign in again. */
class WebSessionExpired(vendor: WebVendor) :
    Exception("Unauthorized: your ${vendor.displayName} session has expired. Open Sources, ${vendor.displayName}, and sign in again.")

/**
 * The private route could not be used (the site refused the replayed session, asked for a check this route cannot pass, or answered in a shape
 * it no longer does). Never shown to the keeper: the ask falls back to the page.
 */
internal class WebRouteRefused(message: String) : Exception(message)

/** The platform's web-session support, set once at start-up. */
object WebSessionHost {
    @Volatile
    var platform: WebSessionPlatform? = null

    /** The platform can keep a session: the Sources are listed (each one the keeper adds on purpose). Called once at start-up. */
    fun install(support: WebSessionPlatform) {
        platform = support
        WebSessionAccountsHost.install(support)
    }
}

/**
 * A [TextGenerationApi] over a signed-in chat site. Free per call (the subscription pays), so it never bills. It tries the site's own chat
 * service first (fast, no page to load) and, when that is refused or has changed, the page itself, unseen. The route that last worked is tried first
 * next time; a refused route is retried after [retryPrivateAfterMillis].
 */
class WebSessionApi internal constructor(
    private val vendor: WebVendor,
    private val platform: WebSessionPlatform,
    private val privateRoute: WebPrivateRoute,
    private val timeoutMillis: Long,
    private val now: () -> Long,
    private val pause: suspend (Long) -> Unit,
    private val retryPrivateAfterMillis: Long = 10 * 60_000L,
    /** The model and thinking the keeper chose for this account, by the names its page shows. */
    private val choice: () -> ModelChoice = { ModelChoices.of(vendor.providerId) },
) : TextGenerationApi {
    constructor(
        vendor: WebVendor,
        platform: WebSessionPlatform,
        now: () -> Long,
        client: HttpClient = sharedLlmHttpClient(),
        timeoutMillis: Long = 150_000L,
    ) : this(vendor, platform, WebPrivateRoutes.forVendor(vendor, client, platform.userAgent), timeoutMillis, now, { delay(it) })

    override val modelId: String = vendor.providerId

    /** The subscription pays; nothing here is metered per token. */
    override val billsPerToken: Boolean = false

    /** The route the last ask used, for the log and the Source's page; null before the first ask. */
    @Volatile
    var lastRoute: WebRoute? = null
        private set

    @Volatile
    private var privateRefusedAt: Long? = null

    override suspend fun generate(prompt: String): TextGenerationResult {
        val question = prompt.trim()
        require(question.isNotEmpty()) { "${vendor.displayName} needs a question" }
        val cookies = platform.cookieHeader(vendor)
            ?: throw WebSessionExpired(vendor)
        val chosen = choice()
        // The service takes a model by its id only, and an amount of thinking not at all; both can be picked on the page.
        val modelId = chosen.model?.takeIf { privateRoute.takesModel && MODEL_ID.matches(it) }
        val privateCan = chosen.thinking == null && modelId == chosen.model
        val refusedAt = privateRefusedAt
        if (privateCan && (refusedAt == null || now() - refusedAt >= retryPrivateAfterMillis)) {
            try {
                val text = privateRoute.ask(question, cookies, modelId)
                privateRefusedAt = null
                ModelChoices.note(vendor.providerId, null)
                lastRoute = WebRoute.Private
                return TextGenerationResult(text = text)
            } catch (refused: WebRouteRefused) {
                // Not an answer to the keeper: the page is asked instead.
                privateRefusedAt = now()
            }
        }
        val text = platform.withChat(vendor) { page ->
            WebChatDriver.ask(vendor, page, question, timeoutMillis, now, pause, choice = chosen) { ModelChoices.note(vendor.providerId, it) }
        }
        lastRoute = WebRoute.Page
        return TextGenerationResult(text = text)
    }

    private companion object {
        /** An id as a service writes it ("claude-opus-5-6"), and not a name as a page shows it ("Opus 5.6"). */
        val MODEL_ID = Regex("[a-z0-9]+([.-][a-z0-9]+)+")
    }
}

/**
 * A [TextGenerationApi] over a chat site visited with no account ([com.hereliesaz.geministrator.ProviderCatalog.GUEST_CHATS]): the unseen
 * page, asked one question. Nothing is billed and no session is read or kept.
 */
class GuestChatApi(
    private val vendor: WebVendor,
    private val platform: WebSessionPlatform,
    private val now: () -> Long,
    private val pause: suspend (Long) -> Unit = { delay(it) },
    private val timeoutMillis: Long = 150_000L,
) : TextGenerationApi {
    override val modelId: String = vendor.providerId + "-guest"
    override val billsPerToken: Boolean = false

    override suspend fun generate(prompt: String): TextGenerationResult {
        val question = prompt.trim()
        require(question.isNotEmpty()) { "${vendor.displayName} needs a question" }
        val text = try {
            platform.withChat(vendor, guest = true) { page -> WebChatDriver.ask(vendor, page, question, timeoutMillis, now, pause) }
        } catch (wall: WebSessionExpired) {
            throw WebSessionUnavailable("${vendor.displayName} asked this visitor to sign in: it is not taking guests here now.")
        }
        return TextGenerationResult(text = text)
    }
}

/** Which way an ask reached the site. */
enum class WebRoute { Private, Page }
