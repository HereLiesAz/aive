package com.hereliesaz.geministrator.platform

import kotlin.test.Test
import kotlin.test.assertEquals

class LibraryTelemetryTest {
    @Test
    fun nativeCodeInThisProcessSeesTheSwitchThrown() {
        LibraryTelemetry.switchOff()
        assertEquals("1", LibraryTelemetry.onnxRuntimeSwitch())
        assertEquals("true", System.getProperty(LibraryTelemetry.DJL_SWITCH))
    }
}
