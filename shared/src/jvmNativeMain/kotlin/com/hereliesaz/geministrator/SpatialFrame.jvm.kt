package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.AntagonistStage
import uniffi.aive_ffi.FfiException
import uniffi.aive_ffi.FrameAssociationRecord
import uniffi.aive_ffi.FrameBodyRecord
import uniffi.aive_ffi.FrameBranchRecord
import uniffi.aive_ffi.FrameConnectionRecord
import uniffi.aive_ffi.FrameCordSource
import uniffi.aive_ffi.FrameLinkKind
import uniffi.aive_ffi.FrameTetherRecord
import uniffi.aive_ffi.PointRecord
import uniffi.aive_ffi.SporeRecord
import uniffi.aive_ffi.buildRenderFrame

private fun SpatialPoint.record() = PointRecord(x, y, z)

private fun knotNumber(knot: String?): UInt = when (knot) {
    TerrariumKnot.OnFailure.name -> 1u
    TerrariumKnot.OnAnyOutcome.name -> 2u
    else -> 0u
}

private fun FrameLinkKind.cordKind(): String = when (this) {
    FrameLinkKind.BURROWED -> "Burrowed"
    FrameLinkKind.ATTACKED -> "Attacked"
    FrameLinkKind.CONDITIONAL_FAILURE -> "ConditionalFailure"
    FrameLinkKind.CONDITIONAL_ANY -> "ConditionalAny"
    FrameLinkKind.TRANSFER -> "Transfer"
    FrameLinkKind.DEPENDENCY -> "Dependency"
}

internal actual fun spatialFrameParts(
    scene: SpatialHiveScene, branches: List<SpatialTissueBranch>, previewStrand: Pair<String, String>?, focus: SpatialPoint?,
): SpatialFrameParts {
    NativeCore.require()
    val bodies = listOf(scene.nucleus) + scene.creatures
    val spores = scene.memory.spores
    val associations = scene.memory.associations
    val frame = try {
        buildRenderFrame(
            bodies.map { FrameBodyRecord(it.id, it.position.record(), it.morphologySeed, it.form.ordinal.toUInt(), it.growth, it.genome?.tailSeed) },
            scene.connections.map { FrameConnectionRecord(it.from, it.to, knotNumber(it.knot), it.activeTransfer) },
            scene.attacked?.let { FrameTetherRecord(it.from, it.to, it.stage == AntagonistStage.Assessing) },
            previewStrand?.let { FrameTetherRecord(it.first, it.second, false) },
            branches.map { FrameBranchRecord(it.id, it.from.organismId, it.from.branchId, it.to.organismId, it.to.branchId) },
            spores.map { SporeRecord(it.id, it.weight, it.position.x, it.position.y, it.position.z) },
            associations.map { link ->
                // A generated strand is sent as its two ends; the native core seeds its wave from the association's id, which is the strand's own.
                val strand = link.points as? LazyHyphaPoints
                check(strand == null || strand.id == link.id) { "the strand of ${link.id} is made from ${strand?.id}" }
                FrameAssociationRecord(link.id, link.from, link.to, link.weight, strand?.from?.record(), strand?.to?.record())
            },
            focus?.record(),
            scene.workflowId,
            SPATIAL_MAX_SPORES.toUInt(),
            SPATIAL_MAX_ASSOCIATIONS.toUInt(),
        )
    } catch (refused: FfiException) {
        // The library loaded but refused a batch this code built: a mismatch between the two, named for the keeper like a library that did not load.
        throw NativeCoreUnavailable("the library 'aive_ffi' refused the world's frame (${refused.message}); rebuild it (docs/NATIVE-LIBRARIES.md)", refused)
    }
    val drawn = frame.spores.map { made ->
        val spore = spores[made.source.toInt()]
        SpatialRenderBody(spore.id, spore.position, made.seed, "Spore", spore.group.name, 0f, made.radius)
    }
    val cords = frame.cords.map { cord ->
        val source = cord.source.toInt()
        when (cord.from) {
            FrameCordSource.BRANCH -> branches[source].let { SpatialRenderCord(it.points, .065f, it.style.name) }
            FrameCordSource.LINK -> SpatialRenderCord(
                List(cord.points.size / 3) { SpatialPoint(cord.points[3 * it], cord.points[3 * it + 1], cord.points[3 * it + 2]) },
                cord.width, checkNotNull(cord.linkKind).cordKind(), startsAtTail = cord.startsAtTail,
            )
            FrameCordSource.MEMORY -> associations[source].let { link ->
                val seed = cord.hyphaSeed
                val from = cord.hyphaFrom
                val to = cord.hyphaTo
                val hypha = if (seed != null && from != null && to != null) SpatialHypha(SpatialPoint(from.x, from.y, from.z), SpatialPoint(to.x, to.y, to.z), seed) else null
                SpatialRenderCord(link.points, cord.width, "Memory", hypha = hypha)
            }
        }
    }
    return SpatialFrameParts(frame.radii, drawn, cords, frame.substrateSeed)
}
