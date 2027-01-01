package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DesktopRenderApiTest {
    @Test
    fun `Windows draws with OpenGL unless another renderer was asked for`() {
        assertEquals("OPENGL", preferredRenderApi("Windows 11", null))
        assertNull(preferredRenderApi("Windows 11", "DIRECT3D"))
        assertNull(preferredRenderApi("Mac OS X", null))
        assertNull(preferredRenderApi("Linux", null))
    }
}
