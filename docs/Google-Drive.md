# Google Drive

Sealed memory backups and synced memory in your own Google Drive, beside the [private GitHub repository](Private-Repository.md). The app
uses one hidden folder that only it can open. It is there only in a build that has a Google client id, and nothing is sent until you sign
in and ask.

Built 2027-01-01. Not compiled or run when written, and never tried against Google.

## Signing in

Settings → Repositories → **Google Drive** → **Sign in with Google**.

- **Computer.** Google's page opens in your browser. Its answer comes back to a port on this computer's loopback address
  (`127.0.0.1`), protected by PKCE and a one-time `state`. The app waits five minutes.
- **Phone.** Google Play services shows its own screen. A phone without Google Play services cannot sign in.

What is asked for is `https://www.googleapis.com/auth/drive.appdata` only: the app's own folder in Drive. It cannot see your files, your
mail or your address.

**What is kept on the device.** On a computer, Google's refresh token, in the same protected store as the GitHub token (Keychain, Secret
Service or Windows DPAPI). On a phone, only the fact that you signed in, encrypted under the Android Keystore; Google Play services holds
the tokens and the app gets an hour's access at a time. It is not in a setup file.

**Disconnect** deletes what the device keeps. It does not withdraw the app's access at Google, because Google withdraws it for every
device at once (and for anything else registered in the same Google Cloud project). To do that, remove the app in your
[Google Account's third-party connections](https://myaccount.google.com/connections).

## What goes into the folder

~~~
backup-<installation>.aive-memory   the sealed memory backup, when you ask
sync-<installation>.aive-memory     the sealed memory this installation shares, when sync is on
~~~

Both are sealed exactly as a [backup](PRIVACY.md) is, under a passphrase you type. Produced files and archived hives are **not** sent to
Drive; those go to the private repository.

`<installation>` is a random number the app makes for itself. Drive cannot be told "write only if nobody else has written since", so
devices do not share a file: each writes only its own and reads everyone's.

### Backups

Settings → Memory → **Back up to Google Drive** and **Restore from Google Drive**. Backing up writes over this installation's own backup
and no other. Restoring brings in every installation's backup that the passphrase opens, and says how many did not open; so a new or
emptied device that backs up first cannot take the place of another's.

### Sync

Under Google Drive in Settings → Repositories: **Sync memory through Google Drive**, off until you switch it on, then a passphrase and
**Sync now**. On each device, switch it on, type the same passphrase and press it.

The rules are the [repository sync's](Private-Repository.md#sync-memory-across-devices): what matches is discarded, what is new is added,
two versions of one record are both kept, and nothing is replaced or removed. Every other installation's file is opened before any is
brought in, so one that the passphrase does not open changes nothing and nothing is written. This installation's file is written only when
it holds something that no single file there already holds.

The two syncs are separate: switching one on does not switch the other, and neither runs by itself.

## Limits

- The app never deletes from the folder. An installation that was removed or reset leaves its files behind. To clear them all, open
  Drive's Settings → Manage apps and delete the app's hidden data; uninstalling the app from Drive does the same.
- Each sealed file must stay under 64 MiB. Every installation keeps a whole copy, and they count against your Drive storage.

## Using Gemini through your Google account

Not built. Google's documentation (read 2027-01-01) gives a third-party app no way to use your own Gemini plan:

- A Gemini API call made with your sign-in is counted against, and billed to, a
  [Google Cloud project](https://docs.cloud.google.com/docs/quotas/quota-project): the app maker's, or one you set up yourself. It does
  not draw on Google AI Pro or Ultra. Subscribers' plans apply inside Google AI Studio and Google's own tools
  ([plans](https://aistudio.google.com/docs/google-ai-plans)); Google's pilot for
  [other apps](https://aistudio.google.com/docs/google-ai-plan-in-other-apps) lists them by name, and The Aive is not one.
- It would need the much wider `cloud-platform` permission ([OAuth for the Gemini API](https://aistudio.google.com/docs/oauth)).

What works today: your own AI Studio API key, the Gemini web page session, or the Gemini CLI and Antigravity signed in with your account
([local agents](Local-CLI-Agents.md)).

## Setting it up (whoever builds the app)

In the Google Cloud console:

1. Pick a project and enable the **Google Drive API**.
2. **Google Auth Platform**: app name, support email, privacy policy `https://hereliesaz.github.io/aive/privacy`, audience **External**,
   publishing status **In production**. In *Testing*, sign-ins expire after seven days and only listed test users (100) can sign in.
3. **Data access**: add `.../auth/drive.appdata`. It is a non-sensitive scope. Showing a name and logo on Google's screen needs
   [brand verification](https://developers.google.com/identity/protocols/oauth2/production-readiness/brand-verification).
4. **Clients → Desktop app.** Gives a client id and a client secret. No redirect address is registered for it.
5. **Clients → Android**, once for each signing certificate: package name `com.hereliesaz.aive` and the certificate's SHA-1. Play's
   copy is signed with Play's own key (Play Console → App integrity → App signing), the GitHub release APK with the release keystore.
   Without the Android client for a certificate, sign-in fails in builds signed with it.

A "Web application" client, such as the [Claude connector](../connector/README.md)'s, does not work for either. In the connector's
project, the connector and the app share one consent screen and its name.

Then give the build these Gradle properties:

| Property | Value | Where |
|---|---|---|
| `aive.googleOAuthDesktopClientId` | the Desktop client's id (public) | `gradle.properties`; the release build takes it from `GOOGLE_DESKTOP_CLIENT_ID` of the `aive` environment |
| `aive.googleOAuthDesktopClientSecret` | the Desktop client's secret | **outside the repository**: `~/.gradle/gradle.properties`; the release build takes it from the secret `GOOGLE_DESKTOP_CLIENT_SECRET` of the `aive` environment |
| `aive.googleOAuthAndroidClientId` | an Android client's id (public) | `gradle.properties`; the release build takes it from `GOOGLE_ANDROID_CLIENT_ID` of the `aive` environment |

The Android id is never sent: Google knows the app by package name and certificate. Its presence is what offers the option. The desktop
secret ends up inside the built app, where anyone who has the app can read it; Google says installed apps cannot keep one, and PKCE is
what protects the sign-in. A blank desktop client id leaves the computer without the option.

Code: `rust/crates/aive-rules/src/google.rs`, `GoogleSignIn.kt`, `GoogleDrive.kt`, `DesktopGoogleSignIn.kt`, `AndroidGoogleSignIn.kt`,
`memory/MemorySync.kt`, `memory/MemoryBackup.kt`; tests: `DesktopGoogleSignInTest.kt`, `memory/GoogleDriveMemoryTest.kt`.
