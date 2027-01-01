package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.repo_service_github_id_credential
import com.hereliesaz.geministrator.resources.repo_service_github_id_description
import com.hereliesaz.geministrator.resources.repo_service_gitlab_id_credential
import com.hereliesaz.geministrator.resources.repo_service_gitlab_id_description

data class RepositoryServiceCatalogEntry(
    val id: String,
    val displayName: String,
    val credentialUrl: String,
    val credentialLabel: String,
    val description: String,
    /** The same words as [description], as a string resource; the screen reads this one when it is set. */
    val descriptionRes: org.jetbrains.compose.resources.StringResource? = null,
    /** The same words as [credentialLabel], as a string resource. */
    val credentialLabelRes: org.jetbrains.compose.resources.StringResource? = null,
)

@androidx.compose.runtime.Composable
internal fun RepositoryServiceCatalogEntry.descriptionText(): String =
    descriptionRes?.let { org.jetbrains.compose.resources.stringResource(it) } ?: description

@androidx.compose.runtime.Composable
internal fun RepositoryServiceCatalogEntry.credentialLabelText(): String =
    credentialLabelRes?.let { org.jetbrains.compose.resources.stringResource(it) } ?: credentialLabel

object RepositoryServiceCatalog {
    const val GITHUB_ID = "github"
    const val GITLAB_ID = "gitlab"

    /**
     * What the Google sign-in keeps (GoogleSignIn.kt), in the same protected store as these services' tokens. It is not one of [entries]:
     * no agent is given it, it is not typed in by hand and it does not go into a setup file.
     */
    const val GOOGLE_ID = "google"

    val entries: List<RepositoryServiceCatalogEntry> = listOf(
        RepositoryServiceCatalogEntry(
            id = GITHUB_ID,
            displayName = "GitHub",
            credentialUrl = "https://github.com/settings/tokens/new?scopes=repo,workflow&description=The%20Aive",
            credentialLabel = "GitHub personal access token",
            credentialLabelRes = Res.string.repo_service_github_id_credential,
            description = "Repository operations and GitHub Actions for linked GitHub neighborhoods. Create a classic token with the repo and workflow scopes.",
            descriptionRes = Res.string.repo_service_github_id_description,
        ),
        RepositoryServiceCatalogEntry(
            id = GITLAB_ID,
            displayName = "GitLab",
            credentialUrl = "https://gitlab.com/-/user_settings/personal_access_tokens?name=The+Aive&scopes=api",
            credentialLabel = "GitLab personal access token",
            credentialLabelRes = Res.string.repo_service_gitlab_id_credential,
            description = "Repository branches and merge requests for linked GitLab neighborhoods. Create a token with the api scope.",
            descriptionRes = Res.string.repo_service_gitlab_id_description,
        ),
    )

    fun entry(id: String): RepositoryServiceCatalogEntry? = entries.firstOrNull { it.id == id }

    /** Whether the platform's repository credential store keeps something under [id]. */
    fun keeps(id: String): Boolean = id == GOOGLE_ID || entry(id) != null
}
