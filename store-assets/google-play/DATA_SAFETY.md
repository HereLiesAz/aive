# Google Play Data safety answers

Answers for the Play Console **App content → Data safety** form, for the Google Play flavor (`com.hereliesaz.aive`). They follow [`docs/PRIVACY.md`](../../docs/PRIVACY.md); change both together.

Basis: the developer receives no user data unless the user turns on **Share with the maintainer** (off by default; docs/PRIVACY.md), which posts through the maintainer's Worker to a public GitHub issue. **Remote access** and distributed compute are not in the Play build (`REMOTE_ACCESS_AVAILABLE` and `DISTRIBUTED_COMPUTE_AVAILABLE` are `false` in `androidApp/src/play`); Settings shows a one-line note instead of each switch. Everything below leaves the device only when the user connects a service and starts work that uses it. Google counts any transmission off the device as **collection**, even when only a third party receives it. Transfers the user starts and expects are exempt from **sharing**. Google Play's own in-app update check is Google's, not the app's, and is not declared.

## Data collection and security

| Question | Answer |
|---|---|
| Does your app collect or share any of the required user data types? | Yes |
| Is all of the user data collected by your app encrypted in transit? | Yes (all endpoints are HTTPS; Store, repository and spreadsheet URLs are required to be HTTPS) |
| Do you provide a way for users to request that their data is deleted? | Yes: clearing the app's storage, or uninstalling. The app has no in-app deletion control |
| Account creation | The app has no accounts; no deletion URL is required |

## Data types

| Data type | Collected | Shared | Ephemeral | Required or optional | Purpose |
|---|---|---|---|---|---|
| App activity → Other user-generated content (bug or idea notes typed for Share with the maintainer) | Yes | No | No | Optional | App functionality, Analytics |
| App info and performance → Diagnostics (app version, counts of recalled-memory use and of improvement proposals; only with Share with the maintainer on) | Yes | No | No | Optional | Analytics |
| App activity → Other user-generated content (objectives, task text, role instructions, artifacts and memory excerpts sent to the chosen AI provider) | Yes | Yes (see "Keyless gateways" below) | No | Optional | App functionality |
| Files and docs (repository files and snapshots sent to the chosen AI provider, GitHub or GitLab) | Yes | Yes (see "Keyless gateways" below) | No | Optional | App functionality |
| App info and performance → Diagnostics (run timing, ids, token counts, cost, failure kinds; only when the keeper turns on trace export to a collector they name) | Yes | No (user-initiated transfer) | No | Optional | App functionality |
| App info and performance → Other app performance data (IDs and versions of installed Store packages, sent to the Store to check for updates) | Yes, only when a Store surface is opened | No | Yes | Optional | App functionality |

Not collected: location, personal info (name, email, user IDs, address, phone), financial info, health and fitness, messages, photos and videos, audio, contacts, calendar, web browsing, device or other IDs, crash logs. Crash reporting exists only in the GitHub release build.

## Judgment calls

- **Repository credentials.** A GitHub or GitLab token identifies the user's account to GitHub or GitLab, but the app never reads or sends the user's identity anywhere else. It is not declared as Personal info → User IDs. Declare it if a reviewer asks.
- **IP addresses.** Keyless gateways and the Store see the device's IP address as part of any HTTPS request. The app does not collect or store it, so it is not declared.
- **Distributed compute** is not available in the Play build, so the device descriptors it would share are not declared.
- **Research lookups and the MCP registry search.** Before planning, the queen may make at most two outside lookups (the SearchA2A directory, and Google AI Mode when the user added it), each shown to the user as a card with the exact words and sent only if allowed; the words are a few generic capability words, never the objective. The agent search in Evolve > Remote agents sends the user's search words to the SearchA2A directory when the user searches. The MCP server search in Settings > Tools sends the user's search words to the Azphalt catalog when the user presses it. All are user-initiated transfers of non-personal text and are covered by the rows above; the hosts see the device's IP address, as with any HTTPS request.
- **Remote access relay (not in the Play build today).** If `REMOTE_ACCESS_AVAILABLE` is ever set to `true` for Play, this applies, and the manifest must then declare the foreground service. Off by default; turning it on creates a pairing and keeps a connection to the developer's relay Worker (Cloudflare) so IDEaz on another device can reach this one. Message contents are encrypted on the devices with a key the relay never has, so the relay cannot read them: that is not collection under Google's end-to-end-encryption exemption. The relay and Cloudflare do see the device's IP address, the random room name, hashes of the two relay tokens, and message sizes and timing; these are processed to deliver the connection, not stored for any other purpose (the room record, holding only token hashes, is deleted when Remote access is turned off or after 30 days without the host). They are not declared. Declare Device or other IDs and IP-related data if a reviewer asks, and keep this section and `docs/PRIVACY.md` (Remote access) in step with `relay/`.

## Notes on the answers

- **Keyless gateways make "Shared" the safe answer.** Kilo Gateway, LLM7, OVHcloud AI Endpoints and BlockRun are linked by default, with no tap, and are used as the last resort when no source the keeper added is available (docs/PRIVACY.md, External providers). A transfer to a service the keeper never chose does not fit Google's user-initiated exemption, so the two content rows above are declared **Shared** with the purpose "App functionality". Revert both to "No" only if the owner rules that the keyless fallback is off in the Play build or needs a tap first. Do not claim "No" while the default stands.
- **Library telemetry is off.** ONNX Runtime's official build sends usage events to Microsoft by default. The app removes its start-up provider from the manifest and sets `ORT_DISABLE_TELEMETRY` before it loads, so there is no row for it. If either is ever dropped, declare **App info and performance → Diagnostics** and **Device or other IDs**, shared Yes.
- **Trace export (OpenTelemetry) is declared.** Present in the Play build, off until the keeper enters a collector address and turns it on (Settings > Traces). When on, it exports run structure, timing, ids, token counts, cost, failure kinds and retry events to that collector even with "Include prompts and outputs" off (`WorkflowTraceExport.spansIfDue`, docs/PRIVACY.md Trace export). That is diagnostics collection: declare **App info and performance → Diagnostics**, collected Yes, shared No (user-initiated transfer to an endpoint the keeper named), ephemeral No, **optional**, purpose App functionality / Analytics (choose App functionality if the Console offers only one). With prompts and outputs switched on it also sends the content already covered by the content rows.
- **Chat sites through the keeper's own account (Claude, ChatGPT, Gemini, Grok, Perplexity, Le Chat, Kimi).** Session cookies are kept in the device's Keystore-backed store and sent only to that site. The sites receive prompts the keeper sends them: covered by the content rows. No row for the cookies (they are not sent to the developer or any other party).
- **Guest chats and the Antigravity agent.** Sources the keeper adds on purpose. ChatGPT and Perplexity as a guest receive prompts with no account; the Antigravity agent receives them through the keeper's Gemini key. Covered by the content rows. Signing in through the browser extension and the command-line agents are not in the Play build.
- **Memory and receipts.** Always on, on the device, never sent anywhere by the app; Android's own backup (`allowBackup`, `data_extraction_rules.xml`) is Google's and is not declared. The form's "encrypted in transit" answer is unaffected.
- **Termux packages and CLI agents on a phone: not in the Play build.** The hidden Linux runtime (Termux packages, vendor CLIs) exists only in the GitHub build (`CLI_RUNTIME_AVAILABLE`), so the Play build makes none of those downloads and there is nothing to declare for them. See [`docs/RELEASE-CHECKLIST.md`](../../docs/RELEASE-CHECKLIST.md).
- **Reporting offensive AI output.** The Report link hands the keeper's chosen text to Android's share sheet; the app sends nothing itself, so there is no row for it. What the keeper sends is theirs to the recipient they pick.
- **Share with the maintainer.** Off until the user turns it on in Settings > This device; sending by itself once a day is a second switch there, also off until turned on, and sends the same report. The report can be read before it is sent, carries no identifier, and is posted publicly on GitHub, which the switch says; so it is a transfer the user starts and expects, not "sharing". The two rows above that name it must be in the Console.
- Re-check this file whenever `docs/PRIVACY.md` or `androidApp/src/main/AndroidManifest.xml` changes.
