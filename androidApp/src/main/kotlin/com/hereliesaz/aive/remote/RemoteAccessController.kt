package com.hereliesaz.aive.remote

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.widget.Toast
import androidx.annotation.StringRes
import com.hereliesaz.aive.R
import com.hereliesaz.aive.REMOTE_ACCESS_AVAILABLE
import com.hereliesaz.aive.shareText

/**
 * What the Remote access settings do. Turning it on creates a pairing and starts
 * [AiveRelayHostService]; turning it off, or resetting the pairing, deletes the old room on the
 * relay so the old code stops working at once. Each returns a user-facing problem, or null. The A2A
 * server's switch is here too: it runs in the same service.
 *
 * Stubbed out while [AVAILABLE] is false (the Play build): the setting is replaced by a platform-limit
 * note, nothing starts the service, and that manifest declares neither the service nor its
 * foreground-service permissions.
 */
internal class RemoteAccessController(context: Context) {
    private val context = context.applicationContext
    val store = RemoteRelayStore(context)

    fun turnOn(): String? = if (!AVAILABLE) "Remote access is not part of this version of The Aive" else attempt("Could not turn on Remote access") {
        store.enable()
        AiveRelayHostService.start(context)
    }

    fun turnOff() {
        val old = store.disable()
        refreshService()
        RemoteRelayAdmin.deleteRoom(old)
    }

    fun resetPairing(): String? = if (!AVAILABLE) "Remote access is not part of this version of The Aive" else attempt("Could not reset the pairing") {
        val (old, _) = store.reset()
        // The service drops the link that holds the old pairing and opens one with the new.
        AiveRelayHostService.start(context)
        RemoteRelayAdmin.deleteRoom(old)
    }

    /** Turns the A2A server on or off; it lives in the same service as the link. */
    fun setAgentServer(on: Boolean) {
        AndroidA2aServer.setOn(context, on)
        refreshService()
    }

    /** Resumes what the user left on after the app process was recreated. */
    fun resumeIfEnabled() {
        if (AVAILABLE && serviceWanted()) AiveRelayHostService.start(context)
    }

    private fun serviceWanted(): Boolean = store.enabled || AndroidA2aServer.isOn(context)

    /** A start while it runs makes the service open and close what the switches now say. */
    private fun refreshService() {
        if (serviceWanted()) AiveRelayHostService.start(context) else AiveRelayHostService.stop(context)
    }

    fun copy(code: String) = copySecret(code, "The Aive pairing code", R.string.remote_access_copied)

    fun copyAgentToken(token: String) = copySecret(token, "The Aive agent server token", R.string.agent_server_token_copied)

    private fun copySecret(code: String, label: String, @StringRes done: Int) {
        val clip = ClipData.newPlainText(label, code)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Keeps the code out of the clipboard preview.
            clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        }
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(clip)
        Toast.makeText(context, done, Toast.LENGTH_SHORT).show()
        // The code is a bearer secret, so it does not stay on the clipboard: it is cleared after a
        // minute unless something else has been copied since.
        Handler(Looper.getMainLooper()).postDelayed({
            val current = runCatching { clipboard.primaryClip?.getItemAt(0)?.text?.toString() }.getOrNull()
            if (current == code) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) clipboard.clearPrimaryClip()
                else clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
            }
        }, CLIPBOARD_CLEAR_MILLIS)
    }

    fun share(code: String) = context.shareText(code, context.getString(R.string.remote_access_share_title))

    private fun attempt(fallback: String, block: () -> Unit): String? =
        try {
            block()
            null
        } catch (problem: Exception) {
            problem.message ?: fallback
        }

    companion object {
        /**
         * On in the GitHub build, whose manifest declares the foreground service and its permissions; off in the
         * Play build (see [REMOTE_ACCESS_AVAILABLE]).
         */
        val AVAILABLE: Boolean get() = REMOTE_ACCESS_AVAILABLE
        private const val CLIPBOARD_CLEAR_MILLIS = 60_000L
    }
}
