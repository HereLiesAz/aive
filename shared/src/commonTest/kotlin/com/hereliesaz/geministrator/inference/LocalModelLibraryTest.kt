package com.hereliesaz.geministrator.inference

import com.hereliesaz.geministrator.memory.MemoryEmbeddingModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class LocalModelLibraryTest {
    private fun artifact(id: String, kind: LocalModelArtifactKind, format: String, precision: String, adapterId: String? = null) =
        LocalModelArtifactDescriptor(
            logicalArtifactId = id,
            foundationModelId = "test/base",
            releaseRepository = "HereLiesAz/aive",
            releaseTag = "test",
            assetName = "$id.tar.gz",
            sha256 = "2".repeat(64),
            format = format,
            precision = precision,
            kind = kind,
            adapterId = adapterId,
        )

    private val adaptable = LocalModelLibrary(
        listOf(
            LocalModelSpecialistDescriptor(
                specialistId = "adaptable",
                sharedBaseVariants = listOf(artifact("base:fp16", LocalModelArtifactKind.SharedBase, "onnx", "fp16")),
                mergedVariants = listOf(
                    artifact("merged:fp16", LocalModelArtifactKind.MergedModel, "onnx", "fp16"),
                    artifact("merged:int8", LocalModelArtifactKind.MergedModel, "onnx", "int8"),
                ),
                adapter = artifact("lora", LocalModelArtifactKind.Adapter, "peft", "fp16", adapterId = "test/lora:1"),
            ),
        ),
    )

    @Test
    fun theVectorModelIsTheOnlyMemoryModel() {
        assertEquals(listOf(MemoryEmbeddingModel.artifact), MemoryEmbeddingModel.library.allArtifacts().toList())
        assertTrue(MemoryEmbeddingModel.artifact.sha256.matches(Regex("[0-9a-f]{64}")))
    }

    @Test
    fun adapterCapableRuntimeUsesOneSharedBaseAndVersionedAdapter() {
        val plan = adaptable.plan(
            specialistId = "adaptable",
            runtime = LocalModelRuntimeCapabilities(
                runtimeId = "adapter-runtime",
                supportedFormats = setOf("onnx", "peft"),
                supportedPrecisions = setOf("fp16"),
                supportsSharedBaseAdapters = true,
            ),
            preferredPrecisions = listOf("fp16"),
        )

        val adapterPlan = assertIs<LocalModelLoadPlan.SharedBaseAdapter>(plan)
        assertEquals("base:fp16", adapterPlan.base.logicalArtifactId)
        assertEquals("lora", adapterPlan.adapter.logicalArtifactId)
    }

    @Test
    fun runtimeWithoutAdaptersFallsBackToTheMergedInt8Model() {
        val plan = adaptable.plan(
            specialistId = "adaptable",
            runtime = LocalModelRuntimeCapabilities(
                runtimeId = "android-onnx",
                supportedFormats = setOf("onnx"),
                supportedPrecisions = setOf("int8"),
                supportsSharedBaseAdapters = false,
            ),
        )

        assertEquals("merged:int8", assertIs<LocalModelLoadPlan.MergedModel>(plan).model.logicalArtifactId)
    }

    @Test
    fun associationEmbeddingUsesStandaloneArtifact() {
        val plan = MemoryEmbeddingModel.library.plan(
            specialistId = MemoryEmbeddingModel.SPECIALIST_ID,
            runtime = LocalModelRuntimeCapabilities(
                runtimeId = "android-onnx",
                supportedFormats = setOf("onnx"),
                supportedPrecisions = setOf("int8"),
            ),
        )

        val standalone = assertIs<LocalModelLoadPlan.Standalone>(plan)
        assertEquals("epoch8:08-association-linker:int8", standalone.model.logicalArtifactId)
    }

    @Test
    fun bootstrapRegistersLibraryIntoInferenceModelRegistry() = runBlocking {
        val delegate = BlueprintCompoundInferenceFabric()
        val bootstrapped = delegate.withLocalModelLibrary(MemoryEmbeddingModel.library)

        val models = bootstrapped.modelRegistry.all()
        val embedder = bootstrapped.modelRegistry.get(MemoryEmbeddingModel.artifact.logicalArtifactId)

        assertEquals(MemoryEmbeddingModel.library.allArtifacts().size, models.size)
        assertNotNull(embedder)
        assertEquals("sentence-transformers/all-MiniLM-L6-v2", embedder.baseModelId)
        assertEquals("int8", embedder.precision)
        assertEquals("onnx", embedder.backend)
        assertTrue("local-model" in embedder.capabilities)
    }
    @Test
    fun bitcosArtifactRequiresExplicitRuntimeEncodingSupport() {
        val bitcos = LocalModelArtifactDescriptor(
            logicalArtifactId = "test:ternary:bitcos",
            foundationModelId = "test/ternary",
            releaseRepository = "HereLiesAz/aive",
            releaseTag = "test",
            assetName = "test.bitcos",
            sha256 = "0".repeat(64),
            format = "bitnet",
            precision = TERNARY_PRECISION,
            weightEncoding = BITCOS_WEIGHT_ENCODING,
            kind = LocalModelArtifactKind.MergedModel,
        )
        val fallback = LocalModelArtifactDescriptor(
            logicalArtifactId = "test:int8:onnx",
            foundationModelId = "test/ternary",
            releaseRepository = "HereLiesAz/aive",
            releaseTag = "test",
            assetName = "test.onnx",
            sha256 = "1".repeat(64),
            format = "onnx",
            precision = "int8",
            kind = LocalModelArtifactKind.MergedModel,
        )
        val library = LocalModelLibrary(
            listOf(
                LocalModelSpecialistDescriptor(
                    specialistId = "test-specialist",
                    mergedVariants = listOf(bitcos, fallback),
                ),
            ),
        )

        val unproven = library.plan(
            specialistId = "test-specialist",
            runtime = LocalModelRuntimeCapabilities(
                runtimeId = "runtime-without-bitcos",
                supportedFormats = setOf("bitnet", "onnx"),
                supportedPrecisions = setOf(TERNARY_PRECISION, "int8"),
            ),
            preferredPrecisions = listOf(TERNARY_PRECISION, "int8"),
        )
        assertEquals(
            "test:int8:onnx",
            assertIs<LocalModelLoadPlan.MergedModel>(unproven).model.logicalArtifactId,
        )

        val proven = library.plan(
            specialistId = "test-specialist",
            runtime = LocalModelRuntimeCapabilities(
                runtimeId = "runtime-with-bitcos",
                supportedFormats = setOf("bitnet", "onnx"),
                supportedPrecisions = setOf(TERNARY_PRECISION, "int8"),
                supportedWeightEncodings = setOf(BITCOS_WEIGHT_ENCODING),
            ),
            preferredPrecisions = listOf(TERNARY_PRECISION, "int8"),
        )
        val selected = assertIs<LocalModelLoadPlan.MergedModel>(proven).model
        assertEquals("test:ternary:bitcos", selected.logicalArtifactId)
        assertEquals(BITCOS_WEIGHT_ENCODING, selected.weightEncoding)
        assertTrue(
            "weight-encoding:$BITCOS_WEIGHT_ENCODING" in
                selected.toInferenceModelDescriptor().capabilities,
        )
    }

}
