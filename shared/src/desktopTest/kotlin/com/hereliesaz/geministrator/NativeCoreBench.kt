package com.hereliesaz.geministrator

/**
 * What the calls into the native core cost on the desktop JVM, marshalling included ([benchJson]). Not a test: run it with
 * `./gradlew :shared:benchAiveFfi`. A phone is not measured here.
 */
fun main() {
    benchJson()
}
