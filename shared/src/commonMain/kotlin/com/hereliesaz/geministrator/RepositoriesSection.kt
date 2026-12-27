package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.resources.confirm_disconnect_repo
import com.hereliesaz.geministrator.resources.repo_token_not_kept
import org.jetbrains.compose.resources.stringResource
import com.hereliesaz.geministrator.resources.repo_connect
import com.hereliesaz.geministrator.resources.repo_make_token
import com.hereliesaz.geministrator.resources.repo_disconnect
import com.hereliesaz.geministrator.resources.repo_connected
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.repo_github_failed
import com.hereliesaz.geministrator.resources.repo_github_open
import com.hereliesaz.geministrator.resources.repo_github_sign_in
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import com.hereliesaz.geministrator.domain.RepositorySource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
internal fun RepositoriesSection(repositories: RepositoryActions) {
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        repositories.services.forEach { service -> ServiceRow(service, service.id in repositories.connected, repositories) }
    }
}

@Composable
private fun ServiceRow(service: RepositoryServiceCatalogEntry, connected: Boolean, repositories: RepositoryActions) {
    val dim = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 14.sp, lineHeight = 20.sp, color = HudDim)
    val links = LocalUriHandler.current
    var token by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    val tokenNotKept = stringResource(Res.string.repo_token_not_kept)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row {
            Text(service.displayName, style = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk), modifier = Modifier.weight(1f))
            if (connected) Text(stringResource(Res.string.repo_connected), style = hudCaps(10))
        }
        Text(service.descriptionText(), style = dim)
        if (connected) {
            ConfirmAction(stringResource(Res.string.repo_disconnect), stringResource(Res.string.confirm_disconnect_repo, service.displayName), "repo-disconnect-${service.id}") { repositories.disconnect(service.id) }
        } else {
            repositories.githubLogin?.takeIf { service.id == RepositoryServiceCatalog.GITHUB_ID && it.configured }?.let { login ->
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
