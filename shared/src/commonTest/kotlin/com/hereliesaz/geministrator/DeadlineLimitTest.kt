package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TimeLimit
import com.hereliesaz.geministrator.persistence.SettingsWorkflowPersistence
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlin.test.Test
import kotlin.test.assertEquals

class DeadlineLimitTest {
    private val json = SettingsWorkflowPersistence.defaultJson

    @Test fun keeperLimitRoundTrips() {
        for (limit in listOf(TimeLimit.Auto, TimeLimit.Off, TimeLimit.Minutes(20))) {
            val task = TaskDefinition(TaskDefinitionId("t"), "T", "o", null, timeLimit = limit)
            assertEquals(limit, json.decodeFromString<TaskDefinition>(json.encodeToString(task)).timeLimit)
        }
    }

    @Test fun minutesAreCoercedToTheKeepersRange() {
        assertEquals(TimeLimit.Minutes(1), TimeLimit.minutes(0))
        assertEquals(TimeLimit.Minutes(480), TimeLimit.minutes(9999))
    }
}
