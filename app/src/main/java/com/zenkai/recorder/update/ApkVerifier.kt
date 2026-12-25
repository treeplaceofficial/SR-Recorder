package com.zenkai.recorder.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

/**
 * Verifies a downloaded APK before handing it to the Android system installer:
 * 1. Exact file size match (when known from GitHub release metadata).
 * 2. Streaming SHA-256 calculation & verification against GitHub asset digest (when published).
 * 3. Valid Android APK archive metadata: exact packageName match, versionCode > installed, minSdk compatibility.
 * 4. Cryptographic signing-certificate identity match against the installed Zenkai app (including rotation history).
 */
object ApkVerifier {
    enum class Reason {
        CORRUPT_OR_TRUNCATED,
        DIGEST_MISMATCH,
        WRONG_PACKAGE,
        DOWNGRADE_OR_SAME,
        INCOMPATIBLE_SDK,
        SIGNATURE_MISMATCH,
        UNVERIFIABLE_SIGNATURE,
    }

    class VerificationException(val reason: Reason) : SecurityException(reason.name)

    fun installedVersionCode(ctx: Context): Long {
        val info = getInstalledPackageInfo(ctx)
        return if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
    }

    fun installedVersionName(ctx: Context): String =
        runCatching { getInstalledPackageInfo(ctx).versionName.orEmpty() }.getOrDefault("")

    fun verify(ctx: Context, apkFile: File, release: ReleaseInfo): VerifiedApk {
        if (!apkFile.isFile || apkFile.length() <= 0L) throw VerificationException(Reason.CORRUPT_OR_TRUNCATED)
        if (release.assetSize > 0L && apkFile.length() != release.assetSize) {
            throw VerificationException(Reason.CORRUPT_OR_TRUNCATED)
        }

        // 1. Streaming SHA-256 digest
        val actualSha256 = sha256(apkFile)
        val digestVerified = if (release.expectedSha256 != null) {
            if (!actualSha256.equals(release.expectedSha256, ignoreCase = true)) {
                throw VerificationException(Reason.DIGEST_MISMATCH)
            }
            true
        } else {
            false
        }

        // 2. Parse APK metadata and signing certificates via Android PackageManager
        val archiveInfo = getArchivePackageInfo(ctx, apkFile)
            ?: throw VerificationException(Reason.CORRUPT_OR_TRUNCATED)

        if (archiveInfo.packageName != ctx.packageName) {
            throw VerificationException(Reason.WRONG_PACKAGE)
        }

        val archiveCode = if (Build.VERSION.SDK_INT >= 28) archiveInfo.longVersionCode else @Suppress("DEPRECATION") archiveInfo.versionCode.toLong()
        val currentCode = installedVersionCode(ctx)
        if (UpdateSecurity.compareVersionCode(archiveCode, currentCode) != UpdateSecurity.VersionComparison.UPGRADE) {
            throw VerificationException(Reason.DOWNGRADE_OR_SAME)
        }

        val minSdk = archiveInfo.applicationInfo?.minSdkVersion ?: 0
        if (minSdk > Build.VERSION.SDK_INT) {
            throw VerificationException(Reason.INCOMPATIBLE_SDK)
        }

        // 3. Cryptographic signing-certificate identity comparison
        val installedCerts = extractCertSha256s(getInstalledPackageInfo(ctx))
        val candidateCerts = extractCertSha256s(archiveInfo)
        if (installedCerts.isEmpty() || candidateCerts.isEmpty()) {
            throw VerificationException(Reason.UNVERIFIABLE_SIGNATURE)
        }
        if (!UpdateSecurity.signingIdentitiesMatch(installedCerts, candidateCerts)) {
            throw VerificationException(Reason.SIGNATURE_MISMATCH)
        }

        return VerifiedApk(
            file = apkFile,
            packageName = archiveInfo.packageName,
            versionName = archiveInfo.versionName.orEmpty().ifEmpty { release.tagName.removePrefix("v") },
            versionCode = archiveCode,
            computedSha256 = actualSha256,
            digestVerified = digestVerified,
            signatureVerified = true,
        )
    }

    @Suppress("DEPRECATION")
    private fun getInstalledPackageInfo(ctx: Context): PackageInfo {
        val pm = ctx.packageManager
        return if (Build.VERSION.SDK_INT >= 33) {
            pm.getPackageInfo(ctx.packageName, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()))
        } else if (Build.VERSION.SDK_INT >= 28) {
            pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        } else {
            pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNATURES)
        }
    }

    @Suppress("DEPRECATION")
    private fun getArchivePackageInfo(ctx: Context, apkFile: File): PackageInfo? {
        val pm = ctx.packageManager
        return if (Build.VERSION.SDK_INT >= 33) {
            pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()))
        } else if (Build.VERSION.SDK_INT >= 28) {
            pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
        } else {
            pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.GET_SIGNATURES)
        }
    }

    @Suppress("DEPRECATION")
    private fun extractCertSha256s(info: PackageInfo): Set<String> {
        val out = LinkedHashSet<String>()
        if (Build.VERSION.SDK_INT >= 28) {
            val si = info.signingInfo
            if (si != null) {
                val list = if (si.hasMultipleSigners()) si.apkContentsSigners else (si.signingCertificateHistory ?: si.apkContentsSigners)
                list?.forEach { sig -> out += sha256Bytes(sig.toByteArray()) }
            }
        } else {
            info.signatures?.forEach { sig -> out += sha256Bytes(sig.toByteArray()) }
        }
        return out
    }

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun sha256Bytes(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
