package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

private val OnPanel = Color(0xFFE9F1EF)
private val MutedOnPanel = Color(0xFF9DB3AF)

/**
 * What the keeper can do about their Sources from inside the world: which are connected and which just failed and why, a key to
 * paste or replace, a switch, a disconnect. Null parts are what the platform cannot do (the panel leaves those pills out).
 */
internal class SourcesActions(
    /** Ids of the Sources with a stored key or keyless link. */
    val linked: Set<String>,
    /** The Sources the last launch tried and failed with, and what went wrong with each. */
    val failed: Map<String, ErrorKind>,
    /** The last launch failed for want of a working Source (all failed, a key rejected, credit spent): the notice offers the way here. */
    val problem: Boolean,
    /** Stores [key] for the Source; false when it could not be kept (no secure store on this computer). */
    val saveKey: ((id: String, key: String) -> Boolean)?,
    /** Links a keyless Source at once. */
    val connectFree: ((String) -> Unit)?,
    val disconnect: (String) -> Unit,
)

/** The Sources, failed ones first, then the connected, then the rest. */
internal fun orderedSources(entries: List<ProviderCatalogEntry>, linked: Set<String>, failed: Set<String>): List<ProviderCatalogEntry> =
    entries.sortedWith(compareBy({ if (it.id in failed) 0 else 1 }, { if (it.id in linked) 0 else 1 }))

/** What a failure said, in a few words for a Source's row. */
internal fun failureLabel(kind: ErrorKind): String = when (kind) {
    ErrorKind.OutOfCredit -> "Out of credit"
    ErrorKind.KeyRejected -> "Key rejected"
    ErrorKind.RateLimited -> "Rate limited"
    ErrorKind.Offline -> "Could not be reached"
    ErrorKind.TimedOut -> "Took too long"
    ErrorKind.ServerError -> "Having trouble"
    ErrorKind.NoAgent, ErrorKind.OutputTooLong, ErrorKind.InputTooLong, ErrorKind.BadRequest, ErrorKind.Other -> "Failed"
}

/** Whether the Source can take a key the keeper types (it has a label for one, and is not a CLI, local or browser Source). */
internal fun takesKey(entry: ProviderCatalogEntry): Boolean = entry.credentialLabel.isNotBlank()

/** The panel: one row per Source. */
@Composable
internal fun SourcesPanel(actions: SourcesActions, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val entries = remember(actions.linked, actions.failed) {
        orderedSources(ProviderCatalog.entries, actions.linked, actions.failed.keys)
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Sources", color = MutedOnPanel)
        Column(
            Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            entries.forEach { entry -> SourceRow(entry, actions) }
        }
        AzphaltPill("Done", "sources-close", onClick = onClose)
    }
}

@Composable
private fun SourceRow(entry: ProviderCatalogEntry, actions: SourcesActions) {
    val linked = entry.id in actions.linked
    val enabled = ProviderEnablement.isEnabled(entry.id)
    val failure = actions.failed[entry.id]
    var editing by remember(entry.id) { mutableStateOf(false) }
    val uri = LocalUriHandler.current
    val status = when {
        failure != null -> failureLabel(failure)
        !linked -> "Not connected"
        !enabled -> "Switched off"
        else -> "Connected"
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(entry.displayName, color = OnPanel)
        Text(status, color = MutedOnPanel)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!linked && entry.keyOptional && actions.connectFree != null) {
                AzphaltPill("Connect", "source-connect-${entry.id}", onClick = { actions.connectFree.invoke(entry.id) })
            }
            if (actions.saveKey != null && takesKey(entry)) {
                AzphaltPill(
                    if (linked) "Replace key" else "Add key", "source-key-${entry.id}",
                    selected = editing, onClick = { editing = !editing },
                )
            }
            if (entry.apiKeyUrl.startsWith("http")) {
                AzphaltPill(
                    "Open its site", "source-site-${entry.id}",
                    onClick = { runCatching { uri.openUri(entry.apiKeyUrl) } },
                )
            }
            if (linked) {
                AzphaltPill(
                    if (enabled) "Switch off" else "Switch on", "source-switch-${entry.id}",
                    onClick = { ProviderEnablement.set(entry.id, !enabled) },
                )
                AzphaltPill("Disconnect", "source-disconnect-${entry.id}", onClick = {
                    ProviderEnablement.set(entry.id, true)
                    actions.disconnect(entry.id)
                    editing = false
                })
            }
        }
        if (editing && actions.saveKey != null) KeyField(entry, actions.saveKey) { editing = false }
    }
}

/** A field for the key (hidden as it is typed, never kept past the row) and the pill that stores it. */
@Composable
private fun KeyField(entry: ProviderCatalogEntry, save: (String, String) -> Boolean, onSaved: () -> Unit) {
    var text by remember(entry.id) { mutableStateOf("") }
    var couldNotSave by remember(entry.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BasicTextField(
            value = text, onValueChange = { text = it; couldNotSave = false },
            textStyle = TextStyle(color = OnPanel), cursorBrush = SolidColor(OnPanel), singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = entry.credentialLabel },
            decorationBox = { inner -> if (text.isEmpty()) Text(entry.credentialLabel, color = MutedOnPanel); inner() },
        )
        if (couldNotSave) Text("This computer has no safe place to keep a key, so it was not saved.", color = MutedOnPanel)
        AzphaltPill("Save key", "source-key-save-${entry.id}", enabled = text.isNotBlank(), onClick = {
            if (save(entry.id, text.trim())) {
                text = ""
                onSaved()
            } else {
                couldNotSave = true
            }
        })
    }
}

/** The Sources a launch failed with, read from the exception's cause chain; empty when it was not a failure of every Source. */
internal fun Throwable.failedSources(): Map<String, ErrorKind> =
    generateSequence(this) { it.cause }.take(8)
        .filterIsInstance<com.hereliesaz.geministrator.workflow.AllProvidersFailedException>().firstOrNull()
        ?.failures?.associate { it.providerId to it.kind }.orEmpty()

/** Whether a launch failure is one the keeper mends under Sources: every Source failed, or a key was rejected or credit spent. */
internal fun launchFailureIsSourceProblem(failure: Throwable, raw: String?): Boolean =
    failure.failedSources().isNotEmpty() ||
        raw?.startsWith(com.hereliesaz.geministrator.workflow.ProviderFailover.ALL_FAILED_PREFIX) == true ||
        classifyError(raw) in setOf(ErrorKind.KeyRejected, ErrorKind.OutOfCredit, ErrorKind.RateLimited)
