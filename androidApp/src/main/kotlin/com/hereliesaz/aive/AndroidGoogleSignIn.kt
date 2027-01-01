package com.hereliesaz.aive

import android.app.Activity
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import com.hereliesaz.geministrator.GOOGLE_DRIVE_SCOPE
import com.hereliesaz.geministrator.GoogleDrive
import com.hereliesaz.geministrator.GoogleDriveException
import com.hereliesaz.geministrator.GoogleSignIn
import com.hereliesaz.geministrator.GoogleSignedOutException
import io.ktor.client.HttpClient
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Google's sign-in on a phone: Google Play services asks the keeper and hands out access tokens (developer.android.com/identity/authorization).
 * Google knows the app by its package name and signing certificate, so no client id is sent and no long-lived token is kept on the device;
 * what the credential store keeps is only that the keeper signed in. A phone without Google Play services cannot sign in.
 *
 * Made in onCreate: the consent screen's result has to be registered for before the activity starts.
 */
internal class AndroidGoogleSignIn(
    private val activity: ComponentActivity,
    private val client: HttpClient,
) : GoogleSignIn {
    private var consent: CompletableDeferred<AuthorizationResult>? = null

    private val launcher = activity.registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val waiting = consent ?: return@registerForActivityResult
        consent = null
        val data = result.data
        if (result.resultCode != Activity.RESULT_OK || data == null) {
            waiting.completeExceptionally(GoogleDriveException("the Google page was closed"))
        } else {
            try {
                waiting.complete(Identity.getAuthorizationClient(activity).getAuthorizationResultFromIntent(data))
            } catch (refused: ApiException) {
                waiting.completeExceptionally(GoogleDriveException(refused.message ?: "Google refused"))
            }
        }
    }

    /** [openPage] is not used: Google Play services shows its own screen. */
    override suspend fun signIn(openPage: (String) -> Unit): String {
        var result = authorize(activity)
        val ask = result.pendingIntent
        if (result.hasResolution() && ask != null) {
            val waiting = CompletableDeferred<AuthorizationResult>()
            consent?.cancel()
            consent = waiting
            launcher.launch(IntentSenderRequest.Builder(ask.intentSender).build())
            result = waiting.await()
        }
        if (GOOGLE_DRIVE_SCOPE !in result.grantedScopes || result.accessToken == null) {
            throw GoogleDriveException("the Google Drive box was not ticked, so the app was not let in")
        }
        return KEPT
    }

    override suspend fun accessToken(kept: String, refused: String?): String = token(activity.applicationContext, refused)

    override fun drive(kept: String): GoogleDrive {
        // The application's context, not this activity: the Drive outlives the screen that made it.
        val context = activity.applicationContext
        return GoogleDrive(client, { refused -> token(context, refused) })
    }

    private companion object {
        /** Kept in the credential store: the keeper signed in. Google Play services holds the tokens. */
        const val KEPT = "signed-in"

        suspend fun authorize(context: Context): AuthorizationResult = Identity.getAuthorizationClient(context)
            .authorize(AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(GOOGLE_DRIVE_SCOPE))).build())
            .settled()

        suspend fun token(context: Context, refused: String?): String {
            if (refused != null) {
                Identity.getAuthorizationClient(context).clearToken(ClearTokenRequest.builder().setToken(refused).build()).settled()
            }
            val result = authorize(context)
            // Consent is only ever asked from the sign-in button, never from a request on its way.
            if (result.hasResolution()) throw GoogleSignedOutException()
            return result.accessToken ?: throw GoogleSignedOutException()
        }

        suspend fun <T> Task<T>.settled(): T = suspendCancellableCoroutine { waiting ->
            addOnSuccessListener { waiting.resume(it) }
            addOnFailureListener { waiting.resumeWithException(GoogleDriveException(it.message ?: "Google Play services did not answer")) }
            addOnCanceledListener { waiting.cancel() }
        }
    }
}
