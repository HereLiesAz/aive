package com.hereliesaz.geministrator.hostbridge

import androidx.compose.runtime.compositionLocalOf

/** The Host desk the app's own screen answers requests on (Settings › Local agents). Null where the app has no two-way tie-in. */
val LocalHostDesk = compositionLocalOf<HostDesk?> { null }
