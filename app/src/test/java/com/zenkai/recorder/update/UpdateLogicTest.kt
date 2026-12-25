package com.zenkai.recorder.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateLogicTest {
    @Test
    fun `url allowlist permits only official HTTPS GitHub delivery hosts`() {
        assertTrue(UpdateSecurity.isAllowedUrl("https://api.github.com/repos/treeplaceofficial/Zenkai/releases"))
        assertTrue(UpdateSecurity.isAllowedUrl("https://github.com/treeplaceofficial/Zenkai/releases/download/v1.1.0/Zenkai-1.1.0.apk"))
        assertTrue(UpdateSecurity.isAllowedUrl("https://objects.githubusercontent.com/github-production-release-asset-123/file.apk"))
        assertTrue(UpdateSecurity.isAllowedUrl("https://release-assets.githubusercontent.com/assets/123"))

        assertFalse(UpdateSecurity.isAllowedUrl("http://github.com/treeplaceofficial/Zenkai/releases"))
        assertFalse(UpdateSecurity.isAllowedUrl("https://evil.example.com/Zenkai-1.1.0.apk"))
        assertFalse(UpdateSecurity.isAllowedUrl("https://github.com.evil.com/Zenkai-1.1.0.apk"))
        assertFalse(UpdateSecurity.isAllowedUrl("https://user@github.com/treeplaceofficial/Zenkai"))
        assertFalse(UpdateSecurity.isAllowedUrl("file:///sdcard/Zenkai.apk"))
        assertFalse(UpdateSecurity.isAllowedUrl(""))
    }

    @Test
    fun `sha256 digest parser normalizes valid digests and rejects malformed values`() {
        val hex = "09516d4e1c6202cad61c0cece479a6694017b68e142246b103556185b2631f40"
        assertEquals(hex, UpdateSecurity.parseSha256Digest("sha256:${hex.uppercase()}"))
        assertEquals(hex, UpdateSecurity.parseSha256Digest(hex))
        assertNull(UpdateSecurity.parseSha256Digest(""))
        assertNull(UpdateSecurity.parseSha256Digest("sha256:1234"))
        assertNull(UpdateSecurity.parseSha256Digest("md5:$hex"))
    }

    @Test
    fun `versionCode comparison prevents downgrade and detects upgrades`() {
        assertEquals(UpdateSecurity.VersionComparison.UPGRADE, UpdateSecurity.compareVersionCode(10700, 10600))
        assertEquals(UpdateSecurity.VersionComparison.SAME, UpdateSecurity.compareVersionCode(10600, 10600))
        assertEquals(UpdateSecurity.VersionComparison.DOWNGRADE, UpdateSecurity.compareVersionCode(10500, 10600))
    }

    @Test
    fun `signing identity matching requires cryptographic intersection and rejects foreign keys`() {
        val k1 = "09516d4e1c6202cad61c0cece479a6694017b68e142246b103556185b2631f40"
        val k2 = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        val foreign = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"

        assertTrue(UpdateSecurity.signingIdentitiesMatch(setOf(k1), setOf(k1.uppercase())))
        assertTrue(UpdateSecurity.signingIdentitiesMatch(setOf(k1), setOf(k1, k2))) // rotation history
        assertFalse(UpdateSecurity.signingIdentitiesMatch(setOf(k1), setOf(foreign)))
        assertFalse(UpdateSecurity.signingIdentitiesMatch(emptySet(), setOf(k1)))
        assertFalse(UpdateSecurity.signingIdentitiesMatch(setOf(k1), emptySet()))
    }

    @Test
    fun `release parser skips drafts and prereleases and picks universal Zenkai APK`() {
        val digest = "09516d4e1c6202cad61c0cece479a6694017b68e142246b103556185b2631f40"
        val json = """
        [
          {
            "tag_name": "v2.0.0-beta1",
            "name": "Beta",
            "draft": false,
            "prerelease": true,
            "html_url": "https://github.com/treeplaceofficial/Zenkai/releases/tag/v2.0.0-beta1",
            "assets": [{"name": "Zenkai-2.0.0-beta1.apk", "size": 3400000, "browser_download_url": "https://github.com/treeplaceofficial/Zenkai/releases/download/v2.0.0-beta1/Zenkai-2.0.0-beta1.apk"}]
          },
          {
            "tag_name": "v1.2.0",
            "name": "Zenkai 1.2.0",
            "draft": true,
            "prerelease": false,
            "html_url": "https://github.com/treeplaceofficial/Zenkai/releases/tag/v1.2.0",
            "assets": [{"name": "Zenkai-1.2.0.apk", "size": 3400000, "browser_download_url": "https://github.com/treeplaceofficial/Zenkai/releases/download/v1.2.0/Zenkai-1.2.0.apk"}]
          },
          {
            "tag_name": "v1.1.0",
            "name": "Zenkai 1.1.0",
            "draft": false,
            "prerelease": false,
            "published_at": "2026-12-25T10:00:00Z",
            "html_url": "https://github.com/treeplaceofficial/Zenkai/releases/tag/v1.1.0",
            "body": "versionCode: 10600\nNew features",
            "assets": [
              {"name": "Zenkai-1.1.0.apk.sha256", "size": 83, "browser_download_url": "https://github.com/treeplaceofficial/Zenkai/releases/download/v1.1.0/Zenkai-1.1.0.apk.sha256"},
              {"name": "Zenkai-1.1.0.apk", "size": 3412345, "digest": "sha256:$digest", "browser_download_url": "https://github.com/treeplaceofficial/Zenkai/releases/download/v1.1.0/Zenkai-1.1.0.apk"}
            ]
          }
        ]
        """.trimIndent()

        val rel = UpdateClient.parseLatestStableRelease(json)
        assertNotNull(rel)
        assertEquals("v1.1.0", rel!!.tagName)
        assertEquals("Zenkai-1.1.0.apk", rel.assetName)
        assertEquals(3412345L, rel.assetSize)
        assertEquals(digest, rel.expectedSha256)
        assertEquals(10600L, rel.advertisedVersionCode)
    }

    @Test
    fun `release parser rejects untrusted external asset download URLs`() {
        val json = """
        [
          {
            "tag_name": "v1.1.0",
            "draft": false,
            "prerelease": false,
            "html_url": "https://github.com/treeplaceofficial/Zenkai/releases/tag/v1.1.0",
            "assets": [
              {"name": "Zenkai-1.1.0.apk", "size": 3400000, "browser_download_url": "https://evil.example.com/Zenkai-1.1.0.apk"}
            ]
          }
        ]
        """.trimIndent()
        assertNull(UpdateClient.parseLatestStableRelease(json))
    }
}
