package com.zenkai.recorder.update

import java.io.File

/** Metadata for a stable public GitHub Release and its selected APK asset. */
data class ReleaseInfo(
    val tagName: String,
    val title: String,
    val releaseNotes: String,
    val publishedAt: String,
    val htmlUrl: String,
    val assetName: String,
    val downloadUrl: String,
    val assetSize: Long,
    val expectedSha256: String?,
    val advertisedVersionCode: Long?,
)

/** Cryptographic and metadata verification result for a downloaded APK. */
data class VerifiedApk(
    val file: File,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val computedSha256: String,
    val digestVerified: Boolean,
    val signatureVerified: Boolean,
)

/** Explicit state machine for manual GitHub update checks, downloads, verification, and installation. */
sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val release: ReleaseInfo?, val checkedAtMs: Long = System.currentTimeMillis()) : UpdateState
    data class UpdateAvailable(val release: ReleaseInfo, val versionConfirmed: Boolean) : UpdateState
    data class Downloading(val release: ReleaseInfo, val downloadedBytes: Long, val totalBytes: Long) : UpdateState
    data class Verifying(val release: ReleaseInfo) : UpdateState
    data class ReadyToInstall(val release: ReleaseInfo, val apk: VerifiedApk) : UpdateState
    data class InstallRequested(val release: ReleaseInfo, val apk: VerifiedApk) : UpdateState
    data class Error(val messageRes: Int, val detail: String? = null, val release: ReleaseInfo? = null) : UpdateState
}
