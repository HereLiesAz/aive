package com.hereliesaz.geministrator.update

/**
 * The desktop installers carry a three-part version made of the release line and the build number (`1.<major * 100 + minor>.<build>`, see
 * desktopApp/build.gradle.kts), not the four-part version name, so the patch part is not known at run time. Builds are numbered upward
 * across patches, so a build is compared by its release line and build number alone: both sides are read as `MAJOR.MINOR.0.BUILD`.
 */
object DesktopUpdateOffer {
    /** The installed build as `MAJOR.MINOR.0.BUILD` from the packager's version (`jpackage.app-version`), or null for a development run or an unreadable value. */
    fun installedVersion(packaged: String?): String? {
        val parts = packaged?.trim()?.split('.') ?: return null
        if (parts.size != 3 || parts[0] != "1") return null
        val line = parts[1].toIntOrNull() ?: return null
        val build = parts[2].toIntOrNull() ?: return null
        return "${line / 100}.${line % 100}.0.$build"
    }

    private fun lineAndBuild(version: String): String? {
        val parts = version.trim().removePrefix("v").substringBefore('-').split('.')
        if (parts.size != 4 || parts.any { it.toLongOrNull() == null }) return null
        return "${parts[0]}.${parts[1]}.0.${parts[3]}"
    }

    /** [latest] when it is strictly newer than the installed build; null when it is not, when nothing was found, or when the installed build is unknown. */
    fun offer(latest: GithubRelease?, packaged: String?): GithubRelease? {
        latest ?: return null
        val installed = installedVersion(packaged) ?: return null
        val candidate = lineAndBuild(latest.version) ?: return null
        return latest.takeIf { isNewerVersion(candidate, installed) }
    }

    /** The asset names of a desktop release: an installer for any of the three systems, named `TheAive-<version>.<ext>`. */
    val installerName: Regex = Regex("^TheAive-(.+)\\.(msi|deb|dmg)$")
}
