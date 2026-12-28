package com.hereliesaz.geministrator

import com.russhwolf.settings.MapSettings
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class GitHubIdentityTest {
    @AfterTest
    fun reset() = GitHubIdentity.useStore(null)

    @Test
    fun whoSignedInSurvivesARestartAndIsForgottenOnDisconnect() {
        val store = DurableUiStateStore(MapSettings())
        GitHubIdentity.useStore(store)
        assertNull(GitHubIdentity.account)
        GitHubIdentity.account = GitHubAccount("az", "Az", "AQID")
        GitHubIdentity.useStore(store)
        assertEquals(GitHubAccount("az", "Az", "AQID"), GitHubIdentity.account)
        GitHubIdentity.account = null
        GitHubIdentity.useStore(store)
        assertNull(GitHubIdentity.account)
    }
}
