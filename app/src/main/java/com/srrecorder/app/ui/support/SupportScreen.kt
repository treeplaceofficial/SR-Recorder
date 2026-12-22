package com.srrecorder.app.ui.support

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
import com.srrecorder.app.BuildConfig
import com.srrecorder.app.R
import com.srrecorder.app.core.Crash
import com.srrecorder.app.core.Prefs
import com.srrecorder.app.overlay.Overlay
import com.srrecorder.app.ui.Gap
import com.srrecorder.app.ui.Header
import com.srrecorder.app.ui.ItemRow
import com.srrecorder.app.ui.TopBar
import com.srrecorder.app.ui.openIntent
import com.srrecorder.app.ui.openOverlaySettings
import com.srrecorder.app.ui.save
import java.io.File

/** Sends this app's own installed APK, so it can be passed to another phone. */
private fun shareApp(ctx: Context) {
    runCatching {
        val dir = File(ctx.cacheDir, "share").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val out = File(dir, "SR-Recorder-${BuildConfig.VERSION_NAME}.apk")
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
    var diag by remember { mutableStateOf(false) }
    val iconNow = com.srrecorder.app.ui.prefs().icon
    val icon = remember(iconNow) { com.srrecorder.app.ui.AppIcon.bitmap(ctx, iconNow, 192)?.asImageBitmap() }

    Column(Modifier.fillMaxSize()) {
        TopBar(stringResource(R.string.support))
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 96.dp)) {
            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                Column(Modifier.padding(vertical = 18.dp)) {
                    icon?.let { Image(it, null, Modifier.align(Alignment.CenterHorizontally).size(84.dp).clip(RoundedCornerShape(22.dp))) }
                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(R.string.app_title) + " · " + stringResource(R.string.version_n, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.titleMedium, modifier = Modifier.align(Alignment.CenterHorizontally))
                    Text("Android ${Build.VERSION.RELEASE} · ${Build.MANUFACTURER} ${Build.MODEL}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.align(Alignment.CenterHorizontally))
                    Spacer(Modifier.height(8.dp))
                    ItemRow(Icons.Outlined.AutoAwesome, stringResource(R.string.features), stringResource(R.string.features_sub), onClick = { changes = true })
                    ItemRow(Icons.Outlined.Share, stringResource(R.string.share_app), null, onClick = { shareApp(ctx) })
                    ItemRow(Icons.Outlined.PrivacyTip, stringResource(R.string.privacy), stringResource(R.string.privacy_sub), onClick = { privacy = true })
                }
            }
            Header(stringResource(R.string.s_access))
            fun has(perm: String) = ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED
            @Suppress("UNUSED_EXPRESSION") resumed
            val yes = stringResource(R.string.granted)
            val no = stringResource(R.string.not_granted)
            if (Build.VERSION.SDK_INT >= 33) ItemRow(Icons.Outlined.Notifications, stringResource(R.string.p_notif), if (has(Manifest.permission.POST_NOTIFICATIONS)) yes else no, onClick = { perms.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) })
            ItemRow(Icons.Outlined.Mic, stringResource(R.string.p_mic), if (has(Manifest.permission.RECORD_AUDIO)) yes else no, onClick = { perms.launch(arrayOf(Manifest.permission.RECORD_AUDIO)) })
            ItemRow(Icons.Outlined.PhotoCamera, stringResource(R.string.p_cam), if (has(Manifest.permission.CAMERA)) yes else no, onClick = { perms.launch(arrayOf(Manifest.permission.CAMERA)) })
            ItemRow(Icons.Outlined.Layers, stringResource(R.string.p_overlay), if (Overlay.can(ctx)) yes else no, onClick = { openOverlaySettings(ctx) })
            if (com.srrecorder.app.ui.Xiaomi.here) {
                ItemRow(Icons.Outlined.RestartAlt, stringResource(R.string.xiaomi_autostart), stringResource(R.string.xiaomi_autostart_sub), onClick = { com.srrecorder.app.ui.Xiaomi.autostart(ctx) })
                ItemRow(Icons.Outlined.BatterySaver, stringResource(R.string.xiaomi_battery), stringResource(R.string.xiaomi_battery_sub), onClick = { com.srrecorder.app.ui.Xiaomi.battery(ctx) })
            } else ItemRow(Icons.Outlined.BatterySaver, stringResource(R.string.p_battery), stringResource(R.string.p_battery_hint), onClick = {
                openIntent(ctx, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName)))
            })

            Header(stringResource(R.string.h_help))
            ItemRow(Icons.Outlined.MonitorHeart, stringResource(R.string.diag), stringResource(R.string.diag_sub), onClick = { diag = true })
            val last = remember(resumed) { Crash.lastError(ctx) }
            ItemRow(Icons.Outlined.BugReport, stringResource(R.string.last_error), if (last != null) stringResource(R.string.last_error_hint) else stringResource(R.string.no_errors), enabled = last != null, onClick = { error = last })
            ItemRow(Icons.Outlined.Restore, stringResource(R.string.reset), stringResource(R.string.reset_sub), onClick = { reset = true })
        }
    }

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
