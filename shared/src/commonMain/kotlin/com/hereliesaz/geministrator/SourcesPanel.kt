package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * What the keeper can do about their Sources from inside the world: which are connected and which just failed and why, a key to
 * paste or replace, a switch, a disconnect. Null parts are what the platform cannot do (those controls are not drawn).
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

/** What a Source's row offers to mend it. Only what applies to its state now; a healthy, connected Source offers none. */
internal enum class SourceStep { Connect, AddKey, ReplaceKey, AddCredit }

/** The steps that apply to a Source: a way to connect one that is not, and for a connected one only what its last failure calls for. */
internal fun sourceSteps(
    entry: ProviderCatalogEntry, linked: Boolean, failure: ErrorKind?, canSaveKey: Boolean, canConnectFree: Boolean,
): List<SourceStep> = when {
    !linked && entry.keyOptional && canConnectFree -> listOf(SourceStep.Connect)
    !linked && takesKey(entry) && canSaveKey -> listOf(SourceStep.AddKey)
    linked && failure == ErrorKind.KeyRejected && takesKey(entry) && canSaveKey -> listOf(SourceStep.ReplaceKey)
    linked && failure == ErrorKind.OutOfCredit && entry.apiKeyUrl.startsWith("http") -> listOf(SourceStep.AddCredit)
    else -> emptyList()
}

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
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            HudCaption("Sources", Modifier.weight(1f))
            HudIconButton(HudGlyph.Close, "Close Sources", onClose, tag = "sources-close")
        }
        Column(
            Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            entries.forEach { entry -> SourceRow(entry, actions) }
        }
    }
}

@Composable
private fun SourceRow(entry: ProviderCatalogEntry, actions: SourcesActions) {
    val linked = entry.id in actions.linked
    val enabled = ProviderEnablement.isEnabled(entry.id)
    val failure = actions.failed[entry.id]
    val steps = sourceSteps(entry, linked, failure, actions.saveKey != null, actions.connectFree != null)
    var editing by remember(entry.id) { mutableStateOf(false) }
    var open by remember(entry.id) { mutableStateOf(false) }
    val uri = LocalUriHandler.current
    val canKey = actions.saveKey != null && takesKey(entry)
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).then(if (linked) Modifier.clickable { open = !open } else Modifier)) {
                Text(entry.displayName, style = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk))
                // Said only when something went wrong: a connected Source's state is its switch, a missing one's is its button.
                if (failure != null) Text(failureLabel(failure), style = hudCaps(10))
            }
            if (linked) HudSwitch(enabled, { ProviderEnablement.set(entry.id, it) }, "${entry.displayName} on", tag = "source-switch-${entry.id}")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            steps.forEach { step ->
                when (step) {
                    SourceStep.Connect -> HudAction("Connect", { actions.connectFree?.invoke(entry.id) }, glyph = HudGlyph.Link, tag = "source-connect-${entry.id}")
                    SourceStep.AddKey -> HudAction("Add a key", { editing = !editing }, glyph = HudGlyph.Link, tag = "source-key-${entry.id}")
                    SourceStep.ReplaceKey -> HudAction("Replace key", { editing = !editing }, glyph = HudGlyph.Link, tag = "source-key-${entry.id}")
                    SourceStep.AddCredit -> HudAction("Add credit", { runCatching { uri.openUri(entry.apiKeyUrl) } }, glyph = HudGlyph.Arrow, tag = "source-credit-${entry.id}")
                }
            }
            if (linked && open) {
                if (canKey && SourceStep.ReplaceKey !in steps) HudAction("Replace key", { editing = !editing }, glyph = HudGlyph.Link, tag = "source-key-${entry.id}")
                HudAction("Remove", {
                    ProviderEnablement.set(entry.id, true)
                    actions.disconnect(entry.id)
                    editing = false
                    open = false
                }, glyph = HudGlyph.Close, tag = "source-disconnect-${entry.id}")
            }
        }
        if (editing && actions.saveKey != null) KeyField(entry, actions.saveKey) { editing = false }
    }
}

/** A field for the key (hidden as it is typed, never kept past the row). Save is drawn once there is something to save. */
@Composable
private fun KeyField(entry: ProviderCatalogEntry, save: (String, String) -> Boolean, onSaved: () -> Unit) {
    var text by remember(entry.id) { mutableStateOf("") }
    var couldNotSave by remember(entry.id) { mutableStateOf(false) }
    val uri = LocalUriHandler.current
    val submit = {
        if (text.isNotBlank()) {
            if (save(entry.id, text.trim())) {
                text = ""
                onSaved()
            } else {
                couldNotSave = true
            }
        }
    }
    Column(Modifier.fillMaxWidth().padding(top = 2.dp)) {
        HudField(
            text, { text = it; couldNotSave = false }, entry.credentialLabel, entry.credentialLabel, hidden = true, onSend = submit,
            trailing = { if (text.isNotBlank()) HudIconButton(HudGlyph.Send, "Save key", submit, tag = "source-key-save-${entry.id}") },
        )
        if (couldNotSave) Text("This computer has no safe place to keep a key, so it was not saved.", style = hudCaps(10))
        if (entry.apiKeyUrl.startsWith("http")) HudAction("Get a key", { runCatching { uri.openUri(entry.apiKeyUrl) } }, glyph = HudGlyph.Arrow, tag = "source-site-${entry.id}")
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
