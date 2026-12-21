package com.hereliesaz.geministrator

import uniffi.aive_ffi.abiVersion

/**
 * Loads `aive_ffi` (rust/crates/aive-ffi) once and checks it is the build this app expects. There is no fallback: if the
 * library is missing, built for another CPU, or from another API version, every call says so with [NativeCoreUnavailable].
 * UniFFI itself checks its contract version and each function's checksum while loading, so a stale library cannot be misused.
 */
internal object NativeCore {
    /** Must equal `ABI_VERSION` in rust/crates/aive-ffi/src/lib.rs. */
    const val EXPECTED_ABI_VERSION: UInt = 48u

    private val failure: NativeCoreUnavailable? = try {
        val found = abiVersion()
        if (found != EXPECTED_ABI_VERSION) {
            NativeCoreUnavailable("the library reports ABI version $found but this app needs $EXPECTED_ABI_VERSION; rebuild it (docs/NATIVE-LIBRARIES.md)")
        } else null
    } catch (e: LinkageError) {
        NativeCoreUnavailable("the library 'aive_ffi' did not load (${e.message ?: e::class.simpleName}); build it for this platform (docs/NATIVE-LIBRARIES.md)", e)
    } catch (e: RuntimeException) {
        // UniFFI's own contract or checksum check, or JNA unable to find or map the library.
        NativeCoreUnavailable("the library 'aive_ffi' is not usable (${e.message ?: e::class.simpleName}); rebuild it (docs/NATIVE-LIBRARIES.md)", e)
    }

    /** Throws [NativeCoreUnavailable] unless the native core loaded and matches. */
    fun require() {
        failure?.let { throw it }
    }
}
