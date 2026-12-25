# Google Play store listing

Text for the Play Console **Main store listing**, written from the README and `docs/`. Overrulable defaults; change the text here, not only in the Console. Images: see [`README.md`](README.md) (generator `tools/play_store_assets.py`; screenshots must be captured from the real app).

## Text

| Field | Limit | Text |
|---|---|---|
| App name | 30 | The Aive |
| Short description | 80 | A living 3D swarm of AI agents that does your work, with you in charge. |
| Category | | Tools (alternative: Productivity) |
| Tags | | Developer tools, Productivity, AI |
| Contact email | | the owner's support address (owner enters it in the Console) |
| Website | | https://hereliesaz.github.io/aive/ |
| Privacy policy | | https://hereliesaz.github.io/aive/privacy (built from `docs/PRIVACY.md` by `site/legal_pages.py`; the manifest names the same URL) |

### Full description (limit 4000)

The Aive is a swarm of AI agents you can watch. Say what you want done and a hive begins the work: a 3D world of living creatures, one for every step of your workflow, drawn from what is really happening. Nothing in the world is decoration. A creature that is working looks like it is working; one that is stuck or waiting on you looks that way too.

You stay in charge. Plans are shown to you before anything runs, and the hive stops and asks when it needs a decision: approve a plan, send it back, allow a tool. There are no other screens. The keeper is asked, and decides, inside the world.

Bring your own AI. Connect the providers and agents you already use (hosted model APIs with your own key, a model on your phone, your own accounts, coding agents, GitHub Actions). The Aive sends them only the work you assign. Free keyless gateways are switched on by default on a fresh install, so with no source of your own, work you start can go to one of them; they are used last, and you can remove them in Settings. The privacy policy says so plainly.

It remembers. The Aive keeps agent memory and a short receipt of each action on your device, so the hive learns your habits and picks up where it stopped. The app sends nothing on its own for that; if Android backup is on, your device backup includes the memory, and a memory stage you move to a hosted model sends it excerpts. You can export it or back it up under a passphrase you choose.

What it is built for:
- Governed workflows: a graph of work staffed by roles, providers or automation, with approval gates and spend caps.
- Coding work on your repositories (GitHub, GitLab), with changes landing on branches you can review.
- Creatures you can raise, evolve and acquire; some breeds are one-time purchases.

No ads and no tracking. No analytics unless you turn on sharing with the maintainer. Open source under the Apache License 2.0: https://github.com/HereLiesAz/aive

### What's new

`fastlane/metadata/android/en-US/changelogs/whatsnew-en-US` (500-character limit). The central Play release reads it from there and prefers it to the commit-subject list its pre-build step writes to `default.txt`. Edit the file before each release you want worded by hand.

## Graphics

| Asset | Spec (Play) | File |
|---|---|---|
| App icon | 512×512 32-bit PNG, ≤1 MB | `play-icon-512.png` |
| Feature graphic | 1024×500 JPEG or 24-bit PNG, no alpha | `feature-graphic-1024x500.png` |
| Phone screenshots | 2–8, 320–3840 px per side, long side ≤2× short side; 4 at ≥1080 px recommended | captured by the owner or an emulator run, normalised by `tools/play_store_assets.py` |
| 7-inch and 10-inch tablet screenshots | optional, same limits | optional; the landscape capture serves |

Screenshots must show the real world and HUD, not marketing mock-ups (Play's metadata policy). Alt text is in `README.md`.

## Content rating questionnaire (IARC) — drafted from the app's behaviour

| Question | Answer | Why |
|---|---|---|
| Category | Utility, Productivity, Communication or Other (not Game) | A workflow tool |
| Violence | None | The world is a stylised ecosystem of creatures; no depiction of harm to people or realistic animals |
| Sexual content, nudity | None | None in the app. Model output is whatever the keeper's chosen providers return |
| Profanity or crude humour | None in the app's own content | As above |
| Controlled substances | None | |
| Gambling, simulated gambling | None | Breed purchases are fixed-price items, not chance-based |
| User-to-user communication | No | No accounts, chat rooms or social features |
| Shares user-provided content or location with others | Content: yes, with the AI providers and repositories the keeper connects. Location: no | See `DATA_SAFETY.md` |
| Unrestricted web access | No | Only the sign-in pages of services the keeper chose, and HTTPS requests to providers |
| Digital purchases | Yes | Breeds through Google Play Billing |
| Generative AI | Yes (content comes from third-party models the keeper connects) | See the AI-generated content note in `docs/RELEASE-CHECKLIST.md` |

Expected result: Everyone / PEGI 3-class, subject to the questionnaire's AI and purchase flags. The owner enters the answers; the Console computes the rating.

## Other App content declarations

| Declaration | Answer |
|---|---|
| Ads | No ads |
| App access | All functionality available without login; reviewers need no credentials. To exercise a workflow they need an AI source: give review instructions that name a keyless gateway (works with no key) |
| Target audience | 18 and over (not a children's app) |
| News app, COVID, government | No |
| Financial features, health | None |
| Data safety | `DATA_SAFETY.md` |
| Foreground services | None declared in the Play build |
| Advertising ID | Not used (no ads SDK). The Console asks; answer No |
