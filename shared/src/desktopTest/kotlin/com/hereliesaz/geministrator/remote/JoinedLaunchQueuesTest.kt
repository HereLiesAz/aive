package com.hereliesaz.geministrator.remote

import com.hereliesaz.geministrator.ExternalWorkflowLaunchRequest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class JoinedLaunchQueuesTest {
    private fun request(id: Long, project: String) = ExternalWorkflowLaunchRequest(id, project, "Ship it")

    /** Both queues number from 1; joined, no two requests share an id and each goes back where it came from under its own number. */
    @Test
    fun requestsWithTheSameNumberStayApartAndGoBackToTheirOwnQueue() = runBlocking {
        val scope = CoroutineScope(Dispatchers.Default + Job())
        try {
            val remote = MutableStateFlow(listOf(request(1, "relay")))
            val agents = MutableStateFlow(listOf(request(1, "agent")))
            val joined = joinLaunchQueues(scope, remote, agents)
            assertEquals(listOf("relay", "agent"), joined.value.map { it.projectName })
            assertEquals(2, joined.value.map { it.requestId }.distinct().size)

            val back = mutableListOf<String>()
            joined.value.forEach { queued ->
                handJoinedLaunch(queued.requestId, remote = { back += "relay $it" }, agents = { back += "agent $it" })
            }
            assertEquals(listOf("relay 1", "agent 1"), back)

            remote.value = emptyList()
            assertEquals(listOf("agent"), withTimeout(10_000) { joined.first { it.size == 1 } }.map { it.projectName })
        } finally {
            scope.cancel()
        }
    }
}
