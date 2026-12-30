# On-device LiteRT-LM models in The Aive: LFM3 and Qwen3

How The Aive runs Liquid AI's LFM3 models and Alibaba's Qwen3 inside the app, and what is not built. Model facts and prices are from the model cards and Liquid's API
docs, read 2026-11-22. None of this has been run on a device.

## The models

| Model | What | On-device file (LiteRT-LM) | Size | Context |
| --- | --- | --- | --- | --- |
| `LiquidAI/LFM3-1.7B` | text, 16 languages | `litert-community/LFM3-1.7B-LiteRT`, `LFM3-1.7B_mixed_int4_ekv2048.litertlm` | 1,441,620,928 B | 2,048 (a 4,096 file exists) |
| `LiquidAI/LFM3-VL-2B` | text + one image | `litert-community/LFM3-VL-2B-LiteRT`, `LFM3-VL-2B_int4.litertlm` | 2,071,658,496 B | 2,048 |

Both need LiteRT-LM 0.19 or newer (the app is on 0.20.0, `gradle/libs.versions.toml`) and are licensed under the LFM Open License v1.0, which does not allow
commercial use by an organisation with annual revenue of 10 million US dollars or more. Both think in a `<think>` block by
default. Liquid says they are not meant for agentic coding or complex multi-step reasoning. Known runtime problems (from the
cards): one `Engine` per conversation (LiteRT-LM issue 3165: a short-convolution state carries over), a failed oversize message
poisons the conversation, and the mixed int4 text file sometimes writes a stray `</think>` even with thinking off.

## Qwen3 (`docs/azphalt-packages/qwen3-0-6b`, `qwen3-1-7b`, `qwen3-4b`)

Three sizes under the Apache License 2.0, so nothing has to be accepted. Read from the Hub on 2026-12-30:

| Package | On-device file (LiteRT-LM) | Size | Free memory asked for |
| --- | --- | --- | --- |
| `qwen3-0-6b` | `litert-community/Qwen3-0.6B`, `Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm` | 343,490,560 B | 2 GB |
| `qwen3-1-7b` | `litert-community/Qwen3-1.7B`, `Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm` | 977,184,032 B | 3 GB |
| `qwen3-4b` | `litert-community/Qwen3-4B`, `qwen3_4b_mixed_int4.litertlm` | 2,272,935,936 B | 5 GB |

Each has a 4,096-token context and answers without thinking first (`thinking: false`): a Qwen3 thought is often longer than the 1,024 tokens one answer may have.
The memory for 1.7B is above the 2,523 MB its card measured; the other two are estimates.

They need no downloaded program: the runtime is in the app, so they run in the Google Play build too, on a phone and on a computer.

`Qwen3ChatPrompt` writes the format as the model's own template does (`Qwen3ChatPromptTest` pins it against output of that template). It is marked like LFM3's, but
a tool is an OpenAI-style function object, a call is a JSON object inside `<tool_call>`, and results go back in a `user` turn. A package names its format in `params`:
`chatFormat: "lfm3"` with `toolFormat: "lfm3-xml"`, or `"qwen3"` with `"hermes-json"` (`LocalChatFormat`). Another format is not offered as a mind.

## The chat format (`shared/.../providers/lfm`)

ChatML-shaped, with the model's own tags:

~~~
<|im_start|>system
Be brief.

<tools>
{"name": "get_weather", "description": "...", "parameters": {...}}
</tools><|im_end|>
<|im_start|>user
Weather in Paris?<|im_end|>
<|im_start|>assistant
<think>
~~~

The model answers a tool request with XML (Liquid: "a superset of qwen3_coder"):

~~~
<tool_call>
<function=get_weather>
<parameter=city>
Paris
</parameter>
</function>
</tool_call>
~~~

and the result goes back as a `tool` turn holding `<tool_response>\n...\n</tool_response>`.

`LfmChatPrompt` writes this exactly as the model's `chat_template.jinja` does (`LfmChatPromptTest` pins it against output of
that template run through Jinja, nine cases). `LfmToolCallParser` reads the model's output: thought, text and calls, tolerant of
cut-off calls and a stray `</think>`, with `argumentsJson` typing the all-text values by the tool's JSON Schema.

## GGUF packages (`docs/azphalt-packages/lfm3-1-7b-gguf-q4km`, `lfm3-1-7b-gguf-qad-q4`)

The same model as a GGUF file, for llama.cpp: `Q4_K_M` (1.1 GB) and Liquid's quantisation-aware-distilled `QAD-Q4_0` (1.05 GB), each its own package so
installing one does not pull the other. Each is a model asset of type `gguf`, pinned to a commit of `LiquidAI/LFM3-1.7B-GGUF` by https URL, SHA-256 and
exact size, with the same licence file as the LiteRT-LM packages. The installer accepts the type, checks that every `.gguf` file starts with the
format's magic bytes, and keeps it. **Evolve > Store > Installed lists a GGUF package with "Run on this device"**, which starts llama.cpp's server (on a phone from the
Linux runtime, where Termux's `llama-cpp` is upstream v1.1.0, which knows the `lfm3` architecture; on a computer its own) and lists it as a free Source of your
own: see [Local-GGUF.md](Local-GGUF.md).

## The LiteRT-LM packages (`docs/azphalt-packages/lfm3-1-7b`, `lfm3-vl-2b`)

Two `kind: "asset"` packages, each one remote `.litertlm` pinned by Hugging Face commit, exact size and SHA-256 (the Hub's
LFS ids), with the licence file shipped and its terms in `modelLicense`. `tools/azp/build.mjs` packs and verifies them like
the workflow packages (unsigned; signing is central). The installer (Android and desktop) accepts a `model` asset with
`requirements.runtime: "litert-lm"` or a `*.litertlm` file, checks the `LITERTLM` header and registers the backend
`litertlm-android` or `litertlm-desktop`. The keeper reads the licence before installing, and installing accepts one that is not freely commercial.

The keeper installs them from Evolve › Store: `StoreSection` prepares a model package (`prepareModelInstall`) and installs it on the
keeper's word. The list there is `azphalt.store`'s, which is remote; publishing and signing happen outside this repository.

## A creature's mind

A store-installed model can be linked as a provider and chosen as a creature's mind. Nothing about it is special-cased in
the run loop: it is a `ToolCallingTextGenerationApi` (`LfmLocalChatApi`), so `TextLlmProvider` and the shared `McpToolLoop` drive it
like any hosted model.

- **Install:** after the package is verified and registered, `InstalledLocalLlms` records the model (`providerId`
  `local:<packageId>`, the `.litertlm` path, and its `LfmModelProfile` read from the package's `params` and `requirements`:
  `contextTokens`, `thinking`, `minRamMB`, `imageInput`). Only a package in a format the app writes (above)
  qualifies. Removing the package removes the provider.
- **A round:** the prompt is written with `LfmChatPrompt` or `Qwen3ChatPrompt` (the tools as a `<tools>` block, earlier calls and their `<tool_response>`
  results replayed from the rounds), run through `LiteRtLmTextGenerator.generateRaw` (the prompt as is, stopped at `<|im_end|>`,
  refused rather than truncated when it cannot fit the profile's context), and read back with `LfmToolCallParser`; arguments are typed
  from the tool's JSON Schema. A failed tool goes back as `Error: ...`; the loop's last word offers no tools.
- **Cost:** none per token (`billsPerToken` false); token counts are estimates, since the engine reports none.
- **Memory:** one loaded engine per model file, shared by every conversation and released after two idle minutes; the generator
  refuses to load when the free memory is under the profile's `minRamMB`.
- **Where it shows:** `ProviderCatalog` lists it as "<name> (on this device)", keyless, never chosen automatically (the keeper links
  it on purpose).

Not built: image input for `lfm3-vl-2b` (the profile records `imageInput`; the text path ignores images).

## Liquid's hosted API (the "Liquid AI" Source)

`https://api.liquid.ai/openai/v1`, OpenAI chat-completions compatible, bearer key from `console.liquid.ai/dashboard/api-keys`.
Models: `lfm3-1.7b`, `lfm3-vl-2b`, `lfm3-omni-2b`, `lfm3-audio-2b`, `lfm2.5-24b-a2b`; `d1.2` on a separate decisions endpoint.
Per million tokens: `lfm3-1.7b` 0.08 in / 0.20 out; `lfm3-vl-2b` 0.10 in / 0.50 out. Standard endpoints may keep and train on
prompts. No keyless use. Whether the server turns the XML into `tool_calls` is unverified.

It is a keyed `HostedLlmProviderSpec` (`liquid`, default `lfm3-1.7b`) over the shared OpenAI-compatible chat API, so tool calls
go through the server's `tool_calls` if it produces them. It cannot read the XML itself, so if the server returns the model's raw
`<tool_call>` text instead, that text reaches the creature unread (not checked against a live key). Linked with a key pasted in Evolve › Sources, or `LIQUID_API_KEY` on desktop and headless. Its price is not on the price list (the prices above were not read from Liquid's own
pricing page), so a dollar cap stops a run that spends on it, as for every unpriced hosted model.

