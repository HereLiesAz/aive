package com.hereliesaz.geministrator.update

import java.net.HttpURLConnection
import java.net.URL

/** Reads the app's release feed over HTTPS, bounded in size and time, for the platforms that run on the JVM. Blocking: call it off the main thread. */
object GithubReleaseFetch {
    fun latest(assetName: Regex, userAgent: String): GithubRelease? {
        val connection = (URL(GithubReleases.RELEASES_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            requestMethod = "GET"
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", userAgent)
        }
        return try {
            if (connection.responseCode !in 200..299) error("GitHub release check failed with HTTP ${connection.responseCode}")
            GithubReleases.parseLatest(connection.inputStream.use { readBoundedText(it, GithubReleases.MAX_FEED_BYTES) }, assetName)
        } finally {
            connection.disconnect()
        }
    }
}

/** The stream as UTF-8 text, failing as soon as more than [maxBytes] bytes arrive. */
fun readBoundedText(stream: java.io.InputStream, maxBytes: Int): String {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = stream.read(buffer)
        if (count < 0) break
        if (out.size() + count > maxBytes) error("The release feed is larger than $maxBytes bytes")
        out.write(buffer, 0, count)
    }
    return out.toString(Charsets.UTF_8.name())
}
