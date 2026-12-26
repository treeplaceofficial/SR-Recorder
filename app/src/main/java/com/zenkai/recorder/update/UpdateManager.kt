package com.zenkai.recorder.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.zenkai.recorder.App
import com.zenkai.recorder.BuildConfig
import com.zenkai.recorder.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Coordinates GitHub Releases update checks, downloads, verification, and Android system installation.
 * Zero background services/polling: network access occurs only when the user opens the Support tab
 * (cached for 12h) or explicitly taps check/download.
 */
object UpdateManager {
    const val CACHE_TTL_MS: Long = 12L * 60L * 60L * 1000L
    const val ERROR_RETRY_COOLDOWN_MS: Long = 30L * 1000L
    private const val PREF_NAME = "zenkai_update_cache"
    private const val KEY_LAST_CHECKED_MS = "last_checked_ms"
    private const val KEY_LAST_UP_TO_DATE_CODE = "last_uptodate_code"

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private val busy = AtomicBoolean(false)
    private val cancelFlag = AtomicBoolean(false)
    private var activeJob: Job? = null
    @Volatile
    private var lastCheckedAtMs: Long = 0L

    private fun updateDir(ctx: Context): File = File(ctx.cacheDir, "updates").apply { mkdirs() }
    private fun apkFile(ctx: Context): File = File(updateDir(ctx), "zenkai_update.apk")

    private fun hydrateCacheIfNeeded(ctx: Context) {
        if (lastCheckedAtMs > 0L || _state.value !is UpdateState.Idle) return
        val sp = runCatching { ctx.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE) }.getOrNull() ?: return
        val savedAt = sp.getLong(KEY_LAST_CHECKED_MS, 0L)
        val savedCode = sp.getLong(KEY_LAST_UP_TO_DATE_CODE, -1L)
        val currentCode = ApkVerifier.installedVersionCode(ctx)
        if (savedAt > 0L && savedCode == currentCode) {
            lastCheckedAtMs = savedAt
            if ((System.currentTimeMillis() - savedAt) < CACHE_TTL_MS) {
                _state.value = UpdateState.UpToDate(null, checkedAtMs = savedAt)
            }
        }
    }

    private fun persistUpToDate(ctx: Context, checkedAtMs: Long, installedCode: Long) {
        runCatching {
            ctx.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
                .putLong(KEY_LAST_CHECKED_MS, checkedAtMs)
                .putLong(KEY_LAST_UP_TO_DATE_CODE, installedCode)
                .apply()
        }
    }

    private fun clearPersistedUpToDate(ctx: Context) {
        runCatching {
            ctx.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit().clear().apply()
        }
    }

    /** Pure decision helper for whether opening the Support tab should trigger a cached update check. */
    internal fun shouldAutoCheck(
        current: UpdateState,
        lastCheckedAtMs: Long,
        nowMs: Long,
        ttlMs: Long = CACHE_TTL_MS,
        errorCooldownMs: Long = ERROR_RETRY_COOLDOWN_MS,
    ): Boolean = when (current) {
        is UpdateState.Idle -> true
        is UpdateState.UpToDate, is UpdateState.UpdateAvailable ->
            lastCheckedAtMs <= 0L || (nowMs - lastCheckedAtMs) >= ttlMs
        is UpdateState.Error ->
            lastCheckedAtMs <= 0L || (nowMs - lastCheckedAtMs) >= errorCooldownMs
        is UpdateState.Checking,
        is UpdateState.Downloading,
        is UpdateState.Verifying,
        is UpdateState.ReadyToInstall,
        is UpdateState.InstallRequested -> false
    }

    /** Lightweight cached check triggered when the user opens the Support tab (never in background). */
    fun checkOnSupportOpen(ctx: Context) {
        hydrateCacheIfNeeded(ctx)
        if (shouldAutoCheck(_state.value, lastCheckedAtMs, System.currentTimeMillis())) {
            check(ctx)
        }
    }

    /** Cleans up any leftover `.part` downloads from a previous interrupted session. */
    fun cleanStalePartials(ctx: Context) {
        runCatching {
            updateDir(ctx).listFiles()?.filter { it.name.endsWith(".part") }?.forEach { it.delete() }
        }
    }

    /** Refreshes state after returning from system installer or unknown-sources settings. */
    fun refreshAfterResume(ctx: Context) {
        val cur = _state.value
        if (cur is UpdateState.InstallRequested) {
            val installedNow = ApkVerifier.installedVersionCode(ctx)
            if (installedNow >= cur.apk.versionCode) {
                runCatching { cur.apk.file.delete() }
                _state.value = UpdateState.UpToDate(cur.release)
            } else {
                _state.value = UpdateState.ReadyToInstall(cur.release, cur.apk)
            }
        }
    }

    /** Checks GitHub Releases for a newer stable release. */
    fun check(ctx: Context) {
        if (!busy.compareAndSet(false, true)) return
        val appCtx = ctx.applicationContext
        cancelFlag.set(false)
        _state.value = UpdateState.Checking
        activeJob = App.app.scope.launch(Dispatchers.IO) {
            try {
                cleanStalePartials(appCtx)
                val ua = "Zenkai/${BuildConfig.VERSION_NAME} (Android ${Build.VERSION.RELEASE})"
                val rel = UpdateClient.fetchLatestRelease(ua)
                val installedCode = ApkVerifier.installedVersionCode(appCtx)
                if (rel == null) {
                    val now = System.currentTimeMillis()
                    _state.value = UpdateState.UpToDate(null, checkedAtMs = now)
                    persistUpToDate(appCtx, now, installedCode)
                    return@launch
                }
                val installedName = ApkVerifier.installedVersionName(appCtx).ifEmpty { BuildConfig.VERSION_NAME }
                val advCode = rel.advertisedVersionCode
                if (advCode != null) {
                    when (UpdateSecurity.compareVersionCode(advCode, installedCode)) {
                        UpdateSecurity.VersionComparison.UPGRADE -> {
                            clearPersistedUpToDate(appCtx)
                            _state.value = UpdateState.UpdateAvailable(rel, versionConfirmed = true)
                        }
                        UpdateSecurity.VersionComparison.SAME, UpdateSecurity.VersionComparison.DOWNGRADE -> {
                            val now = System.currentTimeMillis()
                            _state.value = UpdateState.UpToDate(rel, checkedAtMs = now)
                            persistUpToDate(appCtx, now, installedCode)
                        }
                    }
                } else {
                    val cmp = UpdateSecurity.compareSemVer(rel.tagName, installedName)
                    if (cmp > 0) {
                        clearPersistedUpToDate(appCtx)
                        _state.value = UpdateState.UpdateAvailable(rel, versionConfirmed = false)
                    } else {
                        val now = System.currentTimeMillis()
                        _state.value = UpdateState.UpToDate(rel, checkedAtMs = now)
                        persistUpToDate(appCtx, now, installedCode)
                    }
                }
            } catch (e: UpdateClient.HttpError) {
                val res = when (e.code) {
                    403, 429 -> R.string.upd_err_rate_limit
                    404 -> R.string.upd_err_not_found
                    else -> R.string.upd_err_server
                }
                _state.value = UpdateState.Error(res)
            } catch (_: UpdateClient.UntrustedUrl) {
                _state.value = UpdateState.Error(R.string.upd_err_untrusted)
            } catch (_: Throwable) {
                _state.value = UpdateState.Error(R.string.upd_err_network)
            } finally {
                lastCheckedAtMs = System.currentTimeMillis()
                busy.set(false)
            }
        }
    }

    /** Manually downloads and cryptographically verifies the selected release APK. */
    fun download(ctx: Context, release: ReleaseInfo) {
        if (!busy.compareAndSet(false, true)) return
        val appCtx = ctx.applicationContext
        cancelFlag.set(false)
        _state.value = UpdateState.Downloading(release, 0L, release.assetSize)
        activeJob = App.app.scope.launch(Dispatchers.IO) {
            val target = apkFile(appCtx)
            try {
                val ua = "Zenkai/${BuildConfig.VERSION_NAME} (Android ${Build.VERSION.RELEASE})"
                UpdateClient.downloadApk(
                    release = release,
                    destFile = target,
                    userAgent = ua,
                    cancelled = { cancelFlag.get() },
                    onProgress = { got, total -> _state.value = UpdateState.Downloading(release, got, total) },
                )
                _state.value = UpdateState.Verifying(release)
                val verified = ApkVerifier.verify(appCtx, target, release)
                _state.value = UpdateState.ReadyToInstall(release, verified)
            } catch (_: UpdateClient.Cancelled) {
                target.delete()
                _state.value = UpdateState.UpdateAvailable(release, versionConfirmed = release.advertisedVersionCode != null)
            } catch (e: ApkVerifier.VerificationException) {
                target.delete()
                val res = when (e.reason) {
                    ApkVerifier.Reason.DIGEST_MISMATCH -> R.string.upd_err_digest
                    ApkVerifier.Reason.SIGNATURE_MISMATCH, ApkVerifier.Reason.UNVERIFIABLE_SIGNATURE -> R.string.upd_err_signature
                    ApkVerifier.Reason.WRONG_PACKAGE -> R.string.upd_err_package
                    ApkVerifier.Reason.DOWNGRADE_OR_SAME -> R.string.upd_err_downgrade
                    ApkVerifier.Reason.INCOMPATIBLE_SDK -> R.string.upd_err_sdk
                    ApkVerifier.Reason.CORRUPT_OR_TRUNCATED -> R.string.upd_err_corrupt
                }
                _state.value = UpdateState.Error(res, release = release)
            } catch (_: UpdateClient.TooLarge) {
                target.delete()
                _state.value = UpdateState.Error(R.string.upd_err_too_large, release = release)
            } catch (_: UpdateClient.UntrustedUrl) {
                target.delete()
                _state.value = UpdateState.Error(R.string.upd_err_untrusted, release = release)
            } catch (_: Throwable) {
                target.delete()
                _state.value = UpdateState.Error(R.string.upd_err_download, release = release)
            } finally {
                busy.set(false)
            }
        }
    }

    /** Idempotently cancels an active download and cleans up temporary `.part` files. */
    fun cancel(ctx: Context) {
        cancelFlag.set(true)
        activeJob?.cancel()
        cleanStalePartials(ctx.applicationContext)
    }

    /** Returns true when Android allows this app to launch the system package installer. */
    fun canInstallPackages(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 26) ctx.packageManager.canRequestPackageInstalls() else true

    /** Opens Android's "Install unknown apps" permission screen specifically for Zenkai. */
    fun openInstallPermissionSettings(ctx: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { ctx.startActivity(intent) }
        }
    }

    /** Hands a verified APK to the Android system package installer via FileProvider content URI. */
    fun launchInstaller(ctx: Context, release: ReleaseInfo, apk: VerifiedApk): Boolean {
        if (!apk.file.isFile) {
            _state.value = UpdateState.Error(R.string.upd_err_corrupt, release = release)
            return false
        }
        return runCatching {
            val contentUri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", apk.file)
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(contentUri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(intent)
            _state.value = UpdateState.InstallRequested(release, apk)
            true
        }.getOrElse {
            _state.value = UpdateState.Error(R.string.upd_err_install_launch, release = release)
            false
        }
    }
}
