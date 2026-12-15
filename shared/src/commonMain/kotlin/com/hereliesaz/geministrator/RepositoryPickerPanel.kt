package com.hereliesaz.geministrator

import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.*
import org.jetbrains.compose.resources.stringResource
import com.hereliesaz.geministrator.domain.RepositorySource
import com.hereliesaz.geministrator.domain.normalized
import com.hereliesaz.geministrator.domain.parseRepositoryRef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * How a goal gets a repository from inside the world: search the connected services, or choose a folder on this computer. Only the sources
 * the platform and the keeper's connections allow are offered ([sources]); a goal with none chosen runs without a repository.
 */
internal class RepositoryPicker(
    val sources: List<RepositorySource>,
    val search: suspend (RepositorySource, String) -> List<RepositorySuggestion>,
    val pickLocal: (suspend () -> String?)?,
)

/** The sources a keeper can choose from: a service that is connected, and Local where the platform can pick a folder. */
internal fun pickableRepositorySources(available: Set<RepositorySource>, connectedServiceIds: Set<String>, canPickLocal: Boolean): List<RepositorySource> =
    RepositorySource.entries.filter { source ->
        source in available && when (source) {
            RepositorySource.GitHub -> RepositoryServiceCatalog.GITHUB_ID in connectedServiceIds
            RepositorySource.GitLab -> RepositoryServiceCatalog.GITLAB_ID in connectedServiceIds
            RepositorySource.Local -> canPickLocal
        }
    }

/** A search result as the repository a goal would carry. */
internal fun RepositorySuggestion.asRepositoryRef(): RepositoryRef =
    RepositoryRef(owner = owner, name = name, defaultBranch = defaultBranch, source = source, remoteUrl = webUrl).normalized()

/** The name a chosen repository wears on the goal: `owner/name`, or the folder's name for a local one. */
internal fun RepositoryRef.label(): String = if (owner.isBlank()) name else "$owner/$name"

/** The repository line under the goal field: what is chosen (with a way to drop it) and the chooser while it is open. */
@Composable
internal fun RepositoryChooser(picker: RepositoryPicker, chosen: RepositoryRef?, onChosen: (RepositoryRef?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var source by remember(picker) { mutableStateOf(picker.sources.firstOrNull()) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<RepositorySuggestion>>(emptyList()) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberLoggedScope()
    LaunchedEffect(open, source, query) {
        val s = source
        if (!open || s == null || s == RepositorySource.Local || query.length < 2) { results = emptyList(); return@LaunchedEffect }
        delay(300)
        failed = false
        results = try {
            picker.search(s, query.trim())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
            emptyList()
        }
    }
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            HudAction(chosen?.label() ?: stringResource(Res.string.repo_picker_label), { open = !open }, glyph = HudGlyph.Link, tag = "world-repository")
            if (chosen != null) HudIconButton(HudGlyph.Close, stringResource(Res.string.repo_picker_clear), { onChosen(null) }, tag = "world-repository-clear")
        }
        if (open) {
            HudBackButton({ open = false }, tag = "world-repository-back")
            if (picker.sources.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                for (s in picker.sources) Text(
                    s.name.uppercase(), style = hudCaps(10, if (s == source) HudInk else HudDim),
                    modifier = Modifier.clickable(role = Role.Button) { source = s; results = emptyList() }.padding(vertical = 6.dp),
                )
            }
            when (source) {
                RepositorySource.Local -> HudAction(stringResource(Res.string.repo_picker_folder), {
                    scope.launch {
                        val path = try { picker.pickLocal?.invoke() } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
                        if (path != null) runCatching { parseRepositoryRef(RepositorySource.Local, path) }.getOrNull()?.let { onChosen(it); open = false }
                    }
                }, tag = "world-repository-folder")
                null -> Unit
                else -> {
                    HudField(query, { query = it }, stringResource(Res.string.repo_picker_search_source, source?.name ?: ""), stringResource(Res.string.repo_picker_search_hint))
                    if (failed) Text(stringResource(Res.string.repo_picker_failed), style = hudCaps(9))
                    Column(Modifier.heightIn(max = 200.dp).scrollWithArrows()) {
                        for (hit in results) Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { onChosen(hit.asRepositoryRef()); open = false }.padding(vertical = 6.dp)) {
                            Text("${hit.owner}/${hit.name}", style = TextStyle(fontFamily = hudSerif(), fontSize = 17.sp, color = HudInk), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            hit.description?.takeIf { it.isNotBlank() }?.let { Text(it, style = hudCaps(9), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                }
            }
        }
    }
}
