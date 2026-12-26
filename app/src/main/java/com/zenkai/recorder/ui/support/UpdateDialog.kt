package com.zenkai.recorder.ui.support

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.NorthEast
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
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
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * GitHub Releases updater bottom sheet:
 * - One-handed ModalBottomSheet with status badge, structured info card, and full-width pill CTA.
 * - Uses cached Support-tab check (12h TTL persisted across restarts) or triggers a check on open if Idle;
 *   manual re-check and APK download run strictly on user click.
 * - Downloads with real progress & cancellation, verifies SHA-256 + APK signature, then invokes Android installer.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpdateDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val state by UpdateManager.state.collectAsState()
    var needInstallPerm by remember { mutableStateOf(false) }
    var installedCode by remember { mutableStateOf(ApkVerifier.installedVersionCode(ctx)) }
    var installedName by remember { mutableStateOf(ApkVerifier.installedVersionName(ctx).ifEmpty { BuildConfig.VERSION_NAME }) }
    val busy = state is UpdateState.Downloading || state is UpdateState.Verifying
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    androidx.compose.runtime.LaunchedEffect(Unit) {
        UpdateManager.checkOnSupportOpen(ctx)
    }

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

    fun formatDate(iso: String): String? {
        if (iso.length < 10) return null
        return runCatching {
            val parsed = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(iso.take(10)) ?: return null
            SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(parsed)
        }.getOrNull()
    }

    val relUrl = when (val s = state) {
        is UpdateState.UpdateAvailable -> s.release.htmlUrl
        is UpdateState.UpToDate -> s.release?.htmlUrl ?: UpdateSecurity.RELEASES_PAGE_URL
        is UpdateState.ReadyToInstall -> s.release.htmlUrl
        is UpdateState.Error -> s.release?.htmlUrl ?: UpdateSecurity.RELEASES_PAGE_URL
        else -> UpdateSecurity.RELEASES_PAGE_URL
    }

    val releaseDate = when (val s = state) {
        is UpdateState.UpToDate -> s.release?.publishedAt?.let(::formatDate)
        is UpdateState.UpdateAvailable -> formatDate(s.release.publishedAt)
        is UpdateState.Downloading -> formatDate(s.release.publishedAt)
        is UpdateState.ReadyToInstall -> formatDate(s.release.publishedAt)
        is UpdateState.Error -> s.release?.publishedAt?.let(::formatDate)
        else -> null
    }

    val badge: Triple<String, Color, ImageVector?> = when (val s = state) {
        is UpdateState.UpToDate -> Triple(stringResource(R.string.upd_up_to_date), ZenkaiSuccess, Icons.Rounded.CheckCircle)
        is UpdateState.UpdateAvailable -> Triple(stringResource(R.string.upd_available, s.release.tagName), MaterialTheme.colorScheme.primary, Icons.Rounded.SystemUpdate)
        is UpdateState.ReadyToInstall -> Triple(stringResource(R.string.upd_badge_ready), ZenkaiSuccess, Icons.Rounded.CheckCircle)
        is UpdateState.Checking -> Triple(stringResource(R.string.upd_checking), MaterialTheme.colorScheme.onSurfaceVariant, null)
        is UpdateState.Downloading -> Triple(stringResource(R.string.upd_downloading, s.release.tagName), MaterialTheme.colorScheme.primary, Icons.Rounded.Download)
        is UpdateState.Verifying -> Triple(stringResource(R.string.upd_verifying), MaterialTheme.colorScheme.onSurfaceVariant, null)
        is UpdateState.InstallRequested -> Triple(stringResource(R.string.upd_badge_ready), ZenkaiSuccess, Icons.Rounded.CheckCircle)
        is UpdateState.Error -> Triple(stringResource(R.string.upd_badge_error), MaterialTheme.colorScheme.error, Icons.Rounded.ErrorOutline)
        is UpdateState.Idle -> Triple(stringResource(R.string.upd_badge_manual), MaterialTheme.colorScheme.onSurfaceVariant, null)
    }

    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 12.dp, bottom = 6.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
            )
        },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Header: title + status pill on left, circular close button on right
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(R.string.updates_title),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Surface(
                        shape = CircleShape,
                        color = badge.second.copy(alpha = 0.16f),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            badge.third?.let { ic ->
                                Icon(ic, contentDescription = null, tint = badge.second, modifier = Modifier.size(15.dp))
                            }
                            Text(
                                badge.first,
                                style = MaterialTheme.typography.labelMedium,
                                color = badge.second,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
                if (!busy) {
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.close),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            // Structured info card
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(R.string.upd_row_current),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            "v$installedName ($installedCode)",
                            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    if (releaseDate != null) {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                stringResource(R.string.upd_row_date),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                releaseDate,
                                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { openUrl(relUrl) }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Outlined.Code,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(19.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            stringResource(R.string.upd_open_release_page),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            Icons.Rounded.NorthEast,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            // State-specific details / progress / release notes / verification
            when (val s = state) {
                is UpdateState.Idle -> {
                    Text(
                        stringResource(R.string.upd_idle_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                is UpdateState.Checking -> {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                        strokeCap = StrokeCap.Round,
                    )
                }
                is UpdateState.UpToDate -> {
                    Text(
                        stringResource(R.string.upd_uptodate_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                is UpdateState.UpdateAvailable -> {
                    val rel = s.release
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (rel.assetSize > 0) {
                            Text(
                                "${rel.tagName} · ${fmtSize(ctx, rel.assetSize)}",
                                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (!s.versionConfirmed) {
                            Text(
                                stringResource(R.string.upd_unconfirmed_code),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (rel.releaseNotes.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth().heightIn(max = 150.dp),
                            ) {
                                Text(
                                    rel.releaseNotes.take(1200),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.verticalScroll(rememberScrollState()).padding(12.dp),
                                )
                            }
                        }
                    }
                }
                is UpdateState.Downloading -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (s.totalBytes > 0L) {
                            val frac = (s.downloadedBytes.toFloat() / s.totalBytes.toFloat()).coerceIn(0f, 1f)
                            LinearProgressIndicator(
                                progress = { frac },
                                modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                                strokeCap = StrokeCap.Round,
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(
                                    "${fmtSize(ctx, s.downloadedBytes)} / ${fmtSize(ctx, s.totalBytes)}",
                                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    "${(frac * 100).toInt()}%",
                                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                                strokeCap = StrokeCap.Round,
                            )
                            Text(
                                fmtSize(ctx, s.downloadedBytes),
                                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                is UpdateState.Verifying -> {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                        strokeCap = StrokeCap.Round,
                    )
                }
                is UpdateState.ReadyToInstall -> {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            stringResource(R.string.upd_ready, s.apk.versionName, s.apk.versionCode),
                            style = MaterialTheme.typography.titleSmall,
                            color = ZenkaiSuccess,
                        )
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
                }
                is UpdateState.InstallRequested -> {
                    Text(stringResource(R.string.upd_installing), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                is UpdateState.Error -> {
                    Text(stringResource(s.messageRes), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }

            // Full-width pill CTA button
            val btnShape = RoundedCornerShape(26.dp)
            when (val s = state) {
                is UpdateState.Idle, is UpdateState.UpToDate -> {
                    Button(
                        onClick = { UpdateManager.check(ctx) },
                        shape = btnShape,
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.upd_check_btn), style = MaterialTheme.typography.labelLarge)
                    }
                }
                is UpdateState.Error -> {
                    Button(
                        onClick = { UpdateManager.check(ctx) },
                        shape = btnShape,
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.upd_retry_btn), style = MaterialTheme.typography.labelLarge)
                    }
                }
                is UpdateState.UpdateAvailable -> {
                    Button(
                        onClick = { UpdateManager.download(ctx, s.release) },
                        shape = btnShape,
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.upd_download_btn), style = MaterialTheme.typography.labelLarge)
                    }
                }
                is UpdateState.Downloading -> {
                    OutlinedButton(
                        onClick = { UpdateManager.cancel(ctx) },
                        shape = btnShape,
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                    ) {
                        Text(stringResource(R.string.cancel), style = MaterialTheme.typography.labelLarge)
                    }
                }
                is UpdateState.ReadyToInstall -> {
                    Button(
                        onClick = {
                            if (!UpdateManager.canInstallPackages(ctx)) {
                                needInstallPerm = true
                                UpdateManager.openInstallPermissionSettings(ctx)
                            } else {
                                needInstallPerm = false
                                UpdateManager.launchInstaller(ctx, s.release, s.apk)
                            }
                        },
                        shape = btnShape,
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    ) {
                        Icon(Icons.Rounded.SystemUpdate, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(if (needInstallPerm) R.string.allow else R.string.upd_install_btn), style = MaterialTheme.typography.labelLarge)
                    }
                }
                else -> {}
            }
        }
    }
}
