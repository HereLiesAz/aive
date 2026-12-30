package com.hereliesaz.aive.remote

import com.hereliesaz.geministrator.providers.llm.TextGenerationApi
import com.hereliesaz.geministrator.providers.llm.memoryTextApi
import com.hereliesaz.geministrator.remote.RemoteBridge

/**
 * Process-wide hand-off between [AiveRemoteService], [AiveRelayHostService] and the UI. Workflows run on the runtime the
 * UI owns, so the services only queue launch requests here; MainActivity feeds them to App, which
 * hands each back once its launch started or failed, and publishes the runtime state back.
 */
internal object AiveRemoteBridge : RemoteBridge()

/**
 * The text API a remote prompt runs on: [providerId] when the client names one (keyless providers
 * need no stored credential), else the provider planning uses. Never an unlinked keyless gateway
 * by default: those may log prompts, so the user has to pick them.
 */
internal fun remoteTextApi(credentials: Map<String, String>, providerId: String?, model: String?): TextGenerationApi? =
    memoryTextApi(credentials, providerId, model)
