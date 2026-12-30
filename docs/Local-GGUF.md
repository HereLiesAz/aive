# Running a GGUF model from the Store on your own device

A package of type `gguf` is a model file for llama.cpp. Evolve > Store > Installed shows **Run on this device** under it, on an Android phone with the Linux
runtime (docs/Local-CLI-Agents.md, "On a phone") and on a computer. Evolve > Store > **Runs on this device** lists the models to choose from.

**Not run on a device.** The Termux package, the server's flags and the proot mapping are as documented upstream and may need adjusting on the first run.
The desktop's run was not tried against a real `llama-server` either.

## The models (`docs/azphalt-packages`)

Each package is one file, pinned to a commit of its Hugging Face repository by https URL, SHA-256 and exact size (read from the Hub on 2026-12-30), with its
licence shipped. All but the LFM3 ones ([Liquid-LFM3.md](Liquid-LFM3.md)) are under the Apache License 2.0.

| Package | File | Size | Free memory it is started with |
| --- | --- | --- | --- |
| `qwen3-0-6b-gguf-q8` | `Qwen/Qwen3-0.6B-GGUF`, Q8_0 | 0.6 GB | 1.1 GB |
| `lfm3-1-7b-gguf-qad-q4` | `LiquidAI/LFM3-1.7B-GGUF`, QAD-Q4_0 | 1.0 GB | 1.7 GB |
| `lfm3-1-7b-gguf-q4km` | `LiquidAI/LFM3-1.7B-GGUF`, Q4_K_M | 1.1 GB | 1.7 GB |
| `qwen3-1-7b-gguf-q8` | `Qwen/Qwen3-1.7B-GGUF`, Q8_0 | 1.8 GB | 2.7 GB |
| `qwen3-4b-gguf-q4km` | `Qwen/Qwen3-4B-GGUF`, Q4_K_M | 2.5 GB | 3.6 GB |
| `qwen3-8b-gguf-q4km` | `Qwen/Qwen3-8B-GGUF`, Q4_K_M | 5.0 GB | 7.0 GB |
| `gpt-oss-20b-gguf-mxfp4` | `ggml-org/gpt-oss-20b-GGUF`, MXFP4 | 12.1 GB | 16.4 GB |

Models in the other format, which needs no llama.cpp and also runs in the Google Play build, are in [Liquid-LFM3.md](Liquid-LFM3.md).

## The list "Runs on this device"

The Store reads each model package's page (`AzphaltStoreService.deviceModels`) and shows what the app here can run, with the size of the download, the free
memory it needs and whether that fits in what is free. What fits comes first, the smaller before the larger. A format this version of the app cannot run is not
listed; where llama.cpp has no build for the computer, the list says how to install one. A tap opens the package to read, as from Search.

## What "Run on this device" does

1. Checks that the device has the memory: the model file plus a third and 256 MB, against what the system reports free. If not, it says how much it needs.
2. Makes `llama-server` ready.
   - On a phone it prepares the Linux runtime if it is not (a download of Termux's pinned bootstrap, the same one the CLI agents use) and installs `llama-cpp`
     from Termux's repository (`apt-get install llama-cpp`) if `llama-server` is not already there.
   - On a computer it looks for `llama-server` on PATH and where Homebrew, winget and the like put it: that one may use the graphics card. If there
     is none, the app downloads the official build for the processor (`DesktopLlamaInstaller`; release `b13368`, 15 to 26 MB) into `~/.aive/llama.cpp`. Its SHA-256
     is pinned in the app, as the release page gave it on 2026-12-30, and an archive with another one is refused. There is no build for a Mac with an Intel chip.
3. Starts it: `-m <model> [--mmproj <projector>] --host 127.0.0.1 --port <free port> -c 4096 --jinja`, on a phone with `-t <cores - 1, at most 6>` (a computer's
   server chooses). The files are read where the Store keeps them; a phone maps that folder into the guest as `/azphalt-models`.
4. Waits for the server's health check (it answers 503 while the model loads), up to five minutes.
5. Lists it under **My own endpoints** as `<name> (this device)` and links it with the key made for this run. A local address counts as free: nothing is billed,
   so "use my subscriptions first" prefers it after a vendor's agent. A role that names it uses it; it is chat and, for a model whose template supports them, tool calls.

**Stop** ends the server and removes the endpoint. Removing or updating the package stops it first. The server does not outlive the app (proot ends its guest with
it; the desktop ends its servers as it closes), and the endpoints of an earlier run are removed when the app starts. A server that ends by itself (low memory,
say) is noticed within two seconds: its endpoint goes and the Store says it stopped, with the last of what it printed.

The run is one class for both (`providers/gguf/LlamaServerRunner`, `shared/src/jvmArchiveMain`); `AndroidLlamaRunner` and `DesktopLlamaRunner` say how the program
is found and started. So is the installer (`azphalt/LocalModelPackageInstaller`). A computer keeps the models under `~/.aive/models/store`, a phone in the app's
own files (`azphalt/models`).

## What can go wrong, said in the app's words

- "This model needs about N GB of free memory and this device has M GB free." Close other apps, or use a smaller package.
- "This model needs N GB of free storage and this device has M GB." Said before the download starts.
- "This computer has no llama.cpp. Install it, then come back" (an Intel Mac, or a system the release has no build for): with `brew install llama.cpp` (Mac, Linux) or `winget install llama.cpp` (Windows).
- "The Linux runtime is not available in this build" / "needs a 64-bit ARM phone": the same reasons the CLI agents give.
- "Installing llama.cpp failed: ...": no network, or Termux's repository moved on; the runtime's own install output is shown.
- "The model server stopped: ...": an unsupported architecture or a corrupt file; the server's last words.

## Security

The server listens on this device's loopback only and asks for a random key made for that run, because any app on the device can reach loopback. The key is given
to the server in its environment (`LLAMA_API_KEY`), never in an argument, and kept by the app in the secure store as the endpoint's key like any other
Source's. On a computer the server is given none of the app's own keys, nor any `LLAMA_` setting from the environment that would change what the app asked for.
The health check is the one open path (the server's own design). Nothing leaves the device: no prompt, answer or file goes anywhere but this server.

## Not built

- More than one multimodal part: Omni's projector is passed to the server, but Audio's four files are not wired, and the app has no image or audio *input* path.
- Choosing the context size or threads.
