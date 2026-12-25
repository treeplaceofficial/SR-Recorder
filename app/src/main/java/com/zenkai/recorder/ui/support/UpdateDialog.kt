package com.zenkai.recorder.ui.support

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.zenkai.recorder.BuildConfig
import com.zenkai.recorder.R
import com.zenkai.recorder.ui.fmtSize
import com.zenkai.recorder.ui.theme.ZenkaiSuccess
import com.zenkai.recorder.update.ApkVerifier
import com.zenkai.recorder.update.UpdateManager
import com.zenkai.recorder.update.UpdateSecurity
import com.zenkai.recorder.update.UpdateState

/**
 * Manual GitHub Releases updater dialog:
 * - Shows installed version + build (versionCode).
 * - Checks GitHub Releases only on explicit user click.
 * - Downloads with real progress & cancellation, verifies SHA-256 + APK signature, then invokes Android installer.
 */
@Composable
fun UpdateDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val state by UpdateManager.state.collectAsState()
    var needInstallPerm by remember { mutableStateOf(false) }
    var installedCode by remember { mutableStateOf(ApkVerifier.installedVersionCode(ctx)) }
    var installedName by remember { mutableStateOf(ApkVerifier.installedVersionName(ctx).ifEmpty { BuildConfig.VERSION_NAME }) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        UpdateManager.refreshAfterResume(ctx)
        installedCode = ApkVerifier.installedVersionCode(ctx)
        installedName = ApkVerifier.installedVersionName(ctx).ifEmpty { BuildConfig.VERSION_NAME }
        if (needInstallPerm && UpdateManager.canInstallPackages(ctx)) {
            needInstallPerm = false
            val cur = UpdateManager.state.value
            if (cur is UpdateState.ReadyToInstall) {
                UpdateManager.launchInstaller(ctx, cur.release, cur.apk)
            }
        }
    }

    fun openUrl(url: String) {
        if (!UpdateSecurity.isAllowedUrl(url)) return
        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    AlertDialog(
        onDismissRequest = {
            if (state !is UpdateState.Downloading && state !is UpdateState.Verifying) onDismiss()
        },
        title = { Text(stringResource(R.string.updates_title)) },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    stringResource(R.string.upd_installed, installedName, installedCode),
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                when (val s = state) {
                    is UpdateState.Idle -> {
                        Text(stringResource(R.string.upd_idle_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    is UpdateState.Checking -> {
                        Text(stringResource(R.string.upd_checking), style = MaterialTheme.typography.bodyMedium)
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    is UpdateState.UpToDate -> {
                        Text(stringResource(R.string.upd_up_to_date), style = MaterialTheme.typography.titleSmall, color = ZenkaiSuccess)
                        s.release?.let { rel ->
                            if (rel.publishedAt.isNotBlank()) {
                                Text(stringResource(R.string.upd_latest_info, rel.tagName, rel.publishedAt.take(10)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    is UpdateState.UpdateAvailable -> {
                        val rel = s.release
                        Text(stringResource(R.string.upd_available, rel.tagName), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                        if (rel.publishedAt.isNotBlank()) {
                            val sizePart = if (rel.assetSize > 0) " · ${fmtSize(ctx, rel.assetSize)}" else ""
                            Text("${rel.publishedAt.take(10)}$sizePart", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (!s.versionConfirmed) {
                            Text(stringResource(R.string.upd_unconfirmed_code), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (rel.releaseNotes.isNotBlank()) {
                            Text(rel.releaseNotes.take(1200), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    is UpdateState.Downloading -> {
                        Text(stringResource(R.string.upd_downloading, s.release.tagName), style = MaterialTheme.typography.bodyMedium)
                        if (s.totalBytes > 0L) {
                            val frac = (s.downloadedBytes.toFloat() / s.totalBytes.toFloat()).coerceIn(0f, 1f)
                            LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
                            Text(
                                "${fmtSize(ctx, s.downloadedBytes)} / ${fmtSize(ctx, s.totalBytes)} (${(frac * 100).toInt()}%)",
                                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text(fmtSize(ctx, s.downloadedBytes), style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    is UpdateState.Verifying -> {
                        Text(stringResource(R.string.upd_verifying), style = MaterialTheme.typography.bodyMedium)
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    is UpdateState.ReadyToInstall -> {
                        Text(stringResource(R.string.upd_ready, s.apk.versionName, s.apk.versionCode), style = MaterialTheme.typography.titleSmall, color = ZenkaiSuccess)
                        Text(stringResource(R.string.upd_sig_ok), style = MaterialTheme.typography.bodySmall, color = ZenkaiSuccess)
                        Text(
                            stringResource(if (s.apk.digestVerified) R.string.upd_digest_ok else R.string.upd_digest_absent),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (s.apk.digestVerified) ZenkaiSuccess else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (needInstallPerm) {
                            Text(stringResource(R.string.upd_need_install_perm), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                    is UpdateState.InstallRequested -> {
                        Text(stringResource(R.string.upd_installing), style = MaterialTheme.typography.bodyMedium)
                    }
                    is UpdateState.Error -> {
                        Text(stringResource(s.messageRes), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    }
                }

                val relUrl = when (val s = state) {
                    is UpdateState.UpdateAvailable -> s.release.htmlUrl
                    is UpdateState.UpToDate -> s.release?.htmlUrl ?: UpdateSecurity.RELEASES_PAGE_URL
                    is UpdateState.ReadyToInstall -> s.release.htmlUrl
                    is UpdateState.Error -> s.release?.htmlUrl ?: UpdateSecurity.RELEASES_PAGE_URL
                    else -> UpdateSecurity.RELEASES_PAGE_URL
                }
                Spacer(Modifier.height(2.dp))
                TextButton(onClick = { openUrl(relUrl) }, modifier = Modifier.padding(0.dp)) {
                    Text(stringResource(R.string.upd_open_github))
                    Spacer(Modifier.padding(start = 6.dp))
                    Icon(
                        Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        },
        confirmButton = {
            when (val s = state) {
                is UpdateState.Idle, is UpdateState.UpToDate -> {
                    Button(onClick = { UpdateManager.check(ctx) }) {
                        Text(stringResource(R.string.upd_check_btn))
                    }
                }
                is UpdateState.Error -> {
                    Button(onClick = { UpdateManager.check(ctx) }) {
                        Text(stringResource(R.string.upd_retry_btn))
                    }
                }
                is UpdateState.UpdateAvailable -> {
                    Button(onClick = { UpdateManager.download(ctx, s.release) }) {
                        Text(stringResource(R.string.upd_download_btn))
                    }
                }
                is UpdateState.Downloading -> {
                    OutlinedButton(onClick = { UpdateManager.cancel(ctx) }) {
                        Text(stringResource(R.string.cancel))
                    }
                }
                is UpdateState.ReadyToInstall -> {
                    Button(onClick = {
                        if (!UpdateManager.canInstallPackages(ctx)) {
                            needInstallPerm = true
                            UpdateManager.openInstallPermissionSettings(ctx)
                        } else {
                            needInstallPerm = false
                            UpdateManager.launchInstaller(ctx, s.release, s.apk)
                        }
                    }) {
                        Text(stringResource(if (needInstallPerm) R.string.allow else R.string.upd_install_btn))
                    }
                }
                else -> {}
            }
        },
        dismissButton = {
            if (state !is UpdateState.Downloading && state !is UpdateState.Verifying) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
            }
        },
    )
}
