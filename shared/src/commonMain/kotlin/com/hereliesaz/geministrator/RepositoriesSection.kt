package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.resources.confirm_disconnect_repo
import com.hereliesaz.geministrator.resources.repo_token_not_kept
import org.jetbrains.compose.resources.stringResource
import com.hereliesaz.geministrator.resources.repo_connect
import com.hereliesaz.geministrator.resources.repo_make_token
import com.hereliesaz.geministrator.resources.repo_disconnect
import com.hereliesaz.geministrator.resources.repo_connected
import com.hereliesaz.geministrator.resources.Res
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
import com.hereliesaz.geministrator.domain.RepositorySource

/**
 * The services that act on a repository for the swarm (branches, merge requests, Actions): a token the keeper makes with the service and
 * pastes here, kept by the platform's credential store. A service is listed only where the platform offers it and can keep a token.
 */
internal class RepositoryActions(
    sources: Set<RepositorySource>,
    val connected: Set<String>,
    val save: (String, String) -> Unit,
    val disconnect: (String) -> Unit,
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
