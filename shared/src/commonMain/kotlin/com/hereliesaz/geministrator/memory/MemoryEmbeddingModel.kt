package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.inference.LocalModelArtifactDescriptor
import com.hereliesaz.geministrator.inference.LocalModelArtifactKind
import com.hereliesaz.geministrator.inference.LocalModelLibrary
import com.hereliesaz.geministrator.inference.LocalModelSpecialistDescriptor

/**
 * The one on-device model of the memory layer: the vector model that links and groups memories by meaning. It is the stock
 * `sentence-transformers/all-MiniLM-L6-v2`, exported to int8 ONNX. No memory text is ever written by a model on the device.
 *
 * [RELEASE_TAG] and the asset's name are what the published release is called; the native core names the same file
 * (`rust/crates/aive-memory/src/recall/minilm.rs`).
 */
object MemoryEmbeddingModel {
    const val RELEASE_TAG: String = "memory-layer-epoch8"

    /** The stage the model serves. */
    val ROLE: MemoryMicroAgentRole = MemoryMicroAgentRole.AssociationLinker

    /** The archive installers download, verify by SHA-256 and extract; ONNX Runtime reads the extracted file, never the archive. */
    val artifact = LocalModelArtifactDescriptor(
        logicalArtifactId = "epoch8:08-association-linker:int8",
        foundationModelId = "sentence-transformers/all-MiniLM-L6-v2",
        releaseRepository = "HereLiesAz/aive",
        releaseTag = RELEASE_TAG,
        assetName = "haive-specialist_08_association_linker-onnx-epoch8.tar.gz",
        sha256 = "8b348793dcee8201c4519cd846944b460c47aa85cadb5d434bb84bb088e11273",
        format = "onnx",
        precision = "int8",
        kind = LocalModelArtifactKind.Standalone,
        capabilities = setOf("embedding"),
    )

    const val SPECIALIST_ID: String = "memory:association-linker"

    val library: LocalModelLibrary = LocalModelLibrary(
        listOf(LocalModelSpecialistDescriptor(specialistId = SPECIALIST_ID, standalone = artifact)),
    )

    /** The runtime spec. Its model id names the vector space stored with every vector, so changing it makes every stored vector foreign. */
    val spec: MemoryMicroAgentModelSpec = MemoryMicroAgentModelSpec(
        modelId = "$RELEASE_TAG/${ROLE.name}",
        quantization = "int8",
        maxInputItems = 8,
        maxInputChars = 6_000,
        maxOutputChars = 4_000,
        maxMutations = 48,
        requirements = MemoryModelRequirements.embeddings(),
        deployment = MemoryMicroAgentDeploymentManifest.portableOnnx(artifactId = artifact.logicalArtifactId, quantization = "int8"),
    )
}
