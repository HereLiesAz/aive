# BitNet pre-adoption benchmark

BitNet b1.58 is **not adopted**, and this benchmark has not been run. It would compare BitNet with a Qwen/ONNX specialist on one
task before any BitNet family is adopted. No BitNet model trained for the app's tasks exists, and nothing in the app runs
Microsoft's native BitNet weights: the in-repo [BITCOS](../../docs/architecture/BITCOS.md) runtime only provides ternary
container and decode primitives, not a tokenizer or transformer.

Microsoft's published speed and energy figures are not an answer either way: they compare its 2.4B model with full-precision models of
similar size, not with a 0.5B model trained for one task.

The control is the published INT8 Epoch-8 NounTagger (`Qwen/Qwen2.5-0.5B-Instruct`, merged ONNX specialist); the app itself
does not use it. The candidate is Microsoft's
[`bitnet-b1.58-2B-4T`](https://huggingface.co/microsoft/bitnet-b1.58-2B-4T-gguf) GGUF, run with a pinned
[`microsoft/BitNet`](https://github.com/microsoft/BitNet) (bitnet.cpp) revision.

The workload uses a bounded JSON-oriented NounTagger contract. It records JSON validity, required node-kind compliance,
explicit-term recall, artifact size, cold startup and task timing, and the runner environment. It does not measure Android energy,
thermals or sustained on-device throughput.

`benchmark.py` writes the report to the path given by `--output` (it needs `--qwen-root`, `--bitnet-cli` and `--bitnet-model`). No workflow in this repository runs it: `multiplatform.yml` runs only its unit tests (`test_benchmark.py`). A measured rejection is a valid
benchmark result; the run fails only when the benchmark itself cannot execute.
