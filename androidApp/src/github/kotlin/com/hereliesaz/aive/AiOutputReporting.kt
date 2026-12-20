package com.hereliesaz.aive

import android.content.Context
import com.hereliesaz.geministrator.AiOutputReport

/** The GitHub release build has no Report link: only Google Play's AI-generated content policy asks for one (see the Play build). */
internal object AiOutputReporting {
    const val isSupported: Boolean = false

    fun handler(context: Context): ((AiOutputReport) -> Unit)? = null
}
