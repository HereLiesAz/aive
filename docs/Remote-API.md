# Remote API (Android)

Other apps can run prompts on The Aive's providers and launch workflows through the bound service `AiveRemoteService`. IDEaz (a companion app, not part of this repository and not yet released) is the intended client.

## Access

- Bind with action `com.hereliesaz.aive.action.REMOTE`, setting the target package to `com.hereliesaz.aive` (Play and GitHub builds).
- The service requires `com.hereliesaz.aive.permission.REMOTE`, which has `signature` protection. Only apps signed with The Aive's release key can bind.
  - Clients only request it with `<uses-permission>`. They must not declare it: a second definition under a different signing key makes installation fail.
  - On Android 11 and later, clients also need a `<queries>` entry for both packages.
- Both flavors declare the same permission name. Android lets two installed packages define one custom permission only when they are signed with the same certificate, so the Play and GitHub builds must keep sharing one signing key. The GitHub APK is signed by `multiplatform.yml` and the Play bundle by the central `HereLiesAz/workflows` release run (Play publishing), so the shared key cannot be checked from either side alone; confirm it when either key changes. If either flavor is ever signed with a different key (for example, Play App Signing re-signing the Play build with a Google-held key), installing the second flavor fails with `INSTALL_FAILED_DUPLICATE_PERMISSION`, and a client signed with the other key can no longer bind. Moving to per-flavor permission names would then be required, in IDEaz too.

## Transport

The service uses `android.os.Messenger`. Each request sets `replyTo` and puts its fields in the message's data `Bundle`. Every reply echoes `requestId` and carries `version`. The constants are in `androidApp/.../remote/AiveRemoteProtocol.kt`, and IDEaz keeps a copy of them. If the protocol changes, update both copies and bump `VERSION`.

| Request | `what` | Fields | Reply |
|---|---|---|---|
| Prompt | 1 | `requestId`; `promptFd`; optional `providerId`, `model` | `RESULT` (101) with `text`, or `ERROR` (102) with `error` |
| Launch workflow | 2 | `requestId`, `projectName`, `objective`; optional `repositoryUrl` | `RESULT` with `launchId` when queued, or `ERROR` |
| Watch run | 3 | `requestId`; optional `events`, `runId`, `afterSeq` | `RUN_STATUS` (103) and `LAUNCH_OUTCOME` (104), sent repeatedly; with `events` true also `RUN_EVENT` (105) |

Field details:

- **`promptFd`** is a `ParcelFileDescriptor`: the read end of a pipe carrying the UTF-8 prompt, up to 4 MiB. Prompts do not travel in the Bundle because large prompts would hit Binder's transaction limit.
- **`repositoryUrl`** must be `https://github.com/owner/name`.
- **`LAUNCH_OUTCOME`** carries `launchId`, `launchStarted` (boolean) and, when the launch did not start, `error`.
- **`RUN_STATUS`** carries `runId`, `objective`, `runStatus` (a `WorkflowRunStatus` name), `tasksTotal`, `tasksDone`, `progressMessage` and `shown` (boolean: this is the run The Aive is showing).
- **`events`** (boolean) asks for the runs' events; **`runId`** and **`afterSeq`** (long) resume that run after the last event the client saw. **`RUN_EVENT`** carries one event's fields (see Run events) as Bundle values.

## Behavior

- **Prompts** run in the background, without opening The Aive.
  - With `providerId` set, the prompt uses that provider. Keyless providers (`kilo`, `llm7`, `ovhcloud`, `blockrun`) need no linked key.
  - Without `providerId`, the prompt uses the same provider planning picks. If no provider is linked, the request fails. The service never falls back to a keyless gateway the user hasn't linked, because those gateways may log prompts.
- **Workflows** run on the runtime that belongs to The Aive's UI, so launching one only adds it to a queue. The client then opens The Aive (its launch intent), or the foreground service takes the queue while the app is closed ([below](#workflows-while-the-app-is-closed)). The Aive starts each queued request as a new run, planned like a goal the keeper fed. If no planning provider is linked, The Aive runs the starter workflow: one generic Worker for repository-free objectives, with the app's bundled documentation for lessons about The Aive. A linked coding starter retains its implementation and approval gates. Explicit task capability requirements remain binding when the runtime resolves a provider or retries on another provider. Explicit GitHub, GitLab and Local Git read-only file steps with literal paths can use Aive's host snapshots, with Local Git available on desktop and Android. Eligible GitHub and Local Git file-edit steps can use Aive's host snapshot, model proposal, human approval and host commit pipeline; other native repository editing still requires a compatible repository provider. See [Repository services](Repository-Services.md). No repository credentials are granted to inference-only proposals.
  - The objective did not come from the keeper's own typing, so the run marks it as external content: a step that can change something waits at a context-taint gate for a person (docs/THREAT_MODEL.md, Context provenance).
  - A request leaves the queue only when its launch has started or failed; each ends in exactly one `LAUNCH_OUTCOME`. If The Aive closes mid-launch, the request stays queued and is launched again.
  - The queue lives in memory only. It is lost if Android kills The Aive's process, holds at most 10 requests (further requests get `ERROR`), and a request still queued an hour after it arrived expires with a failed `LAUNCH_OUTCOME` instead of launching.
- **Watching** reports every live run, each with its own `runId`, plus the outcomes of queued launches (the 10 most recent are replayed when watching starts). `shown` marks the run The Aive is showing; when watching starts it comes last. The desktop app still reports only the run it is showing. Updates continue until the client unbinds, dies, or sends another watch request.
- The protocol is at version 4. Version 2 added `launchId` and `LAUNCH_OUTCOME`, version 3 run events, which a client gets only when it watches with `events` true, and version 4 the runs that are not on show, with `shown`. A client that follows one run must go by `runId`, or by `shown`.

## Run events

A watching client that asks for `events` receives the typed, ordered events of every live run, modelled on AG-UI's event categories (run lifecycle, steps, interrupts, state) but in this API's flat field format. `RUN_STATUS` / `run_status` remains the state snapshot; events say what changed.

Every event has `type`, `runId`, `eventSeq` (long) and `at` (epoch milliseconds). `eventSeq` is the event's 1-based position in the run's timeline: it only grows within a run, has gaps where a timeline entry tells a client nothing (executor routing), and starts again at 1 for another run. On its first watch a client gets the newest 200 retained events of each run, or, for the run it names with `runId` and `afterSeq`, only the later ones; after that each event arrives once, in order within its run.

| `type` | From | Fields |
|---|---|---|
| `run_started` | `WorkflowCreated` | optional `objective` |
| `task` | task events | `taskId`, optional `taskName`; `change` (`ready`, `assigned`, `started`, `verification_failed`, `retry_scheduled`, `escalated`, `completed`, `failed`, `cancelled`); optional `status` (the `TaskRunStatus` name it leaves), `attempt`, `roleId`, `reason` |
| `gate_waiting` | `ApprovalRequired`, `HumanDecisionRequired` | `need` (`approval` or `decision`), `reason`; optional `gateId`, `taskId`, `taskName`, `planPreview` with `planTruncated` |
| `gate_decided` | `ApprovalDecisionReceived` | `gateId`, `approved`; optional `taskId` |
| `artifact` | `ArtifactCreated` | `taskId`, `artifactId`, `kind`, `label`, `truncated`; optional `taskName`, `mediaType`, `sizeBytes` (of the whole text), `preview`, `withheld` |
| `usage` | `ProviderUsageRecorded` | `taskId`, `providerId`; optional `inputTokens`, `outputTokens`, `costUsd` (one report, not a total) |
| `run_finished` | `WorkflowCompleted`, `WorkflowFailed`, `WorkflowCancelled` | `status` (a `WorkflowRunStatus` name); optional `reason` |

Limits: `preview` and `planPreview` hold at most 4,096 UTF-8 bytes, `reason` and `objective` 1,024, names and labels 256, never splitting a character. Artifact URIs are not sent. A task that holds its output sends no preview (`withheld` true).

The stream is read-only. Gates are approved or rejected only on the device: a remote client cannot decide one, because the pairing code is a bearer secret that cannot be told apart from its owner (see `docs/THREAT_MODEL.md`). The one exception is the local control API on a headless engine the owner started with `AIVE_ALLOW_REMOTE_APPROVAL=1`: `POST /approvals/{run}/{creature}/approve` approves a creature that waits for a person. Off otherwise (403 `policy_denied`); it never rejects.

The Aive reads the runs' timelines only while some client watches events, so it costs nothing otherwise. The constants are in `RemoteRunEvents.kt` (`RemoteRunEventFields`, `RemoteRunEventLimits`).

## Web-call trigger (desktop)

Not part of the Android service above, nor of the A2A server. The desktop app serves `POST /hooks/{scheduleId}` from a listener of its own, on loopback only, while a web-call schedule is on. See [Scheduled workflows, Triggers](Scheduled-Workflows.md#triggers-a-web-call-or-new-mail) for the token, limits and answers.

## Relay

`relay/` holds a Cloudflare Worker for reaching The Aive from IDEaz on another device. The Aive (the host) creates a pairing, keeps a WebSocket open to the relay while the user has **Remote access** on, and answers sealed messages from IDEaz (the client). The relay is deployed at `https://aive-relay.hereliesaz.workers.dev` by the central Cloudflare Worker Deploy workflow; this section is the contract both apps follow.

The same Worker also takes the reports people chose to share with the maintainer (`POST /v1/reports`, read back only with the owner's `REPORTS_OWNER_TOKEN`). That is separate from rooms and pairing: see [`relay/README.md`](../relay/README.md#shared-reports) and [`PRIVACY.md`](PRIVACY.md#sharing-with-the-maintainer).

### Pairing

The Aive creates the pairing. It generates:

- a room id: 16 to 64 characters of `A-Z a-z 0-9 _ -`;
- a **host token**, which it keeps and never shares;
- a **client token**, which goes into the invitation for IDEaz together with the room id.

Each token is base64url (no padding) of at least 32 bytes from a secure random source, so at least 43 characters. The relay rejects shorter tokens, tokens over 128 characters and tokens with fewer than 16 distinct characters, and the two tokens must differ. The relay stores only SHA-256 hashes of both.

### Requests

All requests carry `Authorization: Bearer <token>`. WebSocket clients therefore need a stack that can set request headers on the upgrade (OkHttp can; browsers cannot).

| Request | Token | Effect |
|---|---|---|
| `POST /v1/rooms/{roomId}` with JSON `{"clientToken": "..."}` | host | Creates the room (`201`). On an existing room with the same host token, replaces the client token and disconnects every client (`204`). Another host token gets `403`. |
| `DELETE /v1/rooms/{roomId}` | host | Deletes the room and disconnects everyone (`204`). |
| `GET /v1/rooms/{roomId}?role=host` (WebSocket) | host | Connects as host, replacing an earlier host socket (closed with `4000`). |
| `GET /v1/rooms/{roomId}?role=client` (WebSocket) | client | Connects as a client. `404` if the room does not exist, `429` when 8 clients are already connected. |

A client token never authenticates as host, so a client cannot create a room, evict the host or receive other clients' frames.

### Frames

Frames are JSON text, at most 1,000,000 UTF-8 bytes; anything larger or binary closes the socket with `1009`. The relay reads only the fields below and forwards `data` as an opaque string; sealing it (for example with a key in the invitation) is the apps' job.

- Client to relay: `{"data": "..."}`. The host receives `{"from": "<clientId>", "data": "..."}`; the relay assigns each client connection a random UUID.
- Host to relay: `{"to": "<clientId>", "data": "..."}`. Only that client receives `{"data": "..."}`; a `to` that is not a connected client's id is dropped.
- Relay events to clients: `{"event": "host-online"}` and `{"event": "host-offline"}`, sent when a client connects, when the host connects, and when the host's socket closes or errors.

### Sealed frames and messages

The relay forwards `data` without reading it. The apps seal it end to end with a key that only the pairing code carries, so the relay sees ciphertext only.

**Pairing code.** `aive1:` followed by base64url (no padding) of the UTF-8 JSON

~~~json
{"v": 1, "relay": "https://aive-relay.hereliesaz.workers.dev", "room": "<roomId>", "clientToken": "<token>", "key": "<base64url of 32 random bytes>"}
~~~

The host token is not in the code; The Aive keeps it. IDEaz connects with `clientToken` as `role=client` to `relay` and `room`, and seals with `key`. The default relay is `https://aive-relay.hereliesaz.workers.dev`; the user can enter another before turning Remote access on, and the code carries whichever was used. The reference implementation is `RemoteRelayPairing` in `shared/src/jvmArchiveMain/.../remote/RemoteRelayPairing.kt`.

**Frame `data`.** `<seq>.<base64url(nonce12 || ciphertext || tag16)>` (no padding):

- AES-256-GCM with the pairing key and a fresh random 12-byte nonce for every frame (never reuse one);
- associated data is the UTF-8 string `aive-relay/1|<room>|<dir>|<seq>`, where `<dir>` is `c2h` for client to host and `h2c` for host to client, and `<seq>` is the decimal prefix. A frame therefore cannot be moved between rooms, directions or positions;
- the plaintext is UTF-8 JSON of at most 600,000 bytes (the sealed frame stays under the relay's 1,000,000-byte limit).

**Envelope.** Every plaintext JSON object carries:

- `sid`: the sender's random 16-character lowercase hex session id, chosen once per connection;
- `seq`: the same decimal as the prefix, strictly increasing per `sid`, starting at 1;
- `ts`: the sender's clock in epoch milliseconds.

Every host to client object also carries `re`: the `sid` of the client it is sent to. A client must drop a reply whose `re` is not its own `sid`; otherwise whoever carries the frames could answer a new connection with replies recorded from an old one.

A receiver silently drops (no reply) a frame whose tag or associated data does not verify, whose `seq` differs from its prefix, whose `seq` is not greater than the last one it accepted for that `sid`, or whose `ts` is more than 10 minutes from its own clock. The host remembers the last `seq` for at most 256 `sid`s (least recently used are forgotten), so a client must pick a new `sid` for each connection and keep its clock roughly right.

**Client to host** (`t` selects the message; `id` is the client's request id, echoed back):

| `t` | Fields | Reply |
|---|---|---|
| `prompt` | `id`, `prompt`; optional `providerId`, `model` | `result` or `error` |
| `launch` | `id`, `projectName`, `objective`; optional `repositoryUrl` | `launched` or `error` |
| `watch` | `id`; optional `events` (boolean), `runId`, `afterSeq` | `run_status` for each live run now and whenever it changes, and `launch_outcome` for queued launches; with `events` true also `run_events` |
| `ping` | `id` | `pong` |

**Host to client:**

| `t` | Fields |
|---|---|
| `result` | `id`, `text` |
| `error` | `id`, `error` (a user-facing message; `id` is 0 when the request had none) |
| `launched` | `id`, `launchId` |
| `launch_outcome` | `launchId`, `started`, optional `error` |
| `run_status` | `runId`, `objective`, `runStatus`, `tasksTotal`, `tasksDone`, `shown`, optional `progressMessage` |
| `run_events` | `events`: an array of run events (see Run events), oldest first |
| `pong` | `id` |

The messages mean the same as the Messenger ones above, and run through the same code (`AiveRemoteHandler`, `AiveRemoteBridge`), so a prompt is never sent to an unlinked keyless provider on this path either. Relay-specific limits: a prompt over 500,000 UTF-8 bytes gets an `error`; at most 4 prompts run at once per host (more get an `error`); a reply that cannot fit in 600,000 bytes becomes an `error`. `watch` subscriptions last until the client's connection ends (the host keeps at most 16 watching clients). Run events are batched, as many as fit in about 256,000 bytes per `run_events` message, so a backlog does not trip the relay's frame-rate limit; a later `watch` without `events` stops them.

### The Claude connector

`connector/` is a second client of this protocol: a Worker that fronts a pairing for Claude's connectors (docs/Connector.md). It sends only `ping` and `watch`, so Claude can read the live runs and their events but cannot launch, prompt or decide anything. Unlike the relay, **the connector holds the pairing (key included) encrypted at rest and reads plaintext while a call is in flight**, so a keeper who connects it trusts its operator with what a pairing code allows. Pair again or turning Remote access off ends its access, as for any client.

### Opt-in and the foreground service

> **Availability.** The Android GitHub build has it: `REMOTE_ACCESS_AVAILABLE` is `true` in `androidApp/src/github`, whose manifest declares `AiveRelayHostService`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE` and `POST_NOTIFICATIONS`. The Google Play build has it off (`false` in `androidApp/src/play`), declares none of those, and shows a plain one-line reason under Settings › This device instead of the switch; it needs the Play Console declaration below first. The default relay (`https://aive-relay.hereliesaz.workers.dev`) is the deployed Worker in `relay/`; a keeper can enter their own in the **Relay address** field. The desktop app and `aive serve` can be the host too (below). See [Platform parity](Platform-Parity.md).

Remote access is off by default. **Settings › This device › Connections › Remote access** turns it on, with a **Relay address** field (HTTPS only; plain HTTP is accepted only for loopback) that can be edited while it is off. Turning it on creates the pairing, stores it (host token included) encrypted under the Android Keystore (`aive.remote-relay.pairing`, excluded from backup), shows the pairing code with **Copy**, **Share** and **Pair again**, and starts `AiveRelayHostService`. The pairing code works like a password: anyone holding it can run prompts on the user's linked AI providers and start workflows.

`AiveRelayHostService` is a non-exported foreground service (`foregroundServiceType="specialUse"`, with a persistent notification that has a **Turn off** action). It runs while Remote access or the [A2A server](A2A.md#server-on-android) is on; the notification says which, and **Turn off** there turns off both. For Remote access, on start it creates the room (`POST /v1/rooms/{room}`, which also drops any connected client, so clients must reconnect), then holds the host WebSocket and reconnects with exponential backoff (1 s doubling to 60 s, with jitter). It creates the room again only if the relay answers 404 or closes the socket with `4002`. It never deletes anything on its own: stopping the process, losing the network or rebooting leaves the room and pairing in place (the service restarts the next time The Aive is opened). Turning Remote access off, or pressing **Turn off** in the notification, deletes the room (`DELETE /v1/rooms/{room}`) and forgets the pairing, so the old code stops working. **Pair again** does that and creates a new room, tokens and key; IDEaz must be given the new code.

Android 13 and later ask for the notification permission when Remote access is turned on; the link works if it is refused, but the notification is hidden.

#### Workflows while the app is closed

Prompts run headless, as with the Messenger API. A `launch` is queued in memory (`launched` confirms that), and then:

- **A screen of The Aive exists**, also behind another app: the app's own runtime starts it.
- **No screen exists:** the service starts it (`ClosedAppSwarms.kt`). It makes the runtime the screen would make, on the same stores, and keeps every live swarm going until none can go on without the keeper, or a screen opens. The screen then takes the runs over where they stand. There is never more than one runtime on the device's databases.

**Swarms that were still going** go on the same way, without a launch: when the last screen is destroyed, and when Android starts the service again after it ended the process. The service first waits three seconds, in case the screen is only being made again. It looks at the stored runs and starts nothing when none of them can go on: a swarm that only waits for the keeper, is frozen, is stopped on spend, or is paused with nothing under way. What a session could not take further is not tried again until a screen opened, a launch arrives or the process starts anew.

The same holds for launches from the [A2A server](A2A.md#server-on-android) and from the bound service, while the foreground service runs. A `watch`ing client gets its `launch_outcome` and `run_status` as they happen.

Nothing is answered for the keeper while the app is closed:

- **A reviewed plan does not start.** It is kept, a notification says a plan is ready, and it comes up when The Aive is opened. The client's `launch_outcome` says that the plan waits and nothing has started. Until it is answered, further launches are refused.
- **Gates wait.** Approval habits do not answer them. A notification names the swarms that wait, as soon as one does, also while others work. It comes once for each thing that waits, also across a restart of the process.
- **MCP tools that would ask are refused.** Tools set to always allow work.
- **Not used:** the installed Gemini app (it needs its own screen) and other devices of the compute pool.

Limits: this needs the foreground service, so Remote access or Agent server must be on; without them, and in the Google Play build, a swarm stands still from the moment its screen is destroyed until The Aive is opened. After Android ends the process the swarms go on when it starts the service again, which it may delay or, after a force stop, not do. A session also ends when nothing is under way and nothing has moved for ten minutes, such as a step whose Source stays unavailable. The service holds no wake lock, so work can pause while the phone sleeps. A request still queued an hour after it arrived expires, as described under Behavior.

#### On the desktop

**Settings › This device › Connections › Remote access** in the desktop app is the same switch, off by default, with the same relay address, pairing code, **Copy** and **Pair again** (`DesktopRelayHost.kt`). The pairing is kept in the OS keychain; if it cannot be kept there, the switch stays off and says why. The link lasts while the app runs and comes back with it.

##### With the window closed

Closing the window keeps the app in the system tray while Remote access or the [A2A server](A2A.md) is on, or a swarm is working. The runtime, the relay link, the servers and the swarms go on, and launches start as with the window open. The tray icon's menu has **Open The Aive** and **Quit The Aive**. Quitting ends the app, after any memory work that is left ([Sleep](architecture/SLEEP.md#deep-rems-process)). The app stays in the tray until you quit it, also when the swarm it stayed for has ended.

Nothing is answered for the keeper. A reviewed plan, a gate or an agent's MCP question that comes up while the window is closed waits as it does on the screen, and a tray notification says so. An MCP question is refused after ten minutes, as always. While a reviewed plan waits, later launches wait behind it, and one that has waited an hour expires.

Closing the window quits the app, as it did before, when:

- neither is on and no swarm is working (a swarm that is paused, or only waits for you, is not working, and neither is a hive that is still being planned);
- the system has no tray (`isTraySupported` is false, common on GNOME without a tray extension);
- the app is still starting, before its runtime is up.

`aive serve` is the host that needs neither a window nor a tray.

**Opening the app again.** One desktop app runs per user and data folder (`DesktopInstance.kt`). Starting it again shows the window that is already open or in the tray, and starts nothing. It also calls off a quit that is still finishing its memory work. On macOS a press on the Dock icon does the same, and Cmd-Q does what **Quit The Aive** does.

- The open copy holds a lock on `~/.aive/desktop.lock` before it opens a key, a database or a port. The operating system drops the lock when the process ends, so a crash leaves nothing to clean up.
- The second copy makes an empty file, `~/.aive/desktop.show`, and ends. The open copy looks for it twice a second, deletes it and shows its window. The file is never read and no port is involved.
- If the open copy is just ending, the second one waits for the lock and starts in its place. If it does not answer within ten seconds, the second one ends anyway.
- If no lock can be had (a read-only folder, a file system without locks), the app starts without one and says so in its log.
- `aive serve`, the command line and `aive-mcp` do not use this lock. The headless engine has its own data folder, `engine.lock` and ports, and may run beside the app.

How it works: the window is hidden, not disposed (`Main.kt`, `ClosedWindow.kt`), because `App()` holds the runtime. A hidden window gets no frames, so nothing in it recomposes, but its effects and scopes go on. The loop that takes outside launches was already written for a stopped Android screen, which behaves the same. Effects that start on a recomposition, such as the hatching of a finished swarm's child, wait until the window opens.

#### On the headless engine

`aive serve` is a host with `AIVE_REMOTE_ACCESS=on` ([CLI](CLI.md#runs-asked-for-from-outside)). The protocol, pairing code and relay are the same. Three things differ:

- A `launch` is taken at once, one at a time. A reviewed plan waits in `aive desk` on that computer. The `launch_outcome` comes when the run started or failed.
- A `launch` that names a repository is refused: headless repositories are linked only by a person, with `aive run --repository`.
- The pairing is in the system store. `aive remote code | pair-again | off` shows, replaces and forgets it.

### Release steps

The Play foreground-service declaration applies only if `REMOTE_ACCESS_AVAILABLE` is turned on in the Play build (it is off there). The GitHub build needs no Play step.

- **Google Play Console.** The service uses the `specialUse` foreground service type, which needs a declaration under App content → Foreground service permissions: choose "Other" (special use), paste the subtype text from the manifest property `android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE`, describe the feature as above (opt-in, user-visible notification, encrypted link to the user's own app, loopback server for other agents, swarms they start while the app is closed), and attach a short video of turning Remote access on. Without it a Play release that targets Android 14 or later is rejected.
- **Cloudflare.** Deploy `relay/` (`cd relay && npx wrangler@4 deploy`) under the account whose workers.dev subdomain matches the default relay URL, or change `RelayProtocol.DEFAULT_RELAY_URL` to match.
- **Privacy.** `docs/PRIVACY.md` describes Remote access; keep it, the published page and the Play data-safety form in step.

### Limits

- A frame is at most 1,000,000 UTF-8 bytes; a larger one closes the socket with `1009`.
- Each socket may send a burst of 40 frames and then 10 per second; a sender over that is closed with `1008`.
- One client address may create (or re-key) at most 20 rooms per hour; more get `429`.
- A room admits 8 clients at once (`429` beyond that).
- The host's replay guard lives for the life of the host link, not of one connection, so a reconnect does not reset what it has already seen. It is held in memory: after the app restarts, a frame captured before the restart can still be replayed once within the 10-minute clock window.

### Lifetime

A room is deleted, with its stored hashes, 30 days after its host last connected or disconnected. A connected host keeps the room alive. Clients are closed with `4001` when the client token is rotated and `4002` when the room is deleted or expires.
