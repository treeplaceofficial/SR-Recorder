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

    @Test
    fun `shouldAutoCheck respects 12h cache TTL, error cooldown, and never interrupts active transfers`() {
        val now = 1_000_000_000L
        val dummyRelease = ReleaseInfo(
            tagName = "v1.5.0",
            title = "Zenkai 1.5.0",
            releaseNotes = "",
            publishedAt = "2026-12-26T00:00:00Z",
            htmlUrl = "https://github.com/treeplaceofficial/Zenkai/releases/tag/v1.5.0",
            assetName = "Zenkai-1.5.0.apk",
            downloadUrl = "https://github.com/treeplaceofficial/Zenkai/releases/download/v1.5.0/Zenkai-1.5.0.apk",
            assetSize = 4_700_000L,
            expectedSha256 = null,
            advertisedVersionCode = 11000L,
        )

        // Idle always checks
        assertTrue(UpdateManager.shouldAutoCheck(UpdateState.Idle, 0L, now))

        // Fresh UpToDate / UpdateAvailable stays cached within 12h
        assertFalse(UpdateManager.shouldAutoCheck(UpdateState.UpToDate(dummyRelease), now - 60_000L, now))
        assertFalse(UpdateManager.shouldAutoCheck(UpdateState.UpdateAvailable(dummyRelease, true), now - 60_000L, now))

        // Stale UpToDate / UpdateAvailable refreshes after 12h
        assertTrue(UpdateManager.shouldAutoCheck(UpdateState.UpToDate(dummyRelease), now - UpdateManager.CACHE_TTL_MS, now))
        assertTrue(UpdateManager.shouldAutoCheck(UpdateState.UpdateAvailable(dummyRelease, true), now - UpdateManager.CACHE_TTL_MS - 1L, now))

        // Error uses short 30s retry cooldown when user returns to Support tab
        assertFalse(UpdateManager.shouldAutoCheck(UpdateState.Error(0), now - 5_000L, now))
        assertTrue(UpdateManager.shouldAutoCheck(UpdateState.Error(0), now - UpdateManager.ERROR_RETRY_COOLDOWN_MS, now))

        // Never interrupts active checks/downloads/verifications
        assertFalse(UpdateManager.shouldAutoCheck(UpdateState.Checking, 0L, now))
        assertFalse(UpdateManager.shouldAutoCheck(UpdateState.Downloading(dummyRelease, 100L, 1000L), 0L, now))
        assertFalse(UpdateManager.shouldAutoCheck(UpdateState.Verifying(dummyRelease), 0L, now))
    }
}
