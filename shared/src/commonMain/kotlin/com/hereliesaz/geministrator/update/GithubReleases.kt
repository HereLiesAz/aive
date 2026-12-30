package com.hereliesaz.geministrator.update

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** A published build of the app: its version, the GitHub page the person opens to get it, and its file when GitHub gives enough to check it. */
data class GithubRelease(val version: String, val pageUrl: String, val file: GithubReleaseFile? = null)

/** A release asset that can be downloaded and checked: its name, its address in this repository's releases, GitHub's SHA-256 of it, and its size. */
data class GithubReleaseFile(val name: String, val url: String, val sha256: String, val sizeBytes: Long)

/** The app's GitHub release feed, read the same way by every platform; each platform says which asset names are its own. */
object GithubReleases {
    const val RELEASES_URL = "https://api.github.com/repos/HereLiesAz/aive/releases?per_page=5"
    const val RELEASES_PAGE_URL = "https://github.com/HereLiesAz/aive/releases"
    const val MAX_FEED_BYTES = 2 * 1024 * 1024
    private const val GITHUB_PAGE_PREFIX = "https://github.com/"
    private const val DOWNLOAD_PREFIX = "https://github.com/HereLiesAz/aive/releases/download/"
    private val SAFE_NAME = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,199}")
    private val SHA256 = Regex("[0-9a-f]{64}")

    /**
     * Newest build across all non-draft releases in [document] (the releases API array) whose asset name matches [assetName]
     * (its first group is the version). A release can hold many builds (the rolling release holds one per build), so the newest is
     * the highest version over every matching asset, not the first one listed. Prereleases are included: the release workflow
     * publishes them as such. A release page outside github.com falls back to the releases list, and [GithubRelease.file] is null for an
     * asset with no SHA-256, no size, or an address outside this repository's releases.
     */
    fun parseLatest(document: String, assetName: Regex): GithubRelease? =
        Json.parseToJsonElement(document).jsonArray.asSequence()
            .map { it.jsonObject }
            .filterNot { it["draft"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() == true }
            .flatMap { release ->
                val page = release["html_url"]?.jsonPrimitive?.content
                    ?.takeIf { it.startsWith(GITHUB_PAGE_PREFIX) }
                    ?: RELEASES_PAGE_URL
                release["assets"]?.jsonArray.orEmpty().asSequence().mapNotNull { asset ->
                    val name = asset.jsonObject["name"]?.jsonPrimitive?.content ?: return@mapNotNull null
                    val version = assetName.matchEntire(name)?.groupValues?.getOrNull(1) ?: return@mapNotNull null
                    GithubRelease(version = version, pageUrl = page, file = fileOf(asset.jsonObject, name))
                }
            }
            .reduceOrNull { best, candidate -> if (isNewerVersion(candidate.version, best.version)) candidate else best }

    private fun fileOf(asset: JsonObject, name: String): GithubReleaseFile? {
        val url = asset["browser_download_url"]?.jsonPrimitive?.content?.takeIf { it.startsWith(DOWNLOAD_PREFIX) && it.endsWith("/$name") } ?: return null
        val sha256 = asset["digest"]?.jsonPrimitive?.content?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.lowercase()?.takeIf(SHA256::matches) ?: return null
        val size = asset["size"]?.jsonPrimitive?.content?.toLongOrNull()?.takeIf { it > 0L } ?: return null
        if (!SAFE_NAME.matches(name) || ".." in name || url.any(Char::isWhitespace)) return null
        return GithubReleaseFile(name, url, sha256, size)
    }
}

/**
 * True when [candidate] is a later version than [current]. Dotted numeric parts compare in order;
 * a non-numeric or oversized part counts as 0. At equal numbers a final release is newer than a
 * pre-release of it (`1.0.0` > `1.0.0-rc1`), and a pre-release is never newer than the final.
 */
fun isNewerVersion(candidate: String, current: String): Boolean {
    fun split(value: String): Pair<List<Long>, Boolean> {
        val trimmed = value.trim().removePrefix("v")
        val numbers = trimmed.substringBefore('-').split('.').map { it.toLongOrNull() ?: 0L }
        return numbers to trimmed.contains('-')
    }

    val (left, leftPre) = split(candidate)
    val (right, rightPre) = split(current)
    val size = maxOf(left.size, right.size)
    for (index in 0 until size) {
        val a = left.getOrElse(index) { 0L }
        val b = right.getOrElse(index) { 0L }
        if (a != b) return a > b
    }
    return rightPre && !leftPre
}
