# BitNet pre-adoption benchmark

This benchmark compares BitNet with a Qwen/ONNX specialist on one task before any BitNet family is adopted
([the gate review](../../docs/architecture/BITNET_B1_58_ADOPTION_BENCHMARK.md) turned it down on other grounds). It has not
been run. The app itself no longer uses the epoch-8 specialists; their release files are only the control here.

The control is the published INT8 Epoch-8 NounTagger
(`Qwen/Qwen2.5-0.5B-Instruct`, merged ONNX specialist). The candidate is Microsoft's native
`bitnet-b1.58-2B-4T` GGUF executed with a pinned `microsoft/BitNet` / bitnet.cpp revision.

The admission workload uses the same bounded JSON-oriented NounTagger contract Aive expects from a
memory micro-agent. It records JSON validity, required node-kind compliance, explicit-term recall,
artifact size, cold startup/task timing, and the runner environment.

This is deliberately a **pre-adoption** benchmark. Even if the candidate reaches quality parity,
Aive must not select it automatically while the in-repo BITCOS runtime only provides ternary
container/decode primitives and does not execute the full tokenizer/transformer architecture.
Android energy, thermals, and sustained on-device throughput also remain separate physical-device
acceptance gates.

`benchmark.py` writes the report to the path given by `--output` (it needs `--qwen-root`, `--bitnet-cli` and `--bitnet-model`). No workflow in this repository runs it: `multiplatform.yml` runs only its unit tests (`test_benchmark.py`). A measured rejection is a valid
benchmark result; the run fails only when the benchmark itself cannot execute.
