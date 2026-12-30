# Play flavor permission audit

Read from `androidApp/src/main/AndroidManifest.xml` (the Play flavor has no manifest of its own; `src/github` adds the GitHub-only service, accessibility bridge, foreground-service and notification permissions, none of which reach Play). Checked on 2026-12-30 against the manifest inside the built Play bundle 0.105.52.4792: it holds these permissions, `com.android.vending.BILLING` (gone from the source since, with the Billing library) and the signature permission AndroidX adds for receivers that are not exported. The central release's post-build step already fails the Play bundle if it finds the accessibility bridge, `REQUEST_INSTALL_PACKAGES`, a FileProvider or the updater.

| Permission | Source | Needed for | Verdict |
|---|---|---|---|
| `INTERNET` | app manifest | Every provider, repository, Store and MCP call | Keep |
| `com.hereliesaz.aive.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` (signature, defined and used by the app) | AndroidX Core (library manifest) | Keeps receivers registered in code closed to other apps | Keep; no user-visible permission |
| `ACCESS_NETWORK_STATE` | app manifest | Checking connectivity before a run (also added by WorkManager) | Keep |
| `com.hereliesaz.aive.permission.REMOTE` (signature, defined by the app) | app manifest | Only apps signed with the owner's key (IDEaz) can bind `AiveRemoteService` | Keep; no user-visible permission |
| `WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED`, `FOREGROUND_SERVICE` | WorkManager (library manifest) | Deep REM scheduling | Present in the bundle; harmless without a declared foreground service type. If the Console demands a foreground-service declaration for the merged `FOREGROUND_SERVICE`, add `tools:node="remove"` for it in the app manifest (WorkManager does not need it for the app's use) |
| `FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS` | GitHub flavor only | Remote access service | Not in Play (`REMOTE_ACCESS_AVAILABLE=false`) |

Nothing requests location, contacts, camera, microphone, storage, SMS, phone, accounts or exact alarms. Files are written through the system file picker.

That bundle also held ONNX Runtime's `TelemetryInitializer` provider, which sets up reporting to Microsoft. The app's manifest removes it now, and `MergedManifestTest` checks the merged manifest for it and for the Billing permission.

To confirm the merged list again: Play Console → App bundle explorer, or `base/manifest/AndroidManifest.xml` in the `aive-android-play-release` artifact of a Build and Deploy run.
