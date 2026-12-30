package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.option_connected
import com.hereliesaz.geministrator.resources.option_key_rejected
import com.hereliesaz.geministrator.resources.option_sign_in
import com.hereliesaz.geministrator.resources.option_signing_in
import com.hereliesaz.geministrator.resources.settings_sources_no_safe_place
import com.hereliesaz.geministrator.resources.source_account_approved
import com.hereliesaz.geministrator.resources.source_account_code
import com.hereliesaz.geministrator.resources.source_account_failed
import com.hereliesaz.geministrator.resources.source_account_open
import com.hereliesaz.geministrator.resources.source_account_paste
import com.hereliesaz.geministrator.resources.source_account_pending
import com.hereliesaz.geministrator.resources.source_account_say
import com.hereliesaz.geministrator.resources.source_account_send
import com.hereliesaz.geministrator.resources.source_account_title
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

/**
 * Signing in to a Source's own account in the keeper's browser, instead of pasting a key. The site issues the app a credential of its own;
 * no password passes through the app. The platform supplies it, and only for the Sources its build can sign in to.
 */
interface SourceAccountSignIn {
    /** Whether [sourceId] can be signed in to in this build (a Source whose public client id is missing cannot). */
    fun offers(sourceId: String): Boolean

    /** Starts a sign-in, replacing one already waiting for the same Source. */
    suspend fun begin(sourceId: String): SourceAccountChallenge

    /**
     * Ends the sign-in: [pasted] is the code the site gave the keeper, or null when the keeper entered a code there instead. Returns the
     * credential, or null while the keeper has not approved it yet. Throws when it was refused or has expired.
     */
    suspend fun finish(sourceId: String, pasted: String?): String?
}

/** The page to open, and the code to enter there; a null [userCode] means the site shows the keeper a code to bring back. */
data class SourceAccountChallenge(val url: String, val userCode: String?)

/** What ending a sign-in came to. */
internal enum class SourceAccountOutcome { SignedIn, Pending, NotKept, Failed }

/** Ends a sign-in and keeps its credential with [save]. A cancelled wait is not a failure and propagates. */
internal suspend fun finishSourceSignIn(
    signIn: SourceAccountSignIn, sourceId: String, pasted: String?, save: (String, String) -> Boolean,
): SourceAccountOutcome = try {
    val credential = signIn.finish(sourceId, pasted?.trim())
    when {
        credential == null -> SourceAccountOutcome.Pending
        save(sourceId, credential) -> SourceAccountOutcome.SignedIn
        else -> SourceAccountOutcome.NotKept
    }
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failed: Exception) {
    appLog("Sources", "Sign-in to $sourceId did not finish: ${failed::class.simpleName}")
    SourceAccountOutcome.Failed
}

/** The sign-in as one row on the Source's page: tapped, it opens the site, then takes the code or waits for the keeper to say it is approved. */
@Composable
internal fun SourceAccountRow(
    entry: ProviderCatalogEntry, signIn: SourceAccountSignIn, connected: Boolean, rejected: Boolean, save: (String, String) -> Boolean,
) {
    val links = LocalUriHandler.current
    val scope = rememberLoggedScope()
    var working by remember(entry.id) { mutableStateOf(false) }
    var challenge by remember(entry.id) { mutableStateOf<SourceAccountChallenge?>(null) }
    var pasted by remember(entry.id) { mutableStateOf("") }
    var said by remember(entry.id) { mutableStateOf<String?>(null) }
    val begin: () -> Unit = {
        if (!working) {
            working = true
            said = null
            pasted = ""
            scope.launch {
                try {
                    val started = signIn.begin(entry.id)
                    challenge = started
                    runCatching { links.openUri(started.url) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failed: Exception) {
                    appLog("Sources", "Sign-in to ${entry.id} did not start: ${failed::class.simpleName}")
                    challenge = null
                    said = getString(Res.string.source_account_failed)
                } finally {
                    working = false
                }
            }
        }
    }
    val finish: (String?) -> Unit = { code ->
        if (!working) {
            working = true
            said = null
            scope.launch {
                try {
                    when (finishSourceSignIn(signIn, entry.id, code, save)) {
                        SourceAccountOutcome.SignedIn -> { challenge = null; pasted = ""; ProviderEnablement.set(entry.id, true) }
                        SourceAccountOutcome.Pending -> { said = getString(Res.string.source_account_pending) }
                        SourceAccountOutcome.NotKept -> { challenge = null; said = getString(Res.string.settings_sources_no_safe_place) }
                        SourceAccountOutcome.Failed -> { challenge = null; said = getString(Res.string.source_account_failed) }
                    }
                } finally {
                    working = false
                }
            }
        }
    }
    val waiting = challenge
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OptionRow(
            stringResource(Res.string.source_account_title, entry.displayName),
            stringResource(
                when {
                    working || waiting != null -> Res.string.option_signing_in
                    rejected -> Res.string.option_key_rejected
                    connected -> Res.string.option_connected
                    else -> Res.string.option_sign_in
                },
            ),
            if (working || waiting != null) OptionState.Working else if (rejected) OptionState.Failed else if (connected) OptionState.On else OptionState.Off,
            "source-account-${entry.id}", begin, stringResource(Res.string.source_account_say),
        )
        if (waiting != null) {
            waiting.userCode?.let { code ->
                SelectionContainer { Text(stringResource(Res.string.source_account_code, code), style = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk)) }
            }
            HudAction(stringResource(Res.string.source_account_open, entry.displayName), { runCatching { links.openUri(waiting.url) } }, glyph = HudGlyph.Link, tag = "source-account-open-${entry.id}")
            if (waiting.userCode == null) {
                val submit: () -> Unit = { if (pasted.isNotBlank()) finish(pasted) }
                HudField(
                    pasted, { pasted = it; said = null }, stringResource(Res.string.source_account_paste), stringResource(Res.string.source_account_paste), hidden = true, onSend = submit,
                    trailing = { if (pasted.isNotBlank()) HudIconButton(HudGlyph.Send, stringResource(Res.string.source_account_send), submit, tag = "source-account-send-${entry.id}") },
                )
            } else if (!working) {
                HudAction(stringResource(Res.string.source_account_approved), { finish(null) }, glyph = HudGlyph.Check, tag = "source-account-check-${entry.id}")
            }
        }
        said?.let { Text(it, style = hudCaps(10)) }
    }
}
