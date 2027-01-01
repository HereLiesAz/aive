# Web sessions: chat sites through your own account

The unofficial desktop and phone apps for the chat sites make no API calls. They hold the session a browser gets when a person signs in, and either
speak the site's own chat service with it or drive the site's page. The Aive does the same with your own account on seven sites: Claude, ChatGPT,
Gemini, Grok, Perplexity, Le Chat (Mistral) and Kimi. Each is a Source of its own (Evolve › Sources; the vendor's page links to its account), apart
from the vendor's API-key Source.

It has been tested against fixtures and a pretend site only, **not** against the live sites or on a phone. The private routes are what each site's page did
when they were written, and the page driver reads each page's own markup. Either can break the day a site changes, which is why there are two.

## What it is

- **Sites.** Claude, ChatGPT and Gemini (private route, then the page); Grok, Perplexity, Le Chat (Mistral) and Kimi (the page only). Each is one
  `WebVendor` entry: addresses, session cookie, page selectors and the API Source it stands in for (Kimi has none here). DeepSeek, Qwen, Z.ai and Copilot are not there: they
  keep their login in the page's local storage, which this design does not keep.
- **Instead of the API.** A signed-in, enabled account takes its company's API key's place for every step it can do, including a role set to that
  key's Source. The key is the fallback: for a step that needs more than chat, and when the account fails or is benched.
- **Where.** Android (a WebView) and desktop (the keeper's own Chromium-based browser). Not in the headless CLI.
- **Billing.** `ProviderBilling.Subscription`: your plan pays, nothing is metered, and the spend caps never count it. It is not `keyless` (it is not a free
  gateway: no pacing, no "free first" ordering). "Use my subscriptions first" prefers it, after a vendor's own command-line agent.
- **What it can do.** Chat and research, like Google AI Mode: one message in, one answer out, no tools and no structured output; it can take the whole
  rendered prompt (it is posted, not put in an address). It is given no MCP tools: a signed-in chat page is not a tool-calling API.

## Signing in

Evolve › Sources › the account › **Sign in to Claude** (or the site's own name).

- Android: a window with the site's own sign-in page. The password is typed into the site, never into the app. **Done** reads the cookies the site set,
  seals them with the Android Keystore (the same key and store as an API key; `AndroidProviderCredentialStore.writeSession`), and wipes the WebView's own copy.
- Desktop: the keeper's browser opens on the sign-in page with a throw-away profile and no debugging port, which Google's sign-in refuses. Close the window
  once signed in (on a Mac, quit that browser). The app then opens the profile unseen, reads the cookies over the DevTools protocol (this machine only),
  keeps them in the operating system's protected store (macOS Keychain, the Secret Service, or Windows DPAPI; `DesktopProviderCredentialStore.writeSession`,
  in pieces) and deletes the profile. With no protected place on this computer, sign-in says so and keeps nothing.
- The session is never written to the app's settings, the event log, a run's records or a trace. **Sign out** (or removing the Source) forgets it.
- A session that expired is reported as `Unauthorized: your Claude session has expired…`, which the app files as a rejected key: the Source is marked, and
  its page offers **Sign in again**.

## An ask: two routes

1. **Private route.** The kept cookies are replayed against the site's own chat service, with the browser identity the sign-in used (the same user agent;
   a site ties its checks to it). One throw-away conversation per ask, deleted afterwards where the site lets it (ChatGPT's is a temporary chat).
   - Claude: `/api/organizations`, then `chat_conversations`, then `…/completion` (event stream).
   - ChatGPT: `/api/auth/session` for a token, `…/sentinel/chat-requirements`, then `/backend-api/conversation` (event stream). A proof-of-work or
     human check cannot be answered, so that ask goes by the page.
   - Gemini: the app page for its request token and build label, then one form post to `StreamGenerate`; the answer is read from the position its page reads.
2. **Hidden page.** When the private route is refused (a login or challenge answer, a shape it no longer reads), the same ask runs on the site's own page in a
   browser the keeper never sees: the session cookies go in, the question is typed and sent, and the page's last answer is read until the site says it has
   stopped writing and it has stopped changing. The view, and every cookie it was given, is destroyed when the ask ends. A route that was refused is left
   alone for ten minutes, then tried once more.

Neither route works around a limit. A `429`, a "too many requests" event or a plan limit is said, and the ask fails with it (the engine fails over to
another Source and benches this one); the page is never used to get around it.

## Model and thinking

A signed-in account's row on its Source page opens **Model and thinking**. Type names as the site's page shows them.

- An id as the service writes it, with no thinking chosen, goes with the question by the private route (Claude and ChatGPT).
- Anything else goes by the hidden page: it opens the site's model menu, picks the entry by its name, then looks for the thinking in that menu, on the
  page and in a thinking menu. Capitals, spaces and punctuation do not count.
- A name the page does not show is passed over: the site's own choice answers, the row says which name was missing, and the log says so once.
- The menu selectors (`WebVendor.modelSelector`) are **not** checked against the live sites. Guest chats and Google AI Mode have no choice.

## Choices to know when changing it

- Separate Sources, not a mode of the API-key Sources: a different billing class, a different failure ("sign in again" instead of "replace the key"), and
  independent switches.
- The keeper adds one on purpose: a web account is never one of the keyless defaults.
- Desktop cookies are read at sign-in and replayed (not a persistent profile), so both platforms keep the session in the same kind of place and the hidden
  page starts clean every time.

## Risk, said plainly

- These are not official APIs. Each site's terms may forbid automated use of an account, a site may ask for a human check, rate limit more tightly than
  its own page does, or ban an account that looks automated. The Source's own description says so before the keeper signs in. The vendors' command-line agents
  (Evolve › Local agents) are the sanctioned way to use the same subscription; prefer them where they run.
- Google may refuse to sign in inside an embedded view. On Android the sign-in and chat views identify as Chrome (user agent and client hints,
  `ChromeIdentity.kt`), and Google may still refuse; use the site's email sign-in then.
- A kept session is as powerful as the account. It sits in the platform's protected store and is read at the moment it is used.

## Where it lives

`shared/…/WebSessions.kt` (vendors, the sign-in contract), `providers/llm/…/WebSession.kt` (the platform contract, `WebSessionApi`),
`shared/…/ModelChoices.kt` (the model and thinking chosen), `WebSessionRoutes.kt` (the three private routes and their parsers), `WebChatDriver.kt` and `ChatPageScripts.kt` (the page route),
`androidApp/…/AndroidWebSessions.kt` and `WebSignInActivity.kt`, `desktopApp/…/DesktopWebSessions.kt`. Tests: `WebSessionTest`, `WebSessionSourcesTest`,
`DesktopWebSessionsTest`.

## Guest chats

`chatgpt-guest` and `perplexity-guest` drive the same unseen page with no session: no key, no account, nothing stored. The site caps
what a visitor may ask and may demand a sign-in, which is reported as such. Not verified against the live sites.

## Sign in from your own browser (desktop)

For a site that will not sign you in inside Aive's window. Aive uses the session cookie your own browser already holds. Chrome, Edge,
Brave or Firefox (127 or later); Safari is not covered.

1. Add the extension once:
   - Chrome, Edge, Brave: open the extensions page, turn on Developer mode, "Load unpacked", pick the `browser-extension` folder.
   - Firefox: `about:debugging`, This Firefox, "Load Temporary Add-on", pick `browser-extension/manifest.json`. Firefox drops it at
     restart; a permanent install needs the add-on signed by Mozilla.
2. On the site's row in Sources choose "Use my browser sign-in".
3. Paste the code shown into the extension's button popup and press **Send my sign-in to Aive**.

The receiver listens on 127.0.0.1 only, for one sign-in, and answers only the code. The extension can read only the sites in its manifest,
and only sends when pressed. Not tried against a live site: a site may tie its cookie to the browser that got it and refuse the replay.
