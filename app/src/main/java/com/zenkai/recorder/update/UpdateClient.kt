package com.zenkai.recorder.update

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Pure HTTPS GitHub Releases REST API client & APK downloader (zero extra dependencies).
 * Enforces HTTPS-only host allowlists on initial requests and every redirect hop.
 */
object UpdateClient {
    class HttpError(val code: Int) : IOException("HTTP $code")
    class UntrustedUrl(url: String) : SecurityException("Untrusted URL: $url")
    class TooLarge(bytes: Long) : IOException("APK exceeds maximum size limit: $bytes")
    class Cancelled : IOException("cancelled")

    private const val CONNECT_TIMEOUT_MS = 12_000
    private const val READ_TIMEOUT_MS = 25_000

    /** Parses a GitHub Releases JSON array and selects the newest stable (non-draft, non-prerelease) APK release. */
    fun parseLatestStableRelease(jsonText: String): ReleaseInfo? {
        val arr = JSONArray(jsonText)
        for (i in 0 until arr.length()) {
            val rel = arr.optJSONObject(i) ?: continue
            if (rel.optBoolean("draft", true)) continue
            if (rel.optBoolean("prerelease", true)) continue
            val tag = rel.optString("tag_name").trim()
            val htmlUrl = rel.optString("html_url").trim()
            if (tag.isEmpty() || !UpdateSecurity.isAllowedUrl(htmlUrl)) continue
            val assets = rel.optJSONArray("assets") ?: continue
            val apkAsset = pickApkAsset(assets) ?: continue
            val downloadUrl = apkAsset.optString("browser_download_url").trim()
            if (!UpdateSecurity.isAllowedUrl(downloadUrl)) continue
            val body = rel.optString("body", "").trim()
            return ReleaseInfo(
                tagName = tag,
                title = rel.optString("name").trim().ifEmpty { tag },
                releaseNotes = body,
                publishedAt = rel.optString("published_at", "").trim(),
                htmlUrl = htmlUrl,
                assetName = apkAsset.optString("name").trim(),
                downloadUrl = downloadUrl,
                assetSize = apkAsset.optLong("size", -1L),
                expectedSha256 = UpdateSecurity.parseSha256Digest(apkAsset.optString("digest", "")),
                advertisedVersionCode = UpdateSecurity.parseAdvertisedVersionCode(body),
            )
        }
        return null
    }

    private fun pickApkAsset(assets: JSONArray): JSONObject? {
        var fallback: JSONObject? = null
        for (j in 0 until assets.length()) {
            val a = assets.optJSONObject(j) ?: continue
            val name = a.optString("name").trim()
            if (!name.endsWith(".apk", ignoreCase = true)) continue
            if (name.contains("debug", ignoreCase = true) || name.contains("unsigned", ignoreCase = true)) continue
            if (name.startsWith("Zenkai-", ignoreCase = true)) return a
            if (fallback == null) fallback = a
        }
        return fallback
    }

    /** Fetches the latest stable public release from GitHub REST API. */
    fun fetchLatestRelease(userAgent: String): ReleaseInfo? {
        val conn = openSafeConnection(UpdateSecurity.RELEASES_API_URL, userAgent, accept = "application/vnd.github+json")
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw HttpError(code)
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            return parseLatestStableRelease(body)
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Downloads the release APK into a private `.part` file with real byte progress and cancellation,
     * then atomically renames to [destFile] only after the stream completes within size limits.
     */
    fun downloadApk(
        release: ReleaseInfo,
        destFile: File,
        userAgent: String,
        cancelled: () -> Boolean,
        onProgress: (downloaded: Long, total: Long) -> Unit,
    ): File {
        if (release.assetSize > UpdateSecurity.MAX_APK_BYTES) throw TooLarge(release.assetSize)
        val part = File(destFile.parentFile, "${destFile.name}.part")
        destFile.parentFile?.mkdirs()
        part.delete()
        destFile.delete()
        val conn = openSafeConnection(release.downloadUrl, userAgent, accept = "application/octet-stream")
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw HttpError(code)
            val headerLen = conn.contentLengthLong
            val total = when {
                headerLen > 0L -> headerLen
                release.assetSize > 0L -> release.assetSize
                else -> -1L
            }
            if (total > UpdateSecurity.MAX_APK_BYTES) throw TooLarge(total)
            var downloaded = 0L
            onProgress(0L, total)
            conn.inputStream.use { input ->
                FileOutputStream(part).use { out ->
                    val buf = ByteArray(16 * 1024)
                    var lastReport = 0L
                    while (true) {
                        if (cancelled()) throw Cancelled()
                        val n = input.read(buf)
                        if (n < 0) break
                        downloaded += n
                        if (downloaded > UpdateSecurity.MAX_APK_BYTES) throw TooLarge(downloaded)
                        out.write(buf, 0, n)
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= 100L || downloaded == total) {
                            lastReport = now
                            onProgress(downloaded, total)
                        }
                    }
                    out.fd.sync()
                }
            }
            if (cancelled()) throw Cancelled()
            if (downloaded <= 0L) throw IOException("empty download")
            if (headerLen > 0L && downloaded != headerLen) throw IOException("truncated download")
            if (!part.renameTo(destFile)) {
                part.copyTo(destFile, overwrite = true)
                part.delete()
            }
            onProgress(downloaded, if (total > 0L) total else downloaded)
            return destFile
        } catch (e: Throwable) {
            part.delete()
            destFile.delete()
            throw e
        } finally {
            conn.disconnect()
        }
    }

    /** Opens an HTTPS connection and manually validates every redirect hop against [UpdateSecurity.isAllowedUrl]. */
    private fun openSafeConnection(initialUrl: String, userAgent: String, accept: String): HttpURLConnection {
        var current = initialUrl
        for (hop in 0..UpdateSecurity.MAX_REDIRECTS) {
            if (!UpdateSecurity.isAllowedUrl(current)) throw UntrustedUrl(current)
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Accept", accept)
            }
            val code = conn.responseCode
            if (code in 301..308 && code != 304) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) throw HttpError(code)
                current = URL(URL(current), loc).toString()
                continue
            }
            return conn
        }
        throw IOException("too many redirects")
    }
}
