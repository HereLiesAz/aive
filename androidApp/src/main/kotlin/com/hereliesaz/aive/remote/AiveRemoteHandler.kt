package com.hereliesaz.aive.remote

import android.content.Context
import com.hereliesaz.aive.AndroidProviderCredentialStore
import com.hereliesaz.geministrator.remote.RemoteActions
import com.hereliesaz.geministrator.remote.queueRemoteLaunch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * What a remote request does, independent of the transport that carried it. [AiveRemoteService]
 * (the bound service) and [AiveRelayHostService] (the encrypted relay link) both call this, so
 * they validate and behave the same.
 */
internal class AiveRemoteHandler(context: Context) : RemoteActions {
    private val context = context.applicationContext

    override suspend fun prompt(prompt: String, providerId: String?, model: String?): String {
        val credentials = withContext(Dispatchers.IO) { AndroidProviderCredentialStore(context).readAll() }
        val api = remoteTextApi(credentials, providerId, model)
            ?: error("Aive provider ${providerId ?: "(default)"} is not linked")
        return withContext(Dispatchers.IO) { api.generate(prompt).text }
    }

    override fun launchWorkflow(projectName: String?, objective: String?, repositoryUrl: String?): Long =
        queueRemoteLaunch(projectName, objective, repositoryUrl) { name, goal, repository ->
            AiveRemoteBridge.enqueue(name, goal, repository)
        }
}
