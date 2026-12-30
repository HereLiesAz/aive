package com.hereliesaz.geministrator

import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.hereliesaz.geministrator.resources.Res
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import com.hereliesaz.geministrator.resources.ref_show
import com.hereliesaz.geministrator.resources.ref_open
import com.hereliesaz.geministrator.resources.ref_go_to
import com.hereliesaz.geministrator.resources.ref_open_in_memory

/**
 * Something the interface's words can name that is somewhere else in the app. Any text that names one is a link to it
 * ([RefText]); [RefNavigator] is the one place that knows where each kind goes, so a screen never decides that itself.
 * A kind whose destination does not exist yet is not here: see docs/Navigation-Map.md, "References".
 */
internal sealed interface Ref {
    /** A creature in the hive, by its id: selects it and shows its card. */
    data class Creature(val id: String) : Ref

    /** A memory note, by its id in the world: opens the note and takes the camera to it. */
    data class Note(val id: String) : Ref

    /** The hive itself, the top breadcrumb: shuts whatever place panel is open so the world shows. */
    data object Hive : Ref

    /** A place on the rail (Swarm, Train, Memory, Evolve). */
    data class Place(val place: HudPlace) : Ref

    /** One page of the Memory place (its models, engines, habits, write, banks, backup, queue or agents' notes): where every memory control lives, so a link to one goes here and never draws its own copy. */
    data class MemorySection(val section: SettingsSection) : Ref
}

/** The words a screen reader says for a tap on a reference: a resource that takes the name the text showed. */
internal fun Ref.clickLabel(): StringResource = when (this) {
    is Ref.Creature -> Res.string.ref_show
    is Ref.Note -> Res.string.ref_open
    is Ref.Place, Ref.Hive -> Res.string.ref_go_to
    is Ref.MemorySection -> Res.string.ref_open_in_memory
}

/**
 * Routes a [Ref] to where it lives. The destinations are set by whoever owns them (the world sets places, the hive field
 * sets creatures and notes), so a reference tapped where its destination is not drawn (no field yet) reports false and
 * does nothing, rather than guessing.
 */
internal class RefNavigator {
    var creature: ((String) -> Unit)? = null
    var note: ((String) -> Unit)? = null
    var place: ((HudPlace) -> Unit)? = null
    var memory: ((SettingsSection) -> Unit)? = null
    var home: (() -> Unit)? = null

    /** Follows [ref]; false when nothing is wired to take it. */
    fun go(ref: Ref): Boolean {
        when (ref) {
            is Ref.Creature -> creature?.invoke(ref.id)
            is Ref.Note -> note?.invoke(ref.id)
            is Ref.Place -> place?.invoke(ref.place)
            is Ref.MemorySection -> memory?.invoke(ref.section)
            Ref.Hive -> home?.invoke()
        } ?: return false
        return true
    }
}

internal val LocalRefNavigator = compositionLocalOf<RefNavigator?> { null }

/**
 * Text that names [ref]: bold, and a button that goes there. Outside a world (no [RefNavigator]) it is plain bold text,
 * so a preview or a test of one screen still draws.
 */
@Composable
internal fun RefText(
    text: String, ref: Ref, style: TextStyle, modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE, overflow: TextOverflow = TextOverflow.Clip, afterGo: () -> Unit = {},
) {
    val nav = LocalRefNavigator.current
    val bold = style.copy(fontWeight = FontWeight.Bold)
    if (nav == null) { Text(text, style = bold, modifier = modifier, maxLines = maxLines, overflow = overflow); return }
    Text(
        text, style = bold.copy(textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline), maxLines = maxLines, overflow = overflow,
        modifier = modifier.tappable({ if (nav.go(ref)) afterGo() }, label = stringResource(ref.clickLabel(), text)),
    )
}
