package com.hereliesaz.geministrator.providers.llm

internal actual fun liveEnv(name: String): String? = System.getenv(name)

internal actual fun skipUnless(optedIn: Boolean) {
    org.junit.Assume.assumeTrue("live verification is not opted in", optedIn)
}
