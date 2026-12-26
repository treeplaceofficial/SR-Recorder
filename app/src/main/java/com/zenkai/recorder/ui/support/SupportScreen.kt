package com.zenkai.recorder.ui.support

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BatterySaver
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.zenkai.recorder.BuildConfig
import com.zenkai.recorder.R
import com.zenkai.recorder.core.Crash
import com.zenkai.recorder.core.Firmware
import com.zenkai.recorder.core.Phone
import com.zenkai.recorder.core.Prefs
import com.zenkai.recorder.overlay.Overlay
import com.zenkai.recorder.ui.Group
import com.zenkai.recorder.ui.Header
import com.zenkai.recorder.ui.ItemRow
import com.zenkai.recorder.ui.TopBar
import com.zenkai.recorder.ui.openIntent
import com.zenkai.recorder.ui.openOverlaySettings
import com.zenkai.recorder.ui.save
import java.io.File
import kotlinx.coroutines.launch

/** Sends this app's own installed APK, so it can be passed to another phone. */
private fun shareApp(ctx: Context) {
    runCatching {
        val dir = File(ctx.cacheDir, "share").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val out = File(dir, "Zenkai-${BuildConfig.VERSION_NAME}.apk")
        File(ctx.applicationInfo.sourceDir).copyTo(out, overwrite = true)
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", out)
        val send = Intent(Intent.ACTION_SEND).setType("application/vnd.android.package-archive")
            .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(send, ctx.getString(R.string.share_app)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure { Toast.makeText(ctx, R.string.err_share_app, Toast.LENGTH_SHORT).show() }
}

@Composable
fun SupportScreen() {
    val ctx = LocalContext.current
    var resumed by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumed++ }
    val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { resumed++ }
    var changes by remember { mutableStateOf(false) }
    var privacy by remember { mutableStateOf(false) }
    var reset by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var firmwares by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf<String?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var diag by remember { mutableStateOf(false) }
    var updates by remember { mutableStateOf(false) }
    var permsDialog by remember { mutableStateOf(false) }
    var bgDialog by remember { mutableStateOf(false) }
    val iconNow = com.zenkai.recorder.ui.prefs().icon
    val icon = remember(iconNow) { com.zenkai.recorder.ui.AppIcon.bitmap(ctx, iconNow, 192)?.asImageBitmap() }
    val versionCode = remember { com.zenkai.recorder.update.ApkVerifier.installedVersionCode(ctx) }

    val updateState by com.zenkai.recorder.update.UpdateManager.state.collectAsState()
    androidx.compose.runtime.LaunchedEffect(Unit) {
        com.zenkai.recorder.update.UpdateManager.checkOnSupportOpen(ctx)
    }

    fun has(perm: String) = ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED
    @Suppress("UNUSED_EXPRESSION") resumed
    val permStates = buildList {
        if (Build.VERSION.SDK_INT >= 33) add(Triple(R.string.p_notif, R.string.p_notif_desc, has(Manifest.permission.POST_NOTIFICATIONS)))
        add(Triple(R.string.p_mic, R.string.p_mic_desc, has(Manifest.permission.RECORD_AUDIO)))
        add(Triple(R.string.p_cam, R.string.p_cam_desc, has(Manifest.permission.CAMERA)))
        add(Triple(R.string.p_overlay, R.string.p_overlay_desc, Overlay.can(ctx)))
    }
    val grantedCount = permStates.count { it.third }
    val totalPerms = permStates.size
    val bgStates = remember(resumed) { Triple(Phone.restricted(ctx), Phone.freed(ctx), Phone.powerSave(ctx)) }
    val bgWarning = bgStates.first || bgStates.third

    Column(Modifier.fillMaxSize()) {
        TopBar(stringResource(R.string.support))
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                icon?.let { Image(it, null, Modifier.size(64.dp).clip(RoundedCornerShape(16.dp))) }
                Column(Modifier.padding(start = 16.dp)) {
                    Text(stringResource(R.string.app_title), style = MaterialTheme.typography.titleLarge)
                    Text(
                        stringResource(R.string.version_build, BuildConfig.VERSION_NAME, versionCode),
                        style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    // A long press shows firmware list and failure trials.
                    Text(
                        "Android ${Build.VERSION.RELEASE} · ${Phone.found.name}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.combinedClickable(onLongClickLabel = stringResource(R.string.fw_list), onLongClick = { firmwares = true }) {}.padding(vertical = 2.dp),
                    )
                }
            }

            // 1. Помощь (Section 9.2)
            Header(stringResource(R.string.h_help))
            Group {
                ItemRow(Icons.Outlined.MonitorHeart, stringResource(R.string.diag), stringResource(R.string.diag_sub), onClick = { diag = true }, chevron = true)
                val last = remember(resumed) { Crash.lastError(ctx) }
                ItemRow(
                    Icons.Outlined.BugReport,
                    stringResource(R.string.last_error),
                    if (last != null) stringResource(R.string.last_error_hint) else stringResource(R.string.no_errors),
                    enabled = last != null,
                    onClick = { error = last },
                    chevron = last != null,
                )
                ItemRow(Icons.Outlined.ContentCopy, stringResource(R.string.full_report), stringResource(R.string.full_report_sub), onClick = {
                    scope.launch { report = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.zenkai.recorder.rec.Reports.full(ctx, com.zenkai.recorder.App.app.settings.now()) } }
                })
            }

            // 2. Доступы (Section 9.2, 9.3, 9.4)
            Header(stringResource(R.string.s_access))
            Group {
                ItemRow(
                    Icons.Outlined.Notifications,
                    stringResource(R.string.hub_perms),
                    stringResource(R.string.hub_perms_sub),
                    onClick = { permsDialog = true },
                    value = stringResource(R.string.perms_summary, grantedCount, totalPerms),
                    good = grantedCount == totalPerms,
                    warn = grantedCount < totalPerms,
                    chevron = true,
                )
                val oemStatuses = remember(resumed) { Phone.found.entry.rows.map { it to Phone.oemStatus(ctx, it.kind) } }
                val oemNeedsFix = oemStatuses.any { it.second == false }
                val bgAllGood = !bgWarning && !oemNeedsFix
                ItemRow(
                    Icons.Outlined.BatterySaver,
                    stringResource(R.string.s_back),
                    stringResource(R.string.hub_bg_sub),
                    onClick = { bgDialog = true },
                    value = stringResource(if (bgAllGood) R.string.bg_summary_ok else R.string.bg_summary_warn),
                    bad = bgStates.first,
                    warn = !bgStates.first && !bgAllGood,
                    good = bgAllGood,
                    chevron = true,
                )
            }

            // 3. О приложении (Section 9.2)
            Header(stringResource(R.string.hub_about))
            Group {
                ItemRow(Icons.Outlined.AutoAwesome, stringResource(R.string.features), stringResource(R.string.features_sub), onClick = { changes = true }, chevron = true)
                ItemRow(Icons.Outlined.PrivacyTip, stringResource(R.string.privacy), stringResource(R.string.privacy_sub), onClick = { privacy = true }, chevron = true)
                ItemRow(Icons.Outlined.Share, stringResource(R.string.share_app), null, onClick = { shareApp(ctx) })
            }

            // 4. Обновления (Variant B — live status pill + dot on Support tab open)
            Header(stringResource(R.string.updates_title))
            Group {
                UpdateHubRow(
                    state = updateState,
                    currentVersion = BuildConfig.VERSION_NAME,
                    onClick = { updates = true },
                )
            }

            // 5. Сброс (Section 9.2 — separate danger group at bottom)
            Group {
                ItemRow(
                    Icons.Outlined.Restore,
                    stringResource(R.string.reset),
                    stringResource(R.string.reset_sub),
                    onClick = { reset = true },
                    danger = true,
                )
            }
        }
    }

    if (updates) UpdateDialog { updates = false }

    if (permsDialog) AlertDialog(
        onDismissRequest = { permsDialog = false },
        title = { Text(stringResource(R.string.hub_perms)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val yes = stringResource(R.string.granted)
                val no = stringResource(R.string.not_granted)
                if (Build.VERSION.SDK_INT >= 33) {
                    val ok = has(Manifest.permission.POST_NOTIFICATIONS)
                    ItemRow(Icons.Outlined.Notifications, stringResource(R.string.p_notif), stringResource(R.string.p_notif_desc), onClick = { perms.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) }, value = if (ok) yes else no, bad = !ok, good = ok)
                }
                val micOk = has(Manifest.permission.RECORD_AUDIO)
                ItemRow(Icons.Outlined.Mic, stringResource(R.string.p_mic), stringResource(R.string.p_mic_desc), onClick = { perms.launch(arrayOf(Manifest.permission.RECORD_AUDIO)) }, value = if (micOk) yes else no, warn = !micOk, good = micOk)
                val camOk = has(Manifest.permission.CAMERA)
                ItemRow(Icons.Outlined.PhotoCamera, stringResource(R.string.p_cam), stringResource(R.string.p_cam_desc), onClick = { perms.launch(arrayOf(Manifest.permission.CAMERA)) }, value = if (camOk) yes else no, good = camOk)
                val ovOk = Overlay.can(ctx)
                ItemRow(Icons.Outlined.Layers, stringResource(R.string.p_overlay), stringResource(R.string.p_overlay_desc), onClick = { openOverlaySettings(ctx) }, value = if (ovOk) yes else no, warn = !ovOk, good = ovOk)
            }
        },
        confirmButton = { TextButton(onClick = { permsDialog = false }) { Text(stringResource(R.string.close)) } },
    )

    if (bgDialog) AlertDialog(
        onDismissRequest = { bgDialog = false },
        title = { Text(stringResource(R.string.s_back)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (Build.VERSION.SDK_INT >= 28) {
                    ItemRow(Icons.Outlined.RestartAlt, stringResource(R.string.st_bg), null, onClick = { Phone.openApp(ctx) }, value = stringResource(if (bgStates.first) R.string.st_bg_no else R.string.st_bg_ok), bad = bgStates.first, good = !bgStates.first)
                }
                ItemRow(Icons.Outlined.BatterySaver, stringResource(R.string.st_doze), null, value = stringResource(if (bgStates.second) R.string.st_doze_ok else R.string.st_doze_no), good = bgStates.second, warn = !bgStates.second, onClick = {
                    if (!openIntent(ctx, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))) Phone.openApp(ctx)
                })
                ItemRow(Icons.Outlined.BatterySaver, stringResource(R.string.st_save), null, value = stringResource(if (bgStates.third) R.string.st_save_on else R.string.st_save_off), bad = bgStates.third, good = !bgStates.third, onClick = {
                    if (!openIntent(ctx, Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS))) Phone.openApp(ctx)
                })
                for (r in Phone.found.entry.rows) {
                    val status = remember(resumed, r.kind) { Phone.oemStatus(ctx, r.kind) }
                    val statusLabel = when (status) {
                        true -> stringResource(R.string.bg_state_on)
                        false -> stringResource(R.string.bg_state_off)
                        null -> if (r.kind == Firmware.Kind.RECENTS) stringResource(R.string.bg_state_tip) else stringResource(R.string.check_manually)
                    }
                    val subText = when (status) {
                        true -> null
                        false -> Phone.pathHint(ctx, r)
                        null -> Phone.where(ctx, r)
                    }
                    ItemRow(
                        icon = when (r.kind) {
                            Firmware.Kind.BATTERY -> Icons.Outlined.BatterySaver
                            Firmware.Kind.RECENTS -> Icons.Outlined.PushPin
                            Firmware.Kind.POPUP -> Icons.Outlined.Layers
                            else -> Icons.Outlined.RestartAlt
                        },
                        title = Phone.title(ctx, r.kind),
                        sub = subText,
                        value = statusLabel,
                        good = status == true,
                        warn = status == false,
                        onClick = if (r.kind == Firmware.Kind.RECENTS) null else ({ Phone.open(ctx, r) }),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { bgDialog = false }) { Text(stringResource(R.string.close)) } },
    )

    if (changes) AlertDialog(
        onDismissRequest = { changes = false },
        title = { Text(stringResource(R.string.features)) },
        text = {
            // Section names stand out; each point is a line of its own.
            val raw = stringResource(R.string.features_text)
            val head = MaterialTheme.colorScheme.primary
            val shown = androidx.compose.ui.text.buildAnnotatedString {
                raw.lines().forEachIndexed { i, line ->
                    if (i > 0) append("\n")
                    if (line.isNotBlank() && !line.startsWith("•")) {
                        pushStyle(androidx.compose.ui.text.SpanStyle(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, color = head))
                        append(line); pop()
                    } else append(line)
                }
            }
            Text(shown, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.verticalScroll(rememberScrollState()))
        },
        confirmButton = { TextButton(onClick = { changes = false }) { Text(stringResource(R.string.close)) } },
    )
    if (privacy) AlertDialog(
        onDismissRequest = { privacy = false },
        title = { Text(stringResource(R.string.privacy)) },
        text = { Text(stringResource(R.string.privacy_text), style = MaterialTheme.typography.bodyMedium) },
        confirmButton = { TextButton(onClick = { privacy = false }) { Text(stringResource(R.string.close)) } },
    )
    if (reset) AlertDialog(
        onDismissRequest = { reset = false },
        title = { Text(stringResource(R.string.reset)) },
        text = { Text(stringResource(R.string.reset_text)) },
        // The settings go back to their start; the library's own marks (favourites, recovered) and the icon stay.
        confirmButton = { TextButton(onClick = { reset = false; save { Prefs(welcomed = true, version = it.version, icon = it.icon, favs = it.favs, recovered = it.recovered, tipXiaomi = it.tipXiaomi) } }) { Text(stringResource(R.string.reset)) } },
        dismissButton = { TextButton(onClick = { reset = false }) { Text(stringResource(R.string.cancel)) } },
    )
    if (firmwares) Firmwares { firmwares = false }
    report?.let { text ->
        AlertDialog(
            onDismissRequest = { report = null },
            title = { Text(stringResource(R.string.full_report)) },
            text = {
                Column {
                    Text(stringResource(R.string.full_report_look), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.height(360.dp).verticalScroll(rememberScrollState()))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    openIntent(ctx, Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null)); report = null
                }) { Text(stringResource(R.string.share)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    ctx.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("Zenkai", text))
                    if (Build.VERSION.SDK_INT < 33) Toast.makeText(ctx, R.string.copied, Toast.LENGTH_SHORT).show()
                    report = null
                }) { Text(stringResource(R.string.copy)) }
            },
        )
    }
    if (diag) DiagnosticsScreen { diag = false }
    error?.let { text ->
        AlertDialog(
            onDismissRequest = { error = null },
            title = { Text(stringResource(R.string.last_error)) },
            text = { Text(text.take(1500), style = MaterialTheme.typography.bodySmall, modifier = Modifier.height(320.dp).verticalScroll(rememberScrollState())) },
            confirmButton = {
                TextButton(onClick = {
                    openIntent(ctx, Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
                    error = null
                }) { Text(stringResource(R.string.crash_send)) }
            },
            dismissButton = { TextButton(onClick = { error = null }) { Text(stringResource(R.string.close)) } },
        )
    }
}

@Composable
private fun FirmwareRow(r: Firmware.Row, open: (() -> Unit)?) {
    val ctx = LocalContext.current
    // Locking the card is done in the recents, there is no screen to open.
    ItemRow(if (r.kind == Firmware.Kind.RECENTS) Icons.Outlined.PushPin else Icons.Outlined.RestartAlt, Phone.title(ctx, r.kind), Phone.where(ctx, r), onClick = open.takeIf { r.kind != Firmware.Kind.RECENTS })
}

/** What people with each firmware see. Only the texts: the buttons do nothing here. */
@Composable
private fun Firmwares(close: () -> Unit) {
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.fw_list)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(Phone.line + " (" + Phone.sure(ctx) + ")", style = MaterialTheme.typography.bodySmall)
                Trials()
                for (e in Firmware.TABLE) {
                    Header(if (e.id == "other") stringResource(R.string.fw_other) else if (e.id == "stock") stringResource(R.string.fw_stock) else e.names.joinToString(" / "))
                    Text(stringResource(R.string.fw_island, Phone.island(ctx, e)) + (e.game?.let { "\n" + stringResource(R.string.fw_game, it) } ?: "") + "\n" + stringResource(if (e.hard) R.string.fw_hard else R.string.fw_soft),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    for (r in e.rows) FirmwareRow(r, null)
                    for (why in listOf(10, 3, 9, 4)) Phone.tip(ctx, why, e)?.let { Text("— $it", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 3.dp)) }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.close)) } },
    )
}

/** Failures on purpose, for checking on a real phone that a recording survives them; each works once. */
@Composable
private fun Trials() {
    val t = com.zenkai.recorder.rec.Trial
    var n by remember { mutableIntStateOf(0) }
    @Suppress("UNUSED_EXPRESSION") n
    Header(stringResource(R.string.trial))
    Text(stringResource(R.string.trial_sub), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    @Composable fun row(name: String, on: Boolean, set: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        androidx.compose.material3.Switch(on, { set(it); n++ })
    }
    row(stringResource(R.string.trial_rungs, 3), t.failRungs > 0) { t.failRungs = if (it) 3 else 0 }
    row(stringResource(R.string.trial_encoder), t.encoderAt10) { t.encoderAt10 = it }
    row(stringResource(R.string.trial_system), t.systemAt10) { t.systemAt10 = it }
    row(stringResource(R.string.trial_mic), t.micSilent) { t.micSilent = it }
    row(stringResource(R.string.trial_frames), t.noFrames) { t.noFrames = it }
}

/** Variant B live update card inside Support hub with status pill badge and new-version indicator dot. */
@Composable
private fun UpdateHubRow(
    state: com.zenkai.recorder.update.UpdateState,
    currentVersion: String,
    onClick: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    val success = com.zenkai.recorder.ui.theme.ZenkaiSuccess
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    val showDot = state is com.zenkai.recorder.update.UpdateState.UpdateAvailable ||
        state is com.zenkai.recorder.update.UpdateState.ReadyToInstall

    val pill: Pair<String, androidx.compose.ui.graphics.Color>? = when (state) {
        is com.zenkai.recorder.update.UpdateState.UpToDate ->
            stringResource(R.string.upd_pill_uptodate) to success
        is com.zenkai.recorder.update.UpdateState.UpdateAvailable ->
            stringResource(R.string.upd_pill_new, state.release.tagName) to accent
        is com.zenkai.recorder.update.UpdateState.ReadyToInstall,
        is com.zenkai.recorder.update.UpdateState.InstallRequested ->
            stringResource(R.string.upd_badge_ready) to success
        is com.zenkai.recorder.update.UpdateState.Checking ->
            stringResource(R.string.upd_pill_checking) to muted
        is com.zenkai.recorder.update.UpdateState.Downloading ->
            stringResource(R.string.upd_downloading, state.release.tagName) to accent
        is com.zenkai.recorder.update.UpdateState.Verifying ->
            stringResource(R.string.upd_verifying) to muted
        is com.zenkai.recorder.update.UpdateState.Error ->
            stringResource(R.string.upd_pill_offline) to muted
        is com.zenkai.recorder.update.UpdateState.Idle -> null
    }

    val primaryLine = when (state) {
        is com.zenkai.recorder.update.UpdateState.UpToDate ->
            stringResource(R.string.upd_hub_uptodate, currentVersion)
        is com.zenkai.recorder.update.UpdateState.UpdateAvailable ->
            stringResource(R.string.upd_hub_available, state.release.tagName)
        is com.zenkai.recorder.update.UpdateState.ReadyToInstall ->
            stringResource(R.string.upd_ready, state.apk.versionName, state.apk.versionCode)
        is com.zenkai.recorder.update.UpdateState.InstallRequested ->
            stringResource(R.string.upd_installing)
        is com.zenkai.recorder.update.UpdateState.Checking ->
            stringResource(R.string.upd_checking)
        is com.zenkai.recorder.update.UpdateState.Downloading ->
            stringResource(R.string.upd_downloading, state.release.tagName)
        is com.zenkai.recorder.update.UpdateState.Verifying ->
            stringResource(R.string.upd_verifying)
        is com.zenkai.recorder.update.UpdateState.Error ->
            stringResource(R.string.upd_hub_offline, currentVersion)
        is com.zenkai.recorder.update.UpdateState.Idle ->
            stringResource(R.string.upd_hub_value, currentVersion)
    }

    val secondaryLine = when (state) {
        is com.zenkai.recorder.update.UpdateState.UpdateAvailable ->
            stringResource(R.string.upd_hub_tap_install, currentVersion)
        is com.zenkai.recorder.update.UpdateState.Error ->
            stringResource(R.string.upd_hub_offline_sub)
        else -> stringResource(R.string.updates_sub)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Outlined.SystemUpdate,
                contentDescription = null,
                tint = if (showDot) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
            if (showDot) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(accent)
                )
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.updates_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                pill?.let { (label, color) ->
                    Surface(
                        shape = CircleShape,
                        color = color.copy(alpha = 0.16f),
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = color,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            Text(
                text = primaryLine,
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                color = if (showDot) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = secondaryLine,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}
