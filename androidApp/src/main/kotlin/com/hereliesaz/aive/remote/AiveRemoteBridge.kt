package com.hereliesaz.aive.remote

import com.hereliesaz.geministrator.providers.llm.TextGenerationApi
import com.hereliesaz.geministrator.providers.llm.memoryTextApi
import com.hereliesaz.geministrator.remote.RemoteBridge

/**
 * Process-wide hand-off between [AiveRemoteService], [AiveRelayHostService] and the UI. The services only queue
 * launch requests here. With the app open MainActivity feeds them to App, whose runtime runs them; with it closed
 * [com.hereliesaz.aive.ClosedAppSwarms] takes them. Either hands each back once its launch started or failed, and publishes
 * the runtime state back.
 */
internal object AiveRemoteBridge : RemoteBridge()

/**
 * The text API a remote prompt runs on: [providerId] when the client names one (keyless providers
 * need no stored credential), else the provider planning uses. Never an unlinked keyless gateway
 * by default: those may log prompts, so the user has to pick them.
 */
internal fun remoteTextApi(credentials: Map<String, String>, providerId: String?, model: String?): TextGenerationApi? =
    memoryTextApi(credentials, providerId, model)
