package com.hereliesaz.geministrator

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Who is signed in to GitHub: [avatar] is the picture's bytes in Base64, so it shows with no network once read. */
@Serializable
data class GitHubAccount(
    val login: String,
    val name: String? = null,
    val avatar: String? = null,
    /** A hash of the token this was read with, never the token: a name is shown only beside the token it belongs to. */
    val credential: Int = 0,
)

/**
 * The keeper's identity in the app, taken from their GitHub sign-in. It is optional and only ever shown: nothing is locked behind it,
 * and there is no account on any server of ours. Kept in the app's durable UI state; disconnecting GitHub forgets it.
 */
object GitHubIdentity {
    private const val KEY = "identity.github"

    private var override: DurableUiStateStore? = null
    private var loaded = false
    private var current: GitHubAccount? by mutableStateOf(null)

    private fun store(): DurableUiStateStore? = override ?: runCatching { DurableUiState.store }.getOrNull()

    /** Tests: read [store] (null: the app's own) and forget what was loaded. */
    internal fun useStore(store: DurableUiStateStore?) {
        override = store
        loaded = false
        current = null
    }

    var account: GitHubAccount?
        get() {
            if (!loaded) {
                loaded = true
                current = runCatching { store()?.getString(KEY)?.takeIf(String::isNotBlank)?.let { Json.decodeFromString<GitHubAccount>(it) } }.getOrNull()
            }
            return current
        }
        set(value) {
            loaded = true
            current = value
            runCatching { store()?.putString(KEY, value?.let { Json.encodeToString(it) }.orEmpty()) }
        }
}
