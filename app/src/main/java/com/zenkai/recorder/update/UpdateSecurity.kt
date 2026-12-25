package com.zenkai.recorder.update

import java.net.URI
import java.util.Locale

/**
 * Security and version-comparison rules for GitHub Releases updates:
 * - Strict HTTPS-only host allowlist for both initial URLs and redirects.
 * - Safe SHA-256 digest parsing and constant-format comparison.
 * - Strict versionCode comparison (no silent downgrade).
 * - Cryptographic signing-certificate SHA-256 set intersection (supports signing rotation).
 */
object UpdateSecurity {
    const val REPO_OWNER = "treeplaceofficial"
    const val REPO_NAME = "Zenkai"
    const val RELEASES_API_URL = "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/releases"
    const val RELEASES_PAGE_URL = "https://github.com/$REPO_OWNER/$REPO_NAME/releases"
    const val MAX_APK_BYTES = 64L * 1024 * 1024 // 64 MiB upper bound
    const val MAX_REDIRECTS = 5

    private val ALLOWED_HOSTS = setOf(
        "api.github.com",
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "github-releases.githubusercontent.com",
    )

    private val SHA256_REGEX = Regex("^(?:sha256:)?([0-9a-fA-F]{64})$")
    private val VERSION_CODE_REGEX = Regex("(?i)versionCode\\s*[:=]\\s*(\\d{1,12})")

    enum class VersionComparison { UPGRADE, SAME, DOWNGRADE }

    /** Validates that a URL uses HTTPS and points exclusively to an approved GitHub delivery host. */
    fun isAllowedUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        val host = uri.host?.lowercase(Locale.US) ?: return false
        if (uri.userInfo != null) return false
        return host in ALLOWED_HOSTS
    }

    /** Parses a GitHub asset digest ("sha256:<64 hex>") into lowercase 64-char hex, or null if absent/invalid. */
    fun parseSha256Digest(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val m = SHA256_REGEX.matchEntire(raw.trim()) ?: return null
        return m.groupValues[1].lowercase(Locale.US)
    }

    /** Extracts standardized `versionCode: <number>` from release notes if published. */
    fun parseAdvertisedVersionCode(releaseNotes: String?): Long? {
        if (releaseNotes.isNullOrBlank()) return null
        val m = VERSION_CODE_REGEX.find(releaseNotes) ?: return null
        return m.groupValues[1].toLongOrNull()?.takeIf { it > 0L }
    }

    fun compareVersionCode(candidate: Long, installed: Long): VersionComparison = when {
        candidate > installed -> VersionComparison.UPGRADE
        candidate == installed -> VersionComparison.SAME
        else -> VersionComparison.DOWNGRADE
    }

    /** Compares dotted semantic versions (e.g. "1.2.0" vs "1.1.0") for pre-download UI hints when versionCode is absent. */
    fun compareSemVer(candidateTag: String, installedName: String): Int {
        fun parts(s: String): List<Int> = s.trim().removePrefix("v").removePrefix("V")
            .substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val a = parts(candidateTag)
        val b = parts(installedName)
        val n = maxOf(a.size, b.size)
        for (i in 0 until n) {
            val d = (a.getOrElse(i) { 0 }) - (b.getOrElse(i) { 0 })
            if (d != 0) return d
        }
        return 0
    }

    /**
     * Cryptographically compares normalized SHA-256 signing certificate fingerprints.
     * Requires both sets to be non-empty and share at least one valid signing certificate
     * (handling both single-signer and Android signing-certificate rotation histories).
     */
    fun signingIdentitiesMatch(installedCerts: Set<String>, candidateCerts: Set<String>): Boolean {
        if (installedCerts.isEmpty() || candidateCerts.isEmpty()) return false
        val normInstalled = installedCerts.mapNotNull(::parseSha256Digest).toSet()
        val normCandidate = candidateCerts.mapNotNull(::parseSha256Digest).toSet()
        if (normInstalled.isEmpty() || normCandidate.isEmpty()) return false
        return normInstalled.any { it in normCandidate }
    }
}
