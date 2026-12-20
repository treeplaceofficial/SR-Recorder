package com.recora.app.ui.home

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Screenshot
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.recora.app.R
import com.recora.app.core.Prefs
import com.recora.app.media.Item
import com.recora.app.overlay.Overlay
import com.recora.app.rec.BubbleService
import com.recora.app.rec.CaptureService
import com.recora.app.rec.Phase
import com.recora.app.rec.ProjectionActivity
import com.recora.app.rec.Rec
import com.recora.app.rec.engine.AudioCapture
import com.recora.app.ui.Hint
import com.recora.app.ui.Lib
import com.recora.app.ui.Thumb
import com.recora.app.ui.fmtDur
import com.recora.app.ui.prefs
import com.recora.app.ui.save
import com.recora.app.ui.theme.RecRed
import kotlinx.coroutines.delay

@Composable
fun HomeScreen(onOpen: (Item) -> Unit, onAll: () -> Unit, onSettings: () -> Unit) {
    val ctx = LocalContext.current
    val p = prefs()
    val s by Rec.state.collectAsState()
    var resumed by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumed++ }
    val canOverlay = remember(resumed) { Overlay.can(ctx) }
    val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { resumed++ }

    Column(Modifier.verticalScroll(rememberScrollState()).statusBarsPadding().padding(bottom = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 18.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
                Text(summary(p), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = onSettings) { Text(stringResource(R.string.quality)) }
        }

        AnimatedVisibility(!p.welcomed, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Welcome(onGo = {
                val need = buildList {
                    if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
                    if (p.hasAudio) add(Manifest.permission.RECORD_AUDIO)
                }
                if (need.isNotEmpty()) perms.launch(need.toTypedArray())
                save { it.copy(welcomed = true) }
            }, onSkip = { save { it.copy(welcomed = true) } })
        }

        RecordCard(s, p)

        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            BigAction(Icons.Rounded.Screenshot, stringResource(R.string.screenshot), Modifier.weight(1f), enabled = !s.busy || s.recording) {
                ProjectionActivity.start(ctx, CaptureService.MODE_SHOT)
            }
            BigAction(Icons.Rounded.TouchApp, stringResource(if (p.quickBubble) R.string.quick_off else R.string.quick_btn), Modifier.weight(1f), on = p.quickBubble) {
                if (!p.quickBubble) {
                    if (!Overlay.can(ctx)) { openOverlay(ctx); return@BigAction }
                    save { it.copy(quickBubble = true) }
                    BubbleService.start(ctx)
                } else {
                    save { it.copy(quickBubble = false) }
                    BubbleService.stop(ctx)
                }
            }
        }

        Text(stringResource(R.string.sound), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 28.dp, top = 14.dp, bottom = 8.dp))
        val labels = listOf(R.string.audio_none, R.string.audio_mic, R.string.audio_inner, R.string.audio_both)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            labels.forEachIndexed { i, l ->
                val ok = i == Prefs.AUDIO_NONE || i == Prefs.AUDIO_MIC || Build.VERSION.SDK_INT >= 29
                SegmentedButton(
                    selected = p.audio == i,
                    onClick = {
                        save { it.copy(audio = i) }
                        if (i != Prefs.AUDIO_NONE && ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) perms.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                    },
                    enabled = ok && !s.busy,
                    shape = SegmentedButtonDefaults.itemShape(i, labels.size),
                    icon = {},
                ) { Text(stringResource(l), maxLines = 1, style = MaterialTheme.typography.labelMedium) }
            }
        }
        if (p.needsInner) Text(stringResource(R.string.inner_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 28.dp, vertical = 6.dp))

        Text(stringResource(R.string.while_recording), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 28.dp, top = 14.dp, bottom = 8.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Toggle(Icons.Rounded.Layers, stringResource(R.string.floating), p.bubble, Modifier.weight(1f)) { v ->
                save { it.copy(bubble = v) }
                if (v && !Overlay.can(ctx)) openOverlay(ctx)
            }
            Toggle(Icons.Rounded.PhotoCamera, stringResource(R.string.facecam), p.cam, Modifier.weight(1f)) { v ->
                save { it.copy(cam = v) }
                if (v && ctx.checkSelfPermission(Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) perms.launch(arrayOf(Manifest.permission.CAMERA))
                if (v && !Overlay.can(ctx)) openOverlay(ctx)
            }
        }

        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if ((p.bubble || p.cam || p.quickBubble) && !canOverlay) Hint(stringResource(R.string.hint_overlay), stringResource(R.string.allow), { openOverlay(ctx) })
            if (s.audioNote != 0 && s.phase == Phase.IDLE) Hint(stringResource(when (s.audioNote) {
                AudioCapture.NOTE_NO_INNER -> R.string.note_no_inner
                AudioCapture.NOTE_NO_MIC -> R.string.note_no_mic
                else -> R.string.note_no_audio_perm
            }), null, null)
            s.error?.let { if (s.phase == Phase.IDLE) Hint(it, stringResource(R.string.close), { Rec.set(null) { st -> st.copy(error = null) } }) }
        }

        val videos by Lib.videos.collectAsState()
        if (videos.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(start = 28.dp, end = 12.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.recent), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                TextButton(onClick = onAll) { Text(stringResource(R.string.all)); Icon(Icons.Rounded.ChevronRight, null, Modifier.size(18.dp)) }
            }
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(videos.take(8), key = { it.uri.toString() }) { v ->
                    Column(Modifier.width(118.dp).clip(RoundedCornerShape(18.dp)).clickable { onOpen(v) }) {
                        Box {
                            Thumb(v, Modifier.fillMaxWidth().aspectRatio(0.62f).clip(RoundedCornerShape(18.dp)))
                            Text(fmtDur(v.duration), color = Color.White, style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp).background(Color(0x99000000), RoundedCornerShape(8.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
                        }
                    }
                }
            }
        }
    }
}

private fun openOverlay(ctx: android.content.Context) {
    runCatching {
        ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

@Composable
private fun summary(p: Prefs): String {
    val res = if (p.resolution == 0) stringResource(R.string.res_native) else "${p.resolution}p"
    val codec = if (p.hevc) "H.265" else "H.264"
    return "$res · ${p.fps} FPS · $codec"
}

@Composable
private fun Welcome(onGo: () -> Unit, onSkip: () -> Unit) {
    Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Column(Modifier.padding(20.dp)) {
            Text(stringResource(R.string.welcome_title), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Spacer(Modifier.height(6.dp))
            Text(stringResource(R.string.welcome_text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = onGo) { Text(stringResource(R.string.welcome_go)) }
                TextButton(onClick = onSkip) { Text(stringResource(R.string.later)) }
            }
        }
    }
}

@Composable
private fun RecordCard(s: com.recora.app.rec.RecState, p: Prefs) {
    val ctx = LocalContext.current
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(s.phase) {
        while (s.recording) { now = SystemClock.elapsedRealtime(); delay(500) }
    }
    val rec = s.recording || s.phase == Phase.COUNTDOWN || s.phase == Phase.STARTING
    Surface(shape = RoundedCornerShape(32.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Column(Modifier.fillMaxWidth().padding(vertical = 26.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            RecordButton(rec, s.phase == Phase.PAUSED) {
                when {
                    s.recording || s.phase == Phase.COUNTDOWN || s.phase == Phase.STARTING -> CaptureService.send(ctx, CaptureService.ACTION_STOP)
                    !s.busy -> ProjectionActivity.start(ctx, CaptureService.MODE_RECORD)
                }
            }
            Spacer(Modifier.height(18.dp))
            val big = when (s.phase) {
                Phase.RECORDING, Phase.PAUSED -> Rec.clock(s.elapsed(now))
                Phase.COUNTDOWN -> s.countdown.toString()
                Phase.STARTING -> "…"
                Phase.STOPPING -> stringResource(R.string.saving)
                else -> null
            }
            if (big != null) {
                Text(big, style = MaterialTheme.typography.displaySmall.copy(fontFeatureSettings = "tnum"), color = if (s.phase == Phase.PAUSED) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                Text(stringResource(when (s.phase) {
                    Phase.PAUSED -> R.string.n_paused
                    Phase.COUNTDOWN -> R.string.starting_soon
                    Phase.STOPPING -> R.string.saving_text
                    Phase.STARTING -> R.string.n_preparing
                    else -> R.string.n_recording
                }), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text(stringResource(R.string.ready), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.ready_text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 24.dp))
            }
            AnimatedVisibility(s.recording, enter = expandVertically(spring()) + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    val paused = s.phase == Phase.PAUSED
                    Ctl(if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, stringResource(if (paused) R.string.resume else R.string.pause)) {
                        CaptureService.send(ctx, if (paused) CaptureService.ACTION_RESUME else CaptureService.ACTION_PAUSE)
                    }
                    Ctl(Icons.Rounded.Screenshot, stringResource(R.string.screenshot)) { CaptureService.send(ctx, CaptureService.ACTION_SHOT) }
                    Ctl(Icons.Rounded.Brush, stringResource(R.string.draw), on = s.drawOn) { CaptureService.send(ctx, CaptureService.ACTION_DRAW) }
                    Ctl(Icons.Rounded.Videocam, stringResource(R.string.facecam), on = s.camOn) { CaptureService.send(ctx, CaptureService.ACTION_CAM) }
                }
            }
        }
    }
}

@Composable
private fun RecordButton(rec: Boolean, paused: Boolean, onClick: () -> Unit) {
    val inner by animateDpAsState(if (rec) 40.dp else 72.dp, spring(dampingRatio = 0.6f, stiffness = 500f), label = "inner")
    val corner by animateDpAsState(if (rec) 12.dp else 36.dp, spring(dampingRatio = 0.7f, stiffness = 500f), label = "corner")
    val pulse = rememberInfiniteTransition(label = "pulse")
    val k by pulse.animateFloat(1f, 1.08f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "k")
    val ring by animateColorAsState(if (rec) RecRed.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant, label = "ring")
    val desc = stringResource(if (rec) R.string.stop else R.string.record)
    Box(
        Modifier.size(120.dp).scale(if (rec && !paused) k else 1f).clip(CircleShape)
            .border(5.dp, ring, CircleShape)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = androidx.compose.material3.ripple(), role = Role.Button, onClick = onClick)
            .semantics { contentDescription = desc },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(inner).clip(RoundedCornerShape(corner)).background(RecRed))
    }
}

@Composable
private fun Ctl(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, on: Boolean = false, onClick: () -> Unit) {
    FilledTonalIconButton(
        onClick = onClick, modifier = Modifier.size(52.dp),
        colors = if (on) IconButtonDefaults.filledTonalIconButtonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)
        else IconButtonDefaults.filledTonalIconButtonColors(),
    ) { Icon(icon, desc) }
}

@Composable
private fun BigAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, modifier: Modifier, enabled: Boolean = true, on: Boolean = false, onClick: () -> Unit) {
    val bg by animateColorAsState(if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow, label = "bg")
    Surface(shape = RoundedCornerShape(24.dp), color = bg, modifier = modifier.clip(RoundedCornerShape(24.dp)).clickable(enabled = enabled, onClick = onClick)) {
        Column(Modifier.padding(16.dp)) {
            Icon(icon, null, tint = if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(10.dp))
            Text(label, style = MaterialTheme.typography.titleSmall, color = if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun Toggle(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, on: Boolean, modifier: Modifier, onChange: (Boolean) -> Unit) {
    FilterChip(
        selected = on,
        onClick = { onChange(!on) },
        label = { Text(label, maxLines = 1) },
        leadingIcon = { Icon(if (on) Icons.Rounded.Check else icon, null, Modifier.size(18.dp)) },
        modifier = modifier.height(44.dp),
        shape = RoundedCornerShape(16.dp),
    )
}
