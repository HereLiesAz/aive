package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.runComposeUiTest
import com.hereliesaz.geministrator.domain.RepositorySource
import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class GitHubAccountRowTest {
    @AfterTest
    fun reset() = GitHubIdentity.useStore(null)

    /** Regression: a token kept before names were shown, or imported over another account's, is asked about when the row opens. */
    @Test
    fun aKeptTokenIsAskedWhoseItIsAndReplacesAStaleName() {
        GitHubIdentity.useStore(DurableUiStateStore(MapSettings()))
        GitHubIdentity.account = GitHubAccount("old", credential = "old-token".hashCode())
        val login = GitHubDeviceLogin(HttpClient(MockEngine { respond("""{"login":"new"}""") }))
        val actions = RepositoryActions(setOf(RepositorySource.GitHub, RepositorySource.GitLab), setOf(RepositoryServiceCatalog.GITHUB_ID, RepositoryServiceCatalog.GITLAB_ID), { _, _ -> }, {}, login, "new-token")
        runComposeUiTest {
            setContent { LoadAzphaltFonts(); Column { RepositoriesSection(actions) } }
            waitUntil { onAllNodesWithTag("repo-github-account").fetchSemanticsNodes().isNotEmpty() }
            // Under GitHub only: a GitLab connection is someone else.
            assertEquals(1, onAllNodesWithTag("repo-github-account").fetchSemanticsNodes().size)
        }
        assertEquals("new", GitHubIdentity.account?.login)
    }
}
