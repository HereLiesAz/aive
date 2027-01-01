package com.hereliesaz.geministrator

/*
 * Signing in with Google, for the app's own hidden folder in the keeper's Drive and nothing else (docs/Google-Drive.md). Each platform does it
 * Google's way for that platform: a desktop through the system browser (DesktopGoogleSignIn), a phone through Google Play services
 * (AndroidGoogleSignIn). What [GoogleSignIn.signIn] returns is what the platform's repository credential store keeps, beside GitHub's token,
 * under [RepositoryServiceCatalog.GOOGLE_ID].
 */

/** The one thing asked for; it is also `DRIVE_APP_DATA_SCOPE` in rust/crates/aive-rules/src/google.rs. */
const val GOOGLE_DRIVE_SCOPE: String = "https://www.googleapis.com/auth/drive.appdata"

/** Google, or Drive, said no. The message carries no token. */
open class GoogleDriveException(message: String) : Exception(message)

/** What is kept is no longer accepted (withdrawn, or expired): only signing in again helps. */
class GoogleSignedOutException : GoogleDriveException("Google no longer allows this app in. Sign in again.")

/** The platform's way of signing in with Google. A platform or build with no client id for it has none. */
interface GoogleSignIn {
    /**
     * Asks the keeper to let the app into its folder in their Drive, opening [openPage] where the platform needs a browser, and returns what
     * to keep. Suspends until they answer.
     */
    suspend fun signIn(openPage: (String) -> Unit): String

    /** A token good for a request now, made from what was [kept]. [refused] is a token Drive has just turned down, not to be handed out again. */
    suspend fun accessToken(kept: String, refused: String? = null): String

    /** The app's folder in the Drive of whoever [kept] belongs to. */
    fun drive(kept: String): GoogleDrive
}
