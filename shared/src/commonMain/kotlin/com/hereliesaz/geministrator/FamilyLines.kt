package com.hereliesaz.geministrator

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.keeperName
import com.hereliesaz.geministrator.queen.askQueenRules
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.family_differs
import com.hereliesaz.geministrator.resources.family_differs_abilities
import com.hereliesaz.geministrator.resources.family_differs_authority
import com.hereliesaz.geministrator.resources.family_differs_instructions
import com.hereliesaz.geministrator.resources.family_differs_source
import com.hereliesaz.geministrator.resources.family_differs_surfaces
import com.hereliesaz.geministrator.resources.family_differs_tools
import com.hereliesaz.geministrator.resources.family_differs_your_instructions
import com.hereliesaz.geministrator.resources.family_follow
import com.hereliesaz.geministrator.resources.family_founder
import com.hereliesaz.geministrator.resources.family_generations_back
import com.hereliesaz.geministrator.resources.family_gone
import com.hereliesaz.geministrator.resources.family_in_common
import com.hereliesaz.geministrator.resources.family_lead
import com.hereliesaz.geministrator.resources.family_memories
import com.hereliesaz.geministrator.resources.family_model
import com.hereliesaz.geministrator.resources.family_no_tool_limit
import com.hereliesaz.geministrator.resources.family_parents
import com.hereliesaz.geministrator.resources.family_same
import com.hereliesaz.geministrator.resources.family_share
import com.hereliesaz.geministrator.resources.family_source
import com.hereliesaz.geministrator.resources.family_unknown
import com.hereliesaz.geministrator.resources.places_child_authority
import com.hereliesaz.geministrator.resources.places_child_tools
import com.hereliesaz.geministrator.resources.world_evolve_of
import com.hereliesaz.geministrator.workflow.improvement.Descent
import kotlinx.serialization.Serializable
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

// Who descends from whom: every creature that was born, its parents and how alike they were at its birth, and how a child of
// one parent stands against it now. The reading of the record is in Rust (`evolution.family`); this only words it.

/** A creature as it is set up now, with what two relatives can be told apart by. */
@Serializable
private data class FamilyCreature(
    val id: String,
    val parents: List<String>,
    val instructions: String,
    val keeperInstructions: String,
    val authorities: List<String>,
    val tools: List<String>,
    val source: String?,
    val capabilities: List<String>,
    val surfaces: List<String>,
)

@Serializable
private data class FamilyAsk(val births: List<Descent>, val creatures: List<FamilyCreature>)

/** The genes two parents both carried at a birth, by kind. */
@Serializable
internal data class FamilyCommon(
    val sources: List<String> = emptyList(),
    val models: List<String> = emptyList(),
    val authorities: List<String> = emptyList(),
    val tools: List<String> = emptyList(),
    val unrestricted: Boolean = false,
    val memories: List<String> = emptyList(),
)

@Serializable
internal data class FamilyPair(val a: String, val b: String, val share: Int, val common: FamilyCommon = FamilyCommon())

/** One thing two creatures can be set up differently in; the names are the core's. */
@Serializable
internal enum class FamilyDifference { Instructions, YourInstructions, Authority, Tools, Source, Abilities, Surfaces }

/** How a child of one parent stands now against [from]; no difference means set up the same. */
@Serializable
internal data class FamilyDrift(val from: String, val differs: List<FamilyDifference> = emptyList())

/** A creature that was born; [line] is who it comes from by generations back, its parents first. */
@Serializable
internal data class FamilyMember(
    val id: String,
    val parents: List<String>,
    val pairs: List<FamilyPair> = emptyList(),
    val line: List<List<String>> = emptyList(),
    val drift: List<FamilyDrift> = emptyList(),
)

/** Everyone born, newest first, and the name of every creature there is. */
internal data class FamilyBook(val members: List<FamilyMember> = emptyList(), val names: Map<String, String> = emptyMap())

/** The record of [births] read against the creatures as [roles] has them now. */
internal fun familyBook(births: List<Descent>, roles: Collection<RoleDefinition>): FamilyBook {
    if (births.isEmpty() && roles.none { it.parents.isNotEmpty() }) return FamilyBook()
    val creatures = roles.map { role ->
        FamilyCreature(
            id = role.id.value,
            parents = role.parents.map { it.value },
            instructions = role.instructions,
            keeperInstructions = role.keeperInstructions,
            authorities = role.authorities.map { it.name },
            tools = role.toolCeiling,
            source = role.preferredProviderId?.value,
            capabilities = role.capabilitiesRequired.map { it.name },
            surfaces = role.surfaces.map { it.toString() },
        )
    }
    val members: List<FamilyMember> = askQueenRules("evolution.family", FamilyAsk(births, creatures))
    return FamilyBook(members, toldApart(roles.associate { it.id.value to it.keeperName() }, members))
}

/** [names] with a number after each born creature's name that another shares, the oldest 1, so a line can be read. */
internal fun toldApart(names: Map<String, String>, members: List<FamilyMember>): Map<String, String> {
    val shared = names.values.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
    val counted = mutableMapOf<String, Int>()
    val told = names.toMutableMap()
    for (member in members.asReversed()) {
        val name = names[member.id]?.takeIf { it in shared } ?: continue
        val number = (counted[name] ?: 0) + 1
        counted[name] = number
        told[member.id] = "$name $number"
    }
    return told
}

/** The list of everyone born; following one's line opens the generations behind it. */
@Composable
internal fun FamilyLines(book: FamilyBook) {
    var followed by remember { mutableStateOf<String?>(null) }
    val of = book.members.firstOrNull { it.id == followed }
    val gone = stringResource(Res.string.family_gone)
    val name: (String) -> String = { book.names[it] ?: gone }
    if (of == null) {
        Text(stringResource(Res.string.family_lead), style = deviceDim)
        for (member in book.members) SectionItem {
            FamilyEntry(member, name)
            HudAction(stringResource(Res.string.family_follow), { followed = member.id }, tag = "family-follow-${member.id}")
        }
    } else {
        PageHeader(name(of.id), tag = "family-back") { followed = null }
        SectionItem { FamilyEntry(of, name) }
        val born = book.members.associateBy { it.id }
        of.line.forEachIndexed { index, generation ->
            SectionHeader(
                if (index == 0) stringResource(Res.string.family_parents)
                else stringResource(Res.string.family_generations_back, index + 1),
            )
            for (id in generation) SectionItem {
                val member = born[id]
                if (member != null) {
                    FamilyEntry(member, name)
                } else {
                    Text(name(id), style = familyName())
                    if (id in book.names) Text(stringResource(Res.string.family_founder), style = deviceDim)
                }
            }
        }
    }
}

@Composable
private fun familyName(): TextStyle = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk)

@Composable
private fun FamilyEntry(member: FamilyMember, name: (String) -> String) {
    Text(name(member.id), style = familyName())
    Text(stringResource(Res.string.world_evolve_of, member.parents.map(name).joinToString(" · ")), style = deviceDim)
    if (member.parents.size > 1 && member.pairs.isEmpty()) Text(stringResource(Res.string.family_unknown), style = deviceDim)
    for (pair in member.pairs) {
        Text(stringResource(Res.string.family_share, name(pair.a), name(pair.b), pair.share), style = deviceDim)
        val common = pair.common
        Text(stringResource(Res.string.family_in_common), style = hudCaps(9))
        FamilyGene(Res.string.family_source, common.sources.map { sourceNameOf(it) })
        FamilyGene(Res.string.family_model, common.models)
        FamilyGene(Res.string.places_child_authority, common.authorities.map { it.replace(Regex("(?<=[a-z])(?=[A-Z])"), " ") })
        FamilyGene(Res.string.places_child_tools, common.tools)
        if (common.unrestricted) Text(stringResource(Res.string.family_no_tool_limit), style = hudCaps(9))
        FamilyGene(Res.string.family_memories, common.memories.map(name))
    }
    for (drift in member.drift) {
        val words = drift.differs.map { stringResource(it.words()) }
        Text(
            if (words.isEmpty()) stringResource(Res.string.family_same, name(drift.from))
            else stringResource(Res.string.family_differs, name(drift.from), words.joinToString(", ")),
            style = deviceDim,
        )
    }
}

@Composable
private fun FamilyGene(label: StringResource, values: List<String>) {
    if (values.isEmpty()) return
    val listed = values.joinToString(", ")
    Text("${stringResource(label)}: $listed", style = hudCaps(9))
}

private fun FamilyDifference.words(): StringResource = when (this) {
    FamilyDifference.Instructions -> Res.string.family_differs_instructions
    FamilyDifference.YourInstructions -> Res.string.family_differs_your_instructions
    FamilyDifference.Authority -> Res.string.family_differs_authority
    FamilyDifference.Tools -> Res.string.family_differs_tools
    FamilyDifference.Source -> Res.string.family_differs_source
    FamilyDifference.Abilities -> Res.string.family_differs_abilities
    FamilyDifference.Surfaces -> Res.string.family_differs_surfaces
}
