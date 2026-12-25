package com.hereliesaz.geministrator

import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertTrue

class LoggedScopeTest {
    @Test
    fun aLaunchThatThrowsStopsNeitherTheScopeNorItsParent() = runBlocking {
        val parent = Job()
        val scope = loggedScope(coroutineContext + parent)
        scope.launch { error("a write failed") }.join()
        var ran = false
        scope.launch { ran = true }.join()
        assertTrue(ran)
        assertTrue(parent.isActive)
        parent.cancel()
    }
}
