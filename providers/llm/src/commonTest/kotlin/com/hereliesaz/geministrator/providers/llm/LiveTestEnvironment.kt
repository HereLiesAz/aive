package com.hereliesaz.geministrator.providers.llm

/**
 * Reads a live-verification setting such as `AIVE_LIVE_RUNTIME_VERIFICATION`, or null when unset.
 *
 * Desktop and the Android host tests read the process environment. An Android device reads instrumentation arguments
 * (`-Pandroid.testInstrumentationRunnerArguments.<NAME>=<value>`).
 */
internal expect fun liveEnv(name: String): String?

/** Ends the calling test as skipped, not passed, unless [optedIn]. */
internal expect fun skipUnless(optedIn: Boolean)
