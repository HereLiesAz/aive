# Local memory inference

One memory model runs on the device: the vector model (all-MiniLM-L6-v2, int8 ONNX), behind the `AssociationLinker` role. It gives vectors to memories and tags. The other seven clerks (Sectioner, SalienceFilter, NounTagger, VerbTagger, PhraseSynthesizer, SummarySynthesizer, CategoryClassifier) are algorithms; a stage the keeper hands to a hosted model uses that model instead (`HostedMemoryGenerativeRuntime`).

No clerk infers contradiction, truth or conflict resolution. Reconciling is an ordinary agent's, after recall, and returns to memory by normal session banking.

What the vectors are used for, and what happens when the model is missing, is in [`VECTOR_STORES.md`](VECTOR_STORES.md).

## Installing

`MemoryModelInstaller` downloads the release asset into a staging folder, verifies its SHA-256, and moves it into place with a marker file. A failed download stays in staging, so a retry resumes. Older versions are removed.

## Choosing the processor

~~~text
OrtEmbeddingRuntime
  -> OrtHardwareCapabilityDetector   what the installed ONNX Runtime exposes
  -> MemoryComputeSelector           ranked attempts
  -> OrtMemorySessionManager         first session that accepts the model, cached
~~~

Acceleration is never required. Accelerators are tried in rank order, and ONNX Runtime's CPU is the last attempt unless the model disables CPU fallback. The reason for a fallback is recorded on the selected device's metadata.

`MemoryComputePreference` orders the attempts:

- `AUTO` (default): embeddings prefer NPU, then GPU; generation prefers GPU, then NPU.
- `HIGH_PERFORMANCE`: GPU, then NPU.
- `LOW_POWER`: NPU, integrated GPU, CPU, then discrete GPU. CPU still runs only after every accelerator has been tried.
- `CPU_ONLY`: never an accelerator.

A model can also restrict device types, preferred providers, dedicated memory and CPU fallback (`MemoryModelRequirements`).

Within a device type, providers are preferred in this order when they exist (`preferredExecutionProviders`):

| Platform | Providers |
| --- | --- |
| Android | NNAPI, QNN, WebGPU |
| Windows | WebGPU, DirectML, CUDA |
| macOS | CoreML, WebGPU |
| Linux | CUDA, WebGPU, ROCm, MIGraphX |

On Android 10 and up NNAPI's own CPU implementation is disabled, so its work is not mistaken for accelerated work. The session managers accept execution-provider plugin libraries (`providerLibraries`) and enumerate them like the rest.

## Session lifetime

A session is cached by model, path, compute preference, workload and provider options. The model is in RAM only while something is being embedded, and is loaded again on the device that ran it before. Runs take their processor's lane ([`SCHEDULING.md`](SCHEDULING.md)).

## Reporting what actually ran

`MemoryExecutionReport` separates configured from observed:

- `SessionConfigured`: a device was selected and the session was created. It claims nothing about where the graph ran.
- `ProfiledRun`: the first run was profiled, and the report names the providers that executed graph nodes, whether the CPU took any, and the accelerated fraction.

`isHardwareAccelerated` is true only when an observed non-CPU device ran nodes. Owning a GPU is not enough.

## Other work on the same session managers

Small text tasks routed to the device ([Agent Router](../Orchestration_layer.md)) use `SelectingOnDeviceTextGenerator`: LiteRT-LM first, then ONNX Runtime. The ONNX generators (`DesktopOnDeviceTextGenerator`, `AndroidOnDeviceTextGenerator`) run the released app-integration adapter on its shared base through these session managers. If either is missing or does not match, that runtime is unavailable and `adapterNote` says why.
