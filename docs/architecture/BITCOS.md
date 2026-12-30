# BITCOS ternary model runtime

The Aive treats BITCOS as an experimental weight encoding for genuinely ternary models, not as a generic compressor for FP16, INT8, GGUF, or ONNX checkpoints.

The implementation is based on Intel researchers Evangelos Georganas, Alexander Heinecke, and Pradeep Dubey, *Breaking the 1.58-bit Barrier for Ternary LLMs* (arXiv:2609.16338, 2026).

The encoding, the `HBCS` container and the `aive-bitcos` converter are described in [`native/bitcos`](../../native/bitcos/README.md). It is lossless for already-ternary weights: The Aive does not convert ordinary Qwen/ONNX models to BITCOS by relabeling or compressing their bytes.

## Runtime architecture

~~~text
verified ternary checkpoint
        |
        v
aive-bitcos pack
        |
        v
HBCS v1 container
  - tensor directory
  - presence bitmaps
  - compact sign streams
  - optional fp16 scales
        |
        v
native/bitcos Rust runtime
  - validation
  - direct packed dot product
  - scalar portable decode
  - x86 BMI2/PDEP sign placement
        |
        +--> JNI --> Android
        |
        +--> JNI/resource extraction --> Desktop
        |
        v
LocalModelRuntimeCapabilities
  supportedWeightEncodings += bitcos-v1
  supportedPrecisions += ternary
        |
        v
LocalModelLibrary.plan(...)
~~~

The local-model planner requires explicit `bitcos-v1` support. A runtime that merely supports a model family or ternary precision cannot accidentally select a BITCOS artifact.

## CPU execution

### Portable path

The scalar decoder and direct dot-product path are the correctness baseline and work on Android ARM and every desktop target. The direct dot product walks only present weights and performs addition/subtraction against int8 activations; it does not need to create a persistent 2-bit tensor.

This is the required Android fallback.

### x86 BMI2

On x86-64 with BMI2, the decoder uses `PDEP` to scatter compact sign bits back into positions selected by each presence word. This matches the central sign-reconstruction operation described in the BITCOS paper.

`aive_bitcos_best_decode_backend` reports what runs: BMI2 or scalar. There is no AVX or NEON decode code.

### Not built

The engine validates, decodes and computes a dot product. It does not run a model, and it does not match the paper's throughput. Missing:

- AVX-512 FP16 grouped-scale matvec using mask registers and `PDEP`;
- AVX2 + VNNI INT8 contraction with grouped activation quantization;
- AArch64 NEON/SVE materialization or direct dot kernels;
- Intel Xe2/XeTLA implementation;
- architecture-specific transformer operators and tokenizer integration.

## Model-family compatibility

BITCOS is appropriate only when the underlying checkpoint is ternary. Candidate families include BitNet b1.58 and other ternary-native or ternary-quantized families whose actual released tensor semantics are known.

A released Aive BITCOS artifact must include:

- stable logical model identity;
- upstream/foundation identity;
- model-family format;
- `precision = ternary`;
- `weightEncoding = bitcos-v1`;
- SHA-256 release digest;
- tokenizer/config compatibility;
- group-size and scale semantics consistent with the source checkpoint.

No such artifact is published, so the app never selects BITCOS.
