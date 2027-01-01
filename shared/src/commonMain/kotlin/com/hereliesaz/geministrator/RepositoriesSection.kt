package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.resources.confirm_disconnect_repo
import com.hereliesaz.geministrator.resources.repo_token_not_kept
import org.jetbrains.compose.resources.stringResource
import com.hereliesaz.geministrator.resources.repo_connect
import com.hereliesaz.geministrator.resources.repo_make_token
import com.hereliesaz.geministrator.resources.repo_disconnect
import com.hereliesaz.geministrator.resources.repo_connected
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.model_choice_opencode
import com.hereliesaz.geministrator.resources.model_choice_opencode_note
import com.hereliesaz.geministrator.resources.repo_github_failed
import com.hereliesaz.geministrator.resources.repo_github_come_back
import com.hereliesaz.geministrator.resources.repo_github_open
import com.hereliesaz.geministrator.resources.repo_github_sign_in
import com.hereliesaz.geministrator.resources.repo_keep_failed
import com.hereliesaz.geministrator.resources.repo_keep_lead
import com.hereliesaz.geministrator.resources.repo_keep_title
import com.hereliesaz.geministrator.resources.memctl_backup_passphrase_hint
import com.hereliesaz.geministrator.resources.repo_sync_changing
import com.hereliesaz.geministrator.resources.repo_sync_current
import com.hereliesaz.geministrator.resources.repo_sync_failed
import com.hereliesaz.geministrator.resources.repo_sync_lead
import com.hereliesaz.geministrator.resources.repo_sync_now
import com.hereliesaz.geministrator.resources.repo_sync_passphrase_label
import com.hereliesaz.geministrator.resources.repo_sync_sent
import com.hereliesaz.geministrator.resources.repo_sync_title
import com.hereliesaz.geministrator.resources.repo_sync_unreadable
import com.hereliesaz.geministrator.resources.repo_google_cancel
import com.hereliesaz.geministrator.resources.repo_google_confirm_disconnect
import com.hereliesaz.geministrator.resources.repo_google_failed
import com.hereliesaz.geministrator.resources.repo_google_lead
import com.hereliesaz.geministrator.resources.repo_google_sign_in
import com.hereliesaz.geministrator.resources.repo_google_sync_current
import com.hereliesaz.geministrator.resources.repo_google_sync_lead
import com.hereliesaz.geministrator.resources.repo_google_sync_sent
import com.hereliesaz.geministrator.resources.repo_google_sync_title
import com.hereliesaz.geministrator.resources.repo_google_title
import com.hereliesaz.geministrator.resources.repo_google_waiting
import com.hereliesaz.geministrator.memory.MemoryLayerController
import com.hereliesaz.geministrator.memory.MemorySync
import com.hereliesaz.geministrator.memory.MemorySyncFile
import com.hereliesaz.geministrator.memory.MemorySyncOutcome
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import com.hereliesaz.geministrator.domain.RepositorySource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import kotlin.io.encoding.Base64
import org.jetbrains.compose.resources.decodeToImageBitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The Google Drive connection; there is none where the platform or this build of it cannot sign in with Google. */
internal class GoogleActions(
    val signIn: GoogleSignIn,
    /** What signing in returned, as the credential store holds it; null while signed out. */
    val kept: String?,
    /** Keeps what signing in returned, or with null deletes it. */
    val keep: (String?) -> Unit,
)

/**
 * The services that act on a repository for the swarm (branches, merge requests, Actions): a token the keeper makes with the service and
 * pastes here, kept by the platform's credential store. A service is listed only where the platform offers it and can keep a token.
 */
internal class RepositoryActions(
    sources: Set<RepositorySource>,
    val connected: Set<String>,
    val save: (String, String) -> Unit,
    val disconnect: (String) -> Unit,
    /** Signing in to GitHub instead of pasting a token; null or unconfigured offers only the token. */
    val githubLogin: GitHubDeviceLogin? = null,
    /** The kept GitHub token, to ask whose it is; null when none is kept. */
    val githubToken: String? = null,
    /** Google Drive, listed after the services: a place for backups and synced memory, not for repositories. */
    val google: GoogleActions? = null,
) {
    val services: List<RepositoryServiceCatalogEntry> = RepositoryServiceCatalog.entries.filter { entry ->
        when (entry.id) {
            RepositoryServiceCatalog.GITHUB_ID -> RepositorySource.GitHub in sources
            RepositoryServiceCatalog.GITLAB_ID -> RepositorySource.GitLab in sources
            else -> false
        }
    }
}

@Composable
internal fun RepositoriesSection(repositories: RepositoryActions, memory: MemoryLayerController? = null) {
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        repositories.services.forEach { service -> ServiceRow(service, service.id in repositories.connected, repositories, memory) }
        repositories.google?.let { GoogleDriveRow(it, memory) }
    }
}

@Composable
private fun ServiceRow(
    service: RepositoryServiceCatalogEntry,
    connected: Boolean,
    repositories: RepositoryActions,
    memory: MemoryLayerController?,
) {
    val dim = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, lineHeight = 20.sp, color = HudDim)
    val links = LocalUriHandler.current
    var token by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    val tokenNotKept = stringResource(Res.string.repo_token_not_kept)
    val github = repositories.githubLogin?.takeIf { service.id == RepositoryServiceCatalog.GITHUB_ID }
    val kept = repositories.githubToken?.takeIf { service.id == RepositoryServiceCatalog.GITHUB_ID && connected && it.isNotBlank() }
    // Asked about the token that is kept, however it got there (signed in, pasted, imported, or kept before names were shown), and
    // asked again next time if GitHub did not answer. A new token cancels the question about the old one.
    // Keyed by the token alone: the platform builds a new [GitHubDeviceLogin] whenever it recomposes.
    LaunchedEffect(kept) {
        if (github != null && kept != null && GitHubIdentity.account?.credential != kept.hashCode()) {
            accountOrNull(github, kept)?.let { GitHubIdentity.account = it }
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row {
            Text(service.displayName, style = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk), modifier = Modifier.weight(1f))
            if (connected) Text(stringResource(Res.string.repo_connected), style = hudCaps(10))
        }
        Text(service.descriptionText(), style = dim)
        if (connected) {
            GitHubIdentity.account?.takeIf { kept != null && it.credential == kept.hashCode() }?.let { SignedInAs(it) }
            if (service.id == RepositoryServiceCatalog.GITHUB_ID && github != null) PrivateRepositoryRow(memory)
            // The free agent that works through this connection has no page of its own, so its model is chosen where it is connected.
            if (service.id == RepositoryServiceCatalog.GITHUB_ID) ModelChoiceRows(OPENCODE_ACTIONS_ID, title = stringResource(Res.string.model_choice_opencode), note = stringResource(Res.string.model_choice_opencode_note))
            ConfirmAction(stringResource(Res.string.repo_disconnect), stringResource(Res.string.confirm_disconnect_repo, service.displayName), "repo-disconnect-${service.id}") {
                repositories.disconnect(service.id)
                if (service.id == RepositoryServiceCatalog.GITHUB_ID) GitHubIdentity.account = null
            }
        } else {
            github?.takeIf { it.configured }?.let { login ->
                GitHubSignIn(login) { repositories.save(service.id, it) }
            }
            HudField(token, { token = it; problem = null }, service.credentialLabelText(), service.credentialLabelText(), hidden = true)
            problem?.let { Text(it, style = dim) }
            Row {
                HudAction(stringResource(Res.string.repo_make_token), { runCatching { links.openUri(service.credentialUrl) } }, glyph = HudGlyph.Link, tag = "repo-token-${service.id}")
                // Offered once there is a token to keep; before that there is nothing for it to do.
                if (token.isNotBlank()) {
                    HudAction(stringResource(Res.string.repo_connect), {
                        runCatching { repositories.save(service.id, token.trim()) }
                            .onSuccess { token = "" }
                            .onFailure { problem = tokenNotKept }
                    }, glyph = HudGlyph.Check, tag = "repo-connect-${service.id}")
                }
            }
        }
    }
}

/** The switch for the private repository, and what GitHub last said if something did not arrive. */
@Composable
private fun PrivateRepositoryRow(memory: MemoryLayerController?) {
    val name = stringResource(Res.string.repo_keep_title)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, style = TextStyle(fontFamily = hudSerif(), fontSize = 16.sp, color = HudInk))
            Text(stringResource(Res.string.repo_keep_lead, GitHubPrivateRepository.NAME), style = hudCaps(9))
        }
        HudSwitch(PrivateRepositoryKeeper.on, { PrivateRepositoryKeeper.on = it }, name, tag = "repo-keep")
    }
    PrivateRepositoryKeeper.problem?.let { Text(stringResource(Res.string.repo_keep_failed, it), style = hudCaps(9)) }
    if (PrivateRepositoryKeeper.on && memory != null) {
        MemorySyncRows(
            memory,
            SyncPlace(
                title = Res.string.repo_sync_title,
                lead = Res.string.repo_sync_lead,
                sent = Res.string.repo_sync_sent,
                current = Res.string.repo_sync_current,
                tag = "repo-sync",
                on = PrivateRepositoryKeeper.sync,
                turn = { PrivateRepositoryKeeper.sync = it },
                file = PrivateRepositoryKeeper.repository?.let(::GitHubMemorySyncFile),
            ),
        )
    }
}

/** Signing in with Google and, signed in, memory sync through Drive. Backing up to Drive is beside the other backups, under Memory. */
@Composable
private fun GoogleDriveRow(google: GoogleActions, memory: MemoryLayerController?) {
    val dim = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, lineHeight = 20.sp, color = HudDim)
    val links = LocalUriHandler.current
    val scope = rememberLoggedScope()
    var waiting by remember { mutableStateOf(false) }
    var attempt by remember { mutableStateOf<Job?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    val tokenNotKept = stringResource(Res.string.repo_token_not_kept)
    val name = stringResource(Res.string.repo_google_title)
    val connected = google.kept != null
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row {
            Text(name, style = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk), modifier = Modifier.weight(1f))
            if (connected) Text(stringResource(Res.string.repo_connected), style = hudCaps(10))
        }
        Text(stringResource(Res.string.repo_google_lead), style = dim)
        if (connected) {
            if (memory != null) {
                MemorySyncRows(
                    memory,
                    SyncPlace(
                        title = Res.string.repo_google_sync_title,
                        lead = Res.string.repo_google_sync_lead,
                        sent = Res.string.repo_google_sync_sent,
                        current = Res.string.repo_google_sync_current,
                        tag = "repo-google-sync",
                        on = GoogleDriveKeeper.sync,
                        turn = { GoogleDriveKeeper.sync = it },
                        file = GoogleDriveKeeper.drive?.let { GoogleDriveMemorySyncFile(it, GoogleDriveKeeper.device()) },
                    ),
                )
            }
            ConfirmAction(stringResource(Res.string.repo_disconnect), stringResource(Res.string.repo_google_confirm_disconnect), "repo-google-disconnect") {
                google.keep(null)
            }
        } else if (!waiting) {
            HudAction(stringResource(Res.string.repo_google_sign_in), {
                waiting = true
                problem = null
                attempt = scope.launch {
                    try {
                        val kept = google.signIn.signIn { links.openUri(it) }
                        runCatching { google.keep(kept) }.onFailure { problem = tokenNotKept }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failed: Exception) {
                        problem = failed.message.orEmpty()
                    } finally {
                        waiting = false
                    }
                }
            }, glyph = HudGlyph.Check, tag = "repo-google-sign-in")
        } else {
            Text(stringResource(Res.string.repo_google_waiting), style = hudCaps(9))
            HudAction(stringResource(Res.string.repo_google_cancel), { attempt?.cancel() }, tag = "repo-google-cancel")
        }
        problem?.let { Text(stringResource(Res.string.repo_google_failed, it), style = hudCaps(9)) }
    }
}

/** One place synced memory can go through, with its words and its switch. [file] is null while the place cannot be reached. */
private class SyncPlace(
    val title: StringResource,
    val lead: StringResource,
    val sent: StringResource,
    val current: StringResource,
    val tag: String,
    val on: Boolean,
    val turn: (Boolean) -> Unit,
    val file: MemorySyncFile?,
)

/**
 * Memory sync through [place] (memory/MemorySync.kt): its switch and, switched on, the passphrase and the one action.
 * The passphrase is held only while this screen is up.
 */
@Composable
private fun MemorySyncRows(memory: MemoryLayerController, place: SyncPlace) {
    val name = stringResource(place.title)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, style = TextStyle(fontFamily = hudSerif(), fontSize = 16.sp, color = HudInk))
            Text(stringResource(place.lead), style = hudCaps(9))
        }
        HudSwitch(place.on, place.turn, name, tag = place.tag)
    }
    if (!place.on) return
    val scope = rememberLoggedScope()
    var passphrase by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var outcome by remember { mutableStateOf<MemorySyncOutcome?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    HudField(
        passphrase, { passphrase = it }, stringResource(Res.string.memctl_backup_passphrase_hint),
        stringResource(Res.string.repo_sync_passphrase_label), hidden = true,
    )
    val file = place.file
    if (passphrase.isNotEmpty() && file != null) {
        HudAction(stringResource(Res.string.repo_sync_now), {
            if (!busy) {
                busy = true
                outcome = null
                problem = null
                scope.launch {
                    try {
                        outcome = MemorySync.sync(memory, file, passphrase, currentEpochMillis())
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failed: Exception) {
                        problem = failed.message.orEmpty()
                    } finally {
                        busy = false
                    }
                }
            }
        }, enabled = !busy, tag = "${place.tag}-now")
    }
    when (val done = outcome) {
        null -> Unit
        is MemorySyncOutcome.Synced -> {
            Text(stringResource(if (done.sent) place.sent else place.current), style = hudCaps(9))
            if (done.unreadable > 0) Text(stringResource(Res.string.repo_sync_unreadable, done.unreadable), style = hudCaps(9))
        }
        is MemorySyncOutcome.Failed -> Text(stringResource(done.failure.words()), style = hudCaps(9))
        MemorySyncOutcome.Changing -> Text(stringResource(Res.string.repo_sync_changing), style = hudCaps(9))
    }
    problem?.let { Text(stringResource(Res.string.repo_sync_failed, it), style = hudCaps(9)) }
}

/** The sign-in: a button, then the code to enter at GitHub while the app waits for GitHub's answer. Leaving the screen stops the wait. */
@Composable
private fun GitHubSignIn(login: GitHubDeviceLogin, save: (String) -> Unit) {
    val links = LocalUriHandler.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberLoggedScope()
    var waiting by remember { mutableStateOf(false) }
    var challenge by remember { mutableStateOf<GitHubDeviceLogin.Challenge?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    val code = challenge
    if (code != null) {
        Text(code.userCode, style = TextStyle(fontFamily = hudSerif(), fontSize = 28.sp, color = HudInk))
        HudAction(stringResource(Res.string.repo_github_open), {
            clipboard.setText(AnnotatedString(code.userCode))
            runCatching { links.openUri(code.verificationUrl) }
        }, glyph = HudGlyph.Link, tag = "repo-github-open")
        Text(stringResource(Res.string.repo_github_come_back), style = hudCaps(9))
    } else if (!waiting) {
        HudAction(stringResource(Res.string.repo_github_sign_in), {
            waiting = true
            problem = null
            scope.launch {
                try {
                    val started = login.begin()
                    challenge = started
                    save(login.await(started))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failed: Exception) {
                    problem = failed.message.orEmpty()
                } finally {
                    challenge = null
                    waiting = false
                }
            }
        }, glyph = HudGlyph.Check, tag = "repo-github-sign-in")
    }
    problem?.let { Text(stringResource(Res.string.repo_github_failed, it), style = hudCaps(9)) }
}

/** Who [token] belongs to, or null when GitHub would not say: a token that works for repositories is kept either way. */
private suspend fun accountOrNull(login: GitHubDeviceLogin, token: String): GitHubAccount? = try {
    login.account(token)
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}

/** The keeper's picture, drawn without colour, beside their name. */
@Composable
private fun SignedInAs(account: GitHubAccount) {
    val picture = remember(account.avatar) { account.avatar?.let { runCatching { Base64.decode(it).decodeToImageBitmap() }.getOrNull() } }
    val gray = remember { ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }) }
    Row(Modifier.padding(vertical = 4.dp).testTag("repo-github-account"), verticalAlignment = Alignment.CenterVertically) {
        picture?.let {
            Image(it, contentDescription = null, Modifier.size(40.dp), contentScale = ContentScale.Crop, colorFilter = gray)
            Spacer(Modifier.width(10.dp))
        }
        Column {
            Text(account.name ?: account.login, style = TextStyle(fontFamily = hudSerif(), fontSize = 17.sp, color = HudInk))
            Text("@" + account.login, style = hudCaps(9))
        }
    }
}
