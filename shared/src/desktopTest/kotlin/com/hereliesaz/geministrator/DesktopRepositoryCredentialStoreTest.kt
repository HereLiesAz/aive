package com.hereliesaz.geministrator

import java.util.prefs.Preferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopRepositoryCredentialStoreTest {
    private val protected = mutableMapOf<String, String>()
    private val service = RepositoryServiceCatalog.entries.first().id

    private fun withStore(backendWorks: Boolean = true, block: (DesktopRepositoryCredentialStore, Preferences) -> Unit) {
        val node = Preferences.userRoot().node("com/hereliesaz/aive/test-credentials-${System.nanoTime()}")
        try {
            val store = DesktopRepositoryCredentialStore(
                fallback = node,
                readProtected = protected::get,
                writeProtected = { id, secret -> backendWorks.also { if (it) protected[id] = secret } },
                deleteProtected = { protected.remove(it) },
            )
            block(store, node)
        } finally {
            node.removeNode()
        }
    }

    @Test
    fun aCredentialGoesOnlyToTheProtectedStore() = withStore { store, node ->
        node.put(service, "old plaintext")
        store.write(service, "  token-1  ")

        assertEquals("token-1", store.read(service))
        assertTrue(node.keys().isEmpty(), "nothing is left in the preferences: ${node.keys().toList()}")

        store.clear(service)
        assertNull(store.read(service))
    }

    @Test
    fun withNoProtectedStoreTheWriteFailsAndNothingIsKept() = withStore(backendWorks = false) { store, node ->
        assertFailsWith<IllegalArgumentException> { store.write(service, "token-1") }
        assertNull(store.read(service))
        assertTrue(node.keys().isEmpty())
    }

    @Test
    fun theGoogleSignInIsKeptThereButIsNotOneOfTheServices() = withStore { store, _ ->
        store.write(RepositoryServiceCatalog.GOOGLE_ID, "kept")

        assertEquals("kept", store.read(RepositoryServiceCatalog.GOOGLE_ID))
        // What the services are given, and what a setup file takes, does not have it.
        assertTrue(store.readAll().isEmpty())
        store.clear(RepositoryServiceCatalog.GOOGLE_ID)
        assertNull(store.read(RepositoryServiceCatalog.GOOGLE_ID))
    }

    @Test
    fun anUnknownServiceOrABlankCredentialIsRefused() = withStore { store, _ ->
        assertFailsWith<IllegalArgumentException> { store.write("not-a-service", "token") }
        assertFailsWith<IllegalArgumentException> { store.write(service, "   ") }
        assertTrue(protected.isEmpty())
    }
}
