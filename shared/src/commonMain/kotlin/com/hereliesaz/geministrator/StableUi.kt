package com.hereliesaz.geministrator

import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.puppet.PuppetFit

/** The stable as the keeper sees it (docs/Node-Creature-Genome.md, Breeds): who they hold, the one starter, who wears what. */
internal class StableActions(
    val stable: () -> Stable,
    val catalog: () -> BreedCatalog,
    val chooseStarter: (breedId: String) -> Unit,
    val assign: (roleId: String, key: String?) -> Unit,
)

internal val LocalStable = compositionLocalOf<StableActions?> { null }

/** One creature the keeper can pick: [key] is a breed id or a bred creature's id, [body] the breed whose body it wears, drawn as the world's own creature. */
internal data class StableCreature(val key: String, val name: String, val rarity: String, val body: String, val count: Int?)

/** Whether the keeper has yet to choose the first creature, and there is a catalog to choose from. */
internal fun needsStarter(stable: Stable, catalog: BreedCatalog): Boolean = stable.starter == null && catalog.starters.isNotEmpty()

/** The breeds offered as a first creature. */
internal fun starterChoices(catalog: BreedCatalog): List<StableCreature> =
    catalog.starters.map { StableCreature(it.id, it.name, it.rarity, it.id, null) }

/** Every creature the keeper holds, starter first; [StableCreature.count] is how many are free for an agent (null: without limit). */
internal fun heldCreatures(stable: Stable, catalog: BreedCatalog, forRole: RoleDefinitionId? = null): List<StableCreature> = stable.keys.map { key ->
    val body = stable.bodyOf(key)
    val breed = catalog[body]
    val bred = stable.bred.firstOrNull { it.id == key }
    val name = (breed?.name ?: body) + (bred?.let { " (bred, generation ${it.generation})" } ?: "")
    StableCreature(key, name, breed?.rarity.orEmpty(), body, stable.available(key, forRole))
}

/** A creature's 2D body, at rest: the rig its breed names. Nothing is drawn while it loads, or if it cannot be read. */
@Composable
internal fun CreatureRigView(slug: String, size: Dp, modifier: Modifier = Modifier) {
    val loaded = rememberCreatureRig(slug)
    val scratch = remember { Matrix() }
    Canvas(modifier.size(size)) {
        val rig = loaded ?: return@Canvas
        val pose = rig.compiled.newBuffer()
        rig.compiled.evaluate(rig.compiled.stateIndex("Ready"), 0f, pose)
        rig.compiled.draw(this, rig.atlas, pose, PuppetFit.of(rig.rig.canvas, this.size.width, this.size.height, CREATURE_RIG_CONTENT_SCALE), scratch)
    }
}

/** A row of creatures to pick from: the body, the name, how many are free, a check on the chosen one. */
@Composable
internal fun StableCreatureRow(creature: StableCreature, chosen: Boolean, enabled: Boolean, tag: String, onPick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(enabled = enabled, role = Role.RadioButton, onClick = onPick),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CreatureBodyView(creature.body, 52.dp)
        Column(Modifier.weight(1f)) {
            Text(creature.name, style = TextStyle(fontFamily = hudSerif(), fontSize = 18.sp, color = if (enabled) HudInk else HudDim), maxLines = 1)
            val line = listOfNotNull(creature.rarity.takeIf { it.isNotBlank() }, creature.count?.let { if (it == 0) "all in use" else "$it free" }).joinToString("  ·  ")
            if (line.isNotBlank()) Text(line.uppercase(), style = hudCaps(9), maxLines = 1)
        }
        if (chosen) Glyph(HudGlyph.Check, 16.dp)
    }
}
