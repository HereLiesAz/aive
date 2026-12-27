# Running a GGUF model from the Store on a phone

A package of type `gguf` (docs/Liquid-LFM3.md; the Store lists the LFM3 ones) is a model file for llama.cpp. On an Android phone with the Linux runtime
(docs/Local-CLI-Agents.md, "On a phone"), Evolve > Store > Installed shows **Run on this phone** under it. The same runtime that runs the vendors' command-line agents
runs the model, so nothing new is bundled in the app.

Status: written and unit-tested for its pure parts (which file is the model, the server's arguments, the memory check, the endpoint's name). **Not run on a
device, and the Android code was not compiled here** (no Android platform in the build sandbox); the Termux package, the server's flags and the proot mapping are
as documented upstream and may need adjusting on the first run.

## What "Run on this phone" does

1. Checks that the phone has the memory: the model file plus a third and 256 MB, against what Android reports free now. If not, it says how much it needs.
2. Prepares the Linux runtime if it is not (a download of Termux's pinned bootstrap, the same one the CLI agents use).
3. Installs `llama-cpp` from Termux's repository (`apt-get install llama-cpp`) if `llama-server` is not already there. This is the only new download.
4. Starts `llama-server` in the runtime, with the Store's model folder mapped into the guest as `/azphalt-models` (the files are read in place, not copied):
   `-m <model> [--mmproj <projector>] --host 127.0.0.1 --port <free port> -c 4096 -t <cores - 1, at most 6> --jinja`.
5. Waits for the server's health check (it answers 503 while the model loads), up to five minutes.
6. Lists it under **My own endpoints** as `<name> (this phone)` and links it with the key made for this run. A local address counts as free: nothing is billed,
   so "use my subscriptions first" prefers it after a vendor's agent. A role that names it uses it; it is chat and, for a model whose template supports them, tool calls.

**Stop** ends the server and removes the endpoint. Removing the package stops it first. The server cannot outlive the app (the runtime's proot ends its guest
with it), and the endpoints of an earlier run are removed when the app starts. A server that Android ends (low memory, say) is noticed within two seconds: its
endpoint goes and the Store says it stopped, with the last of what it printed.

## What can go wrong, said in the app's words

- "This model needs about N MB of free memory and this phone has M MB free now." Close other apps, or use a smaller package.
- "The Linux runtime is not available in this build" / "needs a 64-bit ARM phone": the same reasons the CLI agents give.
- "Installing llama.cpp failed: ...": no network, or Termux's repository moved on; the runtime's own install output is shown.
- "The model server stopped: ...": an unsupported architecture or a corrupt file; the server's last words.

## Security

The server listens on this phone's loopback only and asks for a random key made for that run, because any app on the phone can reach loopback. The key is given
to the server in its environment (`LLAMA_API_KEY`), never in an argument, and kept by the app in the secure store as the endpoint's key like any other
Source's. The health check is the one open path (the server's own design). Nothing leaves the phone: no prompt, answer or file goes anywhere but this server.

## Not built

- More than one multimodal part: Omni's projector is passed to the server, but Audio's four files are not wired, and the app has no image or audio *input* path.
- The desktop: it has no model installer, so there is nothing from the Store to run; a computer's own llama.cpp or Ollama is My own endpoint.
- Choosing the context size or threads (fixed at 4096 and cores minus one).
