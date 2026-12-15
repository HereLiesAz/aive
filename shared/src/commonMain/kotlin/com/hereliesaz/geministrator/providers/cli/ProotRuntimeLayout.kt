package com.hereliesaz.geministrator.providers.cli

/**
 * What the phone's Linux runtime (a Termux prefix run under proot) needs in place, kept as plain functions so they can be tested
 * without a device. The prefix lives at `<root>/data/data/com.termux/files/usr`, so inside the guest there is no `/bin/sh` unless
 * the prefix's own folders are mapped to the places programs expect them, exactly as Termux's `termux-chroot` does. apt and dpkg
 * start maintainer scripts and hooks through `/bin/sh`, so without these maps proot reports "the program is a script and its
 * interpreter (eg. /bin/sh) was not found" and the install ends with no result.
 */
object ProotRuntimeLayout {
    /**
     * Folders of the prefix and where the guest sees them: the binds of `termux-chroot`, checked against termux-packages'
     * packages/proot/termux-chroot (`-b $PREFIX:/usr`, then `-b $PREFIX/$f:/$f` for bin etc lib share tmp var). That script passes no
     * `--link2symlink` or `-0` and sets no ANDROID_* variables; it also binds /data, /storage and others, which this app does not (its root
     * is its own private tree). (host path under the prefix, guest path)
     */
    private val chrootFolders = listOf("" to "/usr", "bin" to "/bin", "etc" to "/etc", "lib" to "/lib", "share" to "/share", "tmp" to "/tmp", "var" to "/var")

    /** `(host path, guest path)` pairs for [prefixHostPath], the prefix's folder on the host. */
    fun chrootBinds(prefixHostPath: String): List<Pair<String, String>> =
        chrootFolders.map { (folder, guest) -> (if (folder.isEmpty()) prefixHostPath else "$prefixHostPath/$folder") to guest }

    /** What was checked on the phone before or after a failed run. Each is a fact read from the file system, never a guess. */
    data class Facts(
        val abi: String?,
        val prootPresent: Boolean,
        val loaderPresent: Boolean,
        val tallocPresent: Boolean,
        val rootPresent: Boolean,
        val bashPresent: Boolean,
        val shPresent: Boolean,
    )

    /** The preconditions that failed, in words, or empty when every one holds. */
    fun failedPreconditions(facts: Facts, expectedAbi: String): List<String> = buildList {
        if (facts.abi != null && facts.abi != expectedAbi) add("this phone's architecture is ${facts.abi}, the runtime needs $expectedAbi")
        if (!facts.prootPresent) add("libproot.so is not in the app's native library folder")
        if (!facts.loaderPresent) add("libproot-loader.so is not in the app's native library folder")
        if (!facts.tallocPresent) add("libtalloc.so is not in the app's native library folder")
        if (!facts.rootPresent) add("the runtime folder is missing")
        if (!facts.bashPresent) add("bash is missing from the unpacked runtime")
        if (!facts.shPresent) add("sh is missing from the unpacked runtime")
    }

    /** One line for people, then the details (checks and the program's own text) for a "details" expansion. */
    data class Reason(val headline: String, val details: String?)

    fun split(message: String): Reason {
        val parts = message.split('\n', limit = 2)
        val headline = parts[0].trim().take(MAX_HEADLINE)
        return Reason(headline.ifBlank { "Preparing the Linux runtime failed." }, parts.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_DETAILS))
    }

    /** The message the runtime throws when a run printed no result: a headline, then a newline, then the checks and the raw diagnosis. */
    fun noResultMessage(step: String, failed: List<String>, diagnosis: String): String {
        val cause = failed.firstOrNull()?.replaceFirstChar { it.uppercase() } ?: "The runtime started but the script left no result"
        return "$step failed: $cause.\n" +
            (if (failed.isEmpty()) "Every file check passed. " else "Failed checks: ${failed.joinToString("; ")}. ") + diagnosis
    }

    const val MAX_HEADLINE = 160
    const val MAX_DETAILS = 1200
}
