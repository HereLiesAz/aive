package com.hereliesaz.geministrator.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MemoryEpoch8ModelCatalogTest {
    @Test
    fun installsOnlyTheEmbeddingLinkerAndReleasedClerks() {
        val released = MemoryClerkCatalog.parse(MemoryClerkCatalog.RELEASED).keys
        val bundles = MemoryEpoch8ModelCatalog.all
        // In role order: the Summary Synthesizer's stage comes before the linker's.
        assertEquals(
            listOf(MemoryMicroAgentRole.SummarySynthesizer, MemoryMicroAgentRole.AssociationLinker),
            bundles.map { it.role },
        )
        assertEquals(
            released,
            bundles.filter { it.role != MemoryMicroAgentRole.AssociationLinker }
                .mapTo(hashSetOf()) { MemoryClerkCatalog.specialistId(it.role) },
        )
        assertTrue(bundles.all { it.releaseAssetSha256.matches(Regex("[0-9a-f]{64}")) })
        assertEquals(
            "haive-specialist_08_association_linker-onnx-epoch8.tar.gz",
            MemoryEpoch8ModelCatalog.bundleFor(MemoryMicroAgentRole.AssociationLinker)?.releaseAssetName,
        )
    }

    @Test
    fun theEpoch8ProductionArtifactIsTheFp16ExportBecauseInt8DoesNotLoad() {
        val summary = MemoryEpoch8LocalModelLibrary.productionArtifactFor(MemoryMicroAgentRole.SummarySynthesizer)
        assertEquals("haive-specialist_06_summary_synthesizer-fp16-epoch8.tar.gz", summary.assetName)
        assertEquals("a2e42c5320462b38f719aef430902ff5d55ff0a4393fca48c2fcde757b7e76ca", summary.sha256)
        assertEquals("fp16", summary.precision)
        // The embedding linker is a standalone export, unchanged.
        assertEquals(
            "haive-specialist_08_association_linker-onnx-epoch8.tar.gz",
            MemoryEpoch8LocalModelLibrary.productionArtifactFor(MemoryMicroAgentRole.AssociationLinker).assetName,
        )
    }

    @Test
    fun theSummarySynthesizerIsTheOneReleasedClerkAndItsFp16ExportMatchesTheLibrary() {
        assertEquals(setOf("memory:summary-synthesizer"), MemoryClerkCatalog.parse(MemoryClerkCatalog.RELEASED).keys)
        val bundle = assertNotNull(MemoryEpoch8ModelCatalog.bundleFor(MemoryMicroAgentRole.SummarySynthesizer))
        val library = MemoryEpoch8LocalModelLibrary.productionArtifactFor(MemoryMicroAgentRole.SummarySynthesizer)
        assertEquals(library.assetName, bundle.releaseAssetName)
        assertEquals(library.sha256, bundle.releaseAssetSha256)
        assertEquals(library.releaseTag, bundle.releaseTag)
        assertEquals("fp16", bundle.quantization)
        assertNull(bundle.adapter)
        assertTrue(bundle.downloadUrl.endsWith("/memory-layer-epoch8/haive-specialist_06_summary_synthesizer-fp16-epoch8.tar.gz"))
        MemoryMicroAgentRole.entries
            .filter { it != MemoryMicroAgentRole.SummarySynthesizer && it != MemoryMicroAgentRole.AssociationLinker }
            .forEach { assertNull(MemoryEpoch8ModelCatalog.bundleFor(it), it.name) }
    }

    @Test
    fun aReleaseNamingBothMergedBuildsPrefersInt8AndOneNamingOnlyFp16RunsThat() {
        fun merged(precision: String, tag: String) =
            """{"logicalArtifactId":"memory:x:$precision","foundationModelId":"Qwen/Qwen2.5-0.5B-Instruct","releaseRepository":"HereLiesAz/aive","releaseTag":"$tag","assetName":"x-$precision.tar.gz","sha256":"${"d".repeat(64)}","format":"onnx","precision":"$precision","kind":"MergedModel"}"""
        val both = """{"specialists":[{"specialistId":"memory:sectioner","mergedVariants":[${merged("fp16", "t16")},${merged("int8", "t8")}]}]}"""
        assertEquals("t8", MemoryClerkCatalog.released(MemoryMicroAgentRole.Sectioner, both)?.model?.releaseTag)
        val fp16 = """{"specialists":[{"specialistId":"memory:sectioner","mergedVariants":[${merged("fp16", "t16")}]}]}"""
        assertEquals("t16", MemoryClerkCatalog.released(MemoryMicroAgentRole.Sectioner, fp16)?.model?.releaseTag)
    }

    @Test
    fun unreleasedClerksHaveNoBundleButStillAModelSpec() {
        MemoryMicroAgentRole.entries.forEach { role ->
            val spec = MemoryEpoch8ModelCatalog.modelSpec(role)
            val expected = if (role == MemoryMicroAgentRole.AssociationLinker) {
                MemoryInferenceWorkload.Embedding
            } else {
                MemoryInferenceWorkload.AutoregressiveGeneration
            }
            assertEquals(expected, spec.requirements.workload)
            assertTrue(spec.deployment.supportsAllAivePlatforms())
            assertEquals(MemoryEpoch8ModelCatalog.LOCAL_MAX_INPUT_ITEMS, spec.maxInputItems)
        }
    }

    @Test
    fun clerkCatalogReadsMergedInt8Models() {
        val catalog = """{"specialists":[{"specialistId":"memory:salience-filter","mergedVariants":[{"logicalArtifactId":"memory:clerks:v1:int8","foundationModelId":"Qwen/Qwen2.5-0.5B-Instruct","releaseRepository":"HereLiesAz/aive","releaseTag":"memory-clerks-v1","assetName":"aive-memory-clerks-int8.tar.gz","sha256":"${"c".repeat(64)}","format":"onnx","precision":"int8","kind":"MergedModel"}]}]}"""
        val release = assertNotNull(MemoryClerkCatalog.released(MemoryMicroAgentRole.SalienceFilter, catalog))
        assertEquals("memory-clerks-v1", release.model.releaseTag)
        assertNull(release.adapter)
        assertNull(MemoryClerkCatalog.released(MemoryMicroAgentRole.Sectioner, catalog))
    }

    @Test
    fun clerkCatalogPrefersAnAdapterOnTheSharedBase() {
        val base = """{"logicalArtifactId":"memory:base:v1:int8","foundationModelId":"Qwen/Qwen2.5-0.5B-Instruct","releaseRepository":"HereLiesAz/aive","releaseTag":"memory-base-v1","assetName":"aive-memory-base-int8.tar.gz","sha256":"${"a".repeat(64)}","format":"onnx","precision":"int8","kind":"SharedBase"}"""
        val adapter = """{"logicalArtifactId":"memory:sectioner:lora:v1","foundationModelId":"Qwen/Qwen2.5-0.5B-Instruct","releaseRepository":"HereLiesAz/aive","releaseTag":"memory-sectioner-v1","assetName":"aive-memory-sectioner-lora-v1.safetensors","sha256":"${"b".repeat(64)}","format":"safetensors","precision":"fp16","kind":"Adapter","adapterId":"sectioner-v1"}"""
        val merged = """{"logicalArtifactId":"memory:clerks:v1:int8","foundationModelId":"Qwen/Qwen2.5-0.5B-Instruct","releaseRepository":"HereLiesAz/aive","releaseTag":"memory-clerks-v1","assetName":"aive-memory-clerks-int8.tar.gz","sha256":"${"c".repeat(64)}","format":"onnx","precision":"int8","kind":"MergedModel"}"""
        val catalog = """{"specialists":[{"specialistId":"memory:sectioner","mergedVariants":[$merged],"sharedBaseVariants":[$base],"adapter":$adapter}]}"""

        val release = assertNotNull(MemoryClerkCatalog.released(MemoryMicroAgentRole.Sectioner, catalog))

        assertEquals("memory:base:v1:int8", release.model.logicalArtifactId)
        assertEquals("aive-memory-sectioner-lora-v1.safetensors", release.adapter?.assetName)
    }
}
