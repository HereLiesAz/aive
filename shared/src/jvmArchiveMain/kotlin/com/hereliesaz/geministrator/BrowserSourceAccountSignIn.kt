package com.hereliesaz.geministrator

/** The two browser sign-ins behind one surface: OpenRouter gives the keeper a code to bring back; the others take a code at their own site. */
class BrowserSourceAccountSignIn(
    private val openRouter: OpenRouterAccountAuthorization,
    private val device: ProviderDeviceAuthorization,
) : SourceAccountSignIn {
    override fun offers(sourceId: String): Boolean = sourceId == ProviderCatalog.OPENROUTER_ID || device.configured(sourceId)

    override suspend fun begin(sourceId: String): SourceAccountChallenge =
        if (sourceId == ProviderCatalog.OPENROUTER_ID) {
            SourceAccountChallenge(openRouter.begin(), userCode = null)
        } else {
            device.begin(sourceId).let { SourceAccountChallenge(it.verificationUrl, it.userCode) }
        }

    override suspend fun finish(sourceId: String, pasted: String?): String? =
        if (sourceId == ProviderCatalog.OPENROUTER_ID) openRouter.exchange(pasted.orEmpty()) else device.check(sourceId)
}
