package com.hereliesaz.aive

import android.app.Application
import android.content.pm.PackageManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What the libraries add to the app's manifest when it is merged: nothing that reports usage to a library's maker, and nothing that sells. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MergedManifestTest {
    private val packageInfo = RuntimeEnvironment.getApplication().let { app ->
        @Suppress("DEPRECATION")
        app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PROVIDERS or PackageManager.GET_PERMISSIONS)
    }

    @Test
    fun theModelLibraryDoesNotStartItsUsageReporting() {
        val providers = packageInfo.providers.orEmpty().map { it.name }
        assertTrue(providers.isNotEmpty(), "the merged manifest was read")
        assertEquals(emptyList(), providers.filter { it.startsWith("ai.onnxruntime") })
    }

    @Test
    fun theAppAsksForNoBillingPermission() {
        val permissions = packageInfo.requestedPermissions.orEmpty().toList()
        assertTrue(android.Manifest.permission.INTERNET in permissions, "the merged manifest was read")
        assertEquals(emptyList(), permissions.filter { "BILLING" in it })
    }
}
