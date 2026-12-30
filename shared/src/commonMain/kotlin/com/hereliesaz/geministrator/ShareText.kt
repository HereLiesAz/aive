package com.hereliesaz.geministrator

import androidx.compose.runtime.staticCompositionLocalOf

/** Hands text to the system's share sheet. Null where the platform has none (the desktop), and then no control offers it. */
val LocalShareText = staticCompositionLocalOf<((String) -> Unit)?> { null }
