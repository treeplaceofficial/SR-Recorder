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
import androidx.compose.runtime.Composable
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
    val iconNow = com.zenkai.recorder.ui.prefs().icon
    val icon = remember(iconNow) { com.zenkai.recorder.ui.AppIcon.bitmap(ctx, iconNow, 192)?.asImageBitmap() }

    Column(Modifier.fillMaxSize()) {
        TopBar(stringResource(R.string.support))
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 96.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 28.dp, end = 20.dp, top = 8.dp, bottom = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                icon?.let { Image(it, null, Modifier.size(72.dp).clip(RoundedCornerShape(com.zenkai.recorder.ui.theme.ZenkaiTokens.CardRadius))) }
                Column(Modifier.padding(start = 20.dp)) {
                    Text(stringResource(R.string.app_title), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.version_n, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.bodyMedium)
                    // A long press shows what people with other phones are told (and the trial failures).
                    Text(Phone.line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.combinedClickable(onLongClickLabel = stringResource(R.string.fw_list), onLongClick = { firmwares = true }) {}.padding(vertical = 4.dp))
                }
            }
            Group {
                ItemRow(androidx.compose.material.icons.Icons.Outlined.SystemUpdate, stringResource(R.string.updates_title), stringResource(R.string.updates_sub), onClick = { updates = true })
                ItemRow(Icons.Outlined.AutoAwesome, stringResource(R.string.features), stringResource(R.string.features_sub), onClick = { changes = true })
                ItemRow(Icons.Outlined.Share, stringResource(R.string.share_app), null, onClick = { shareApp(ctx) })
                ItemRow(Icons.Outlined.PrivacyTip, stringResource(R.string.privacy), stringResource(R.string.privacy_sub), onClick = { privacy = true })
            }
            Header(stringResource(R.string.s_access))
            fun has(perm: String) = ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED
            @Suppress("UNUSED_EXPRESSION") resumed
            val yes = stringResource(R.string.granted)
            val no = stringResource(R.string.not_granted)
            Group {
                if (Build.VERSION.SDK_INT >= 33) {
                    val ok = has(Manifest.permission.POST_NOTIFICATIONS)
                    ItemRow(Icons.Outlined.Notifications, stringResource(R.string.p_notif), null, onClick = { perms.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) }, value = if (ok) yes else no, bad = !ok, good = ok)
                }
                val micOk = has(Manifest.permission.RECORD_AUDIO)
                ItemRow(Icons.Outlined.Mic, stringResource(R.string.p_mic), null, onClick = { perms.launch(arrayOf(Manifest.permission.RECORD_AUDIO)) }, value = if (micOk) yes else no, good = micOk)
                val camOk = has(Manifest.permission.CAMERA)
                ItemRow(Icons.Outlined.PhotoCamera, stringResource(R.string.p_cam), null, onClick = { perms.launch(arrayOf(Manifest.permission.CAMERA)) }, value = if (camOk) yes else no, good = camOk)
                val ovOk = Overlay.can(ctx)
                ItemRow(Icons.Outlined.Layers, stringResource(R.string.p_overlay), null, onClick = { openOverlaySettings(ctx) }, value = if (ovOk) yes else no, good = ovOk)
            }
            Header(stringResource(R.string.s_back))
            Group {
                // What Android itself tells about work in the background.
                val states = remember(resumed) { Triple(Phone.restricted(ctx), Phone.freed(ctx), Phone.powerSave(ctx)) }
                if (Build.VERSION.SDK_INT >= 28) ItemRow(Icons.Outlined.RestartAlt, stringResource(R.string.st_bg), null, onClick = { Phone.openApp(ctx) }, value = stringResource(if (states.first) R.string.st_bg_no else R.string.st_bg_ok), bad = states.first, good = !states.first)
                ItemRow(Icons.Outlined.BatterySaver, stringResource(R.string.st_doze), null, value = stringResource(if (states.second) R.string.st_doze_ok else R.string.st_doze_no), good = states.second, onClick = {
                    if (!openIntent(ctx, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))) Phone.openApp(ctx)
                })
                ItemRow(Icons.Outlined.BatterySaver, stringResource(R.string.st_save), null, value = stringResource(if (states.third) R.string.st_save_on else R.string.st_save_off), bad = states.third, good = !states.third, onClick = {
                    if (!openIntent(ctx, Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS))) Phone.openApp(ctx)
                })
                // What the maker's shell hides from apps: the person looks, the button leads there.
                for (r in Phone.found.entry.rows) FirmwareRow(r) { Phone.open(ctx, r) }
            }
            Header(stringResource(R.string.h_help))
            Group {
                ItemRow(Icons.Outlined.MonitorHeart, stringResource(R.string.diag), stringResource(R.string.diag_sub), onClick = { diag = true })
                val last = remember(resumed) { Crash.lastError(ctx) }
                ItemRow(Icons.Outlined.BugReport, stringResource(R.string.last_error), if (last != null) stringResource(R.string.last_error_hint) else stringResource(R.string.no_errors), enabled = last != null, onClick = { error = last })
                ItemRow(Icons.Outlined.ContentCopy, stringResource(R.string.full_report), stringResource(R.string.full_report_sub), onClick = {
                    scope.launch { report = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.zenkai.recorder.rec.Reports.full(ctx, com.zenkai.recorder.App.app.settings.now()) } }
                })
                ItemRow(Icons.Outlined.Restore, stringResource(R.string.reset), stringResource(R.string.reset_sub), onClick = { reset = true })
            }
        }
    }

    if (updates) UpdateDialog { updates = false }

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
