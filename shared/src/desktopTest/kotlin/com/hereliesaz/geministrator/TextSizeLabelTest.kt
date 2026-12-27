package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.textsize_option
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals

/** Compose resources do not unescape `%%`, so a percent sign is written once. */
class TextSizeLabelTest {
    @Test
    fun aTextSizeReadsWithOnePercentSign() = runBlocking {
        for (step in TextScaleSteps.steps) assertEquals("$step%", getString(Res.string.textsize_option, step))
    }
}
