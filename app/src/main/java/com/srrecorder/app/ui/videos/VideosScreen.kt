package com.srrecorder.app.ui.videos

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Brush
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.HighQuality
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.ScreenshotMonitor
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.RadioButtonChecked
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material.icons.outlined.SearchOff
import com.srrecorder.app.R
import com.srrecorder.app.core.Prefs
import com.srrecorder.app.media.Item
import com.srrecorder.app.media.Storage
import com.srrecorder.app.overlay.Overlay
import com.srrecorder.app.rec.CaptureService
import com.srrecorder.app.rec.Phase
import com.srrecorder.app.rec.Rec
import com.srrecorder.app.rec.RecState
import com.srrecorder.app.rec.engine.AudioCapture
import com.srrecorder.app.ui.Hint
import com.srrecorder.app.ui.Lib
import com.srrecorder.app.ui.Thumb
import com.srrecorder.app.ui.TopBar
import com.srrecorder.app.ui.fmtDate
import com.srrecorder.app.ui.fmtDur
import com.srrecorder.app.ui.fmtHours
import com.srrecorder.app.ui.fmtSize
import com.srrecorder.app.ui.library.Actions
import com.srrecorder.app.ui.library.DeleteDialog
import com.srrecorder.app.ui.library.InfoDialog
import com.srrecorder.app.ui.library.RenameDialog
import com.srrecorder.app.ui.library.rememberDeleter
import com.srrecorder.app.ui.openOverlaySettings
import com.srrecorder.app.ui.plan
import com.srrecorder.app.ui.prefs
import com.srrecorder.app.ui.save
import com.srrecorder.app.ui.theme.RecRed
import kotlinx.coroutines.delay

/** Read permission for recordings made before a reinstall. */
fun readPerms(): Array<String> = if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_IMAGES)
else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)

/** The first tab: what is being recorded now, then all recordings, newest first. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VideosScreen(onOpen: (Item, Boolean) -> Unit, onSettings: () -> Unit) {
    val ctx = LocalContext.current
    val p = prefs()
    val s by Rec.state.collectAsState()
    val videos by Lib.videos.collectAsState()
    val loaded by Lib.loaded.collectAsState()
    var resumed by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumed++ }
    val canOverlay = remember(resumed) { Overlay.can(ctx) }
    var canRead by remember { mutableStateOf(readPerms().all { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) }
    val askRead = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r -> canRead = r.values.any { it }; Lib.refresh(ctx) }

    val picked = remember { mutableStateListOf<Uri>() }
    LaunchedEffect(videos) { picked.retainAll(videos.map { it.uri }.toSet()) }
    val choosing = picked.isNotEmpty()
    BackHandler(choosing) { picked.clear() }
    val delete = rememberDeleter { picked.clear() }
    var asking by remember { mutableStateOf<List<Item>?>(null) }
    var renaming by remember { mutableStateOf<Item?>(null) }
    var info by remember { mutableStateOf<Item?>(null) }
    // Find, order and keep favourites: the list itself stays as it was.
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var onlyFav by remember { mutableStateOf(false) }
    var sortMenu by remember { mutableStateOf(false) }
    val shown = remember(videos, p.libSort, query, onlyFav, p.favs) {
        videos.filter { (query.isBlank() || it.name.contains(query.trim(), ignoreCase = true)) && (!onlyFav || it.name in p.favs) }.let { l ->
            when (p.libSort) {
                1 -> l.sortedBy { it.date }
                2 -> l.sortedByDescending { it.size }
                3 -> l.sortedByDescending { it.duration }
                4 -> l.sortedBy { it.name.lowercase() }
                else -> l.sortedByDescending { it.date }
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        if (choosing) {
            TopBar(
                stringResource(R.string.chosen, picked.size),
                nav = { IconButton(onClick = { picked.clear() }) { Icon(Icons.Rounded.Close, stringResource(R.string.cancel)) } },
            ) {
                IconButton(onClick = { picked.clear(); picked.addAll(shown.map { it.uri }) }) { Icon(Icons.Rounded.SelectAll, stringResource(R.string.select_all)) }
                IconButton(onClick = { Actions.share(ctx, videos.filter { it.uri in picked }) }) { Icon(Icons.Rounded.Share, stringResource(R.string.share)) }
                IconButton(onClick = { asking = videos.filter { it.uri in picked } }) { Icon(Icons.Rounded.Delete, stringResource(R.string.delete)) }
            }
        } else Column(
            Modifier.fillMaxWidth().padding(bottom = 4.dp),
        ) {
            TopBar(stringResource(R.string.title_videos)) {
                if (videos.isNotEmpty()) {
                    IconButton(onClick = { searching = !searching; if (!searching) query = "" }) {
                        Icon(if (searching) Icons.Rounded.Close else Icons.Rounded.Search, stringResource(R.string.search))
                    }
                    Box {
                        IconButton(onClick = { sortMenu = true }) { Icon(Icons.AutoMirrored.Rounded.Sort, stringResource(R.string.sort)) }
                        DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                            listOf(R.string.sort_new, R.string.sort_old, R.string.sort_size, R.string.sort_long, R.string.sort_name).forEachIndexed { i, r ->
                                DropdownMenuItem(text = { Text(stringResource(r)) }, leadingIcon = { RadioButton(selected = p.libSort == i, onClick = null) },
                                    onClick = { sortMenu = false; save { it.copy(libSort = i) } })
                            }
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text(stringResource(R.string.only_favs)) }, leadingIcon = { Checkbox(checked = onlyFav, onCheckedChange = null) },
                                onClick = { onlyFav = !onlyFav; sortMenu = false })
                        }
                    }
                }
            }
            AnimatedVisibility(searching, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                OutlinedTextField(
                    query, { query = it }, singleLine = true, placeholder = { Text(stringResource(R.string.search_hint)) },
                    leadingIcon = { Icon(Icons.Rounded.Search, null) }, shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            AnimatedVisibility(s.busy && s.phase != Phase.SHOOTING, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                Live(s)
            }
            AnimatedVisibility(!s.busy, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                Strip(p, resumed, onSettings)
            }
        }

        LazyVerticalGrid(GridCells.Adaptive(380.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
            item(key = "state", span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.padding(horizontal = 12.dp).padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if ((p.bubbleShow > 0 || p.cam || p.quickBubble) && !canOverlay) Hint(stringResource(R.string.hint_overlay), stringResource(R.string.allow), { openOverlaySettings(ctx) })
                    if (s.audioNote != 0 && s.phase == Phase.IDLE) Hint(stringResource(when (s.audioNote) {
                        AudioCapture.NOTE_NO_INNER -> R.string.note_no_inner
                        AudioCapture.NOTE_NO_MIC -> R.string.note_no_mic
                        else -> R.string.note_no_audio_perm
                    }), stringResource(R.string.close), { Rec.set(null) { st -> st.copy(audioNote = 0) } })
                    s.error?.let { if (s.phase == Phase.IDLE) Hint(it, stringResource(R.string.close), { Rec.set(null) { st -> st.copy(error = null) } }) }
                    if (!canRead && Build.VERSION.SDK_INT >= 29 && loaded && videos.isEmpty()) Hint(stringResource(R.string.hint_read), stringResource(R.string.allow), { askRead.launch(readPerms()) })
                    Spacer(Modifier.height(4.dp))
                }
            }
            if (loaded && videos.isEmpty()) item(key = "empty", span = { GridItemSpan(maxLineSpan) }) { Empty(Icons.Outlined.VideoLibrary, stringResource(R.string.empty_videos), stringResource(R.string.empty_videos_hint)) }
            else if (loaded && shown.isEmpty()) item(key = "none", span = { GridItemSpan(maxLineSpan) }) { Empty(Icons.Outlined.SearchOff, stringResource(R.string.nothing_found), stringResource(if (onlyFav) R.string.nothing_found_fav else R.string.nothing_found_hint)) }
            items(shown, key = { it.uri.toString() }) { v ->
                val on = v.uri in picked
                VideoRow(
                    v, on, choosing,
                    onClick = { if (choosing) { if (on) picked.remove(v.uri) else picked.add(v.uri) } else onOpen(v, false) },
                    onLong = { if (on) picked.remove(v.uri) else picked.add(v.uri) },
                    onShare = { Actions.share(ctx, v) },
                    onTrim = { onOpen(v, true) },
                    onRename = { renaming = v },
                    onInfo = { info = v },
                    onDelete = { asking = listOf(v) },
                    modifier = Modifier.animateItem(),
                    fav = v.name in p.favs,
                    onFav = { save { it.copy(favs = if (v.name in it.favs) it.favs - v.name else it.favs + v.name) } },
                    note = if (v.name in p.recovered) stringResource(R.string.recovered_note) else null,
                )
            }
        }
    }
    asking?.let { list -> DeleteDialog(list.size, { asking = null }) { delete(list) } }
    renaming?.let { RenameDialog(it) { renaming = null } }
    info?.let { InfoDialog(it) { info = null } }
}

@Composable
fun Empty(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, sub: String) {
    Column(Modifier.fillMaxWidth().padding(top = 72.dp, start = 32.dp, end = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, Modifier.size(64.dp), tint = MaterialTheme.colorScheme.outline)
        Spacer(Modifier.height(14.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        Text(sub, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

/** Zenkai Hero Preflight card (viewfinder, bold FPS, storage bar) + 4 quick-toggle tiles. */
@Composable
private fun Strip(p: Prefs, resumed: Int, onSettings: () -> Unit) {
    val ctx = LocalContext.current
    val plan = remember(p, resumed) { plan(ctx, p) }
    val free = remember(resumed, Lib.videos.collectAsState().value.size) { Storage.free() }
    val total = remember(resumed) { Storage.total() }
    val freeRatio = if (total > 0L) (free.toFloat() / total.toFloat()).coerceIn(0.04f, 1f) else 0.5f
    val mb = String.format(java.util.Locale.US, "%.0f", plan.videoBps / 1e6).let { if (it == "0") "<1" else it }
    val left = if (plan.bytesPerSecond > 0) free / plan.bytesPerSecond else 0L
    val cardShape = RoundedCornerShape(com.srrecorder.app.ui.theme.ZenkaiTokens.CardRadius)
    val crimson = MaterialTheme.colorScheme.primary
    val accentBg = androidx.compose.ui.graphics.Brush.linearGradient(
        colors = listOf(
            MaterialTheme.colorScheme.surfaceContainerHigh,
            MaterialTheme.colorScheme.surfaceContainer,
            crimson.copy(alpha = 0.14f),
        )
    )
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Surface(
            onClick = onSettings,
            shape = cardShape,
            color = Color.Transparent,
            border = androidx.compose.foundation.BorderStroke(com.srrecorder.app.ui.theme.ZenkaiTokens.Hairline, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
            modifier = Modifier.fillMaxWidth().clip(cardShape).background(accentBg),
        ) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    com.srrecorder.app.ui.Viewfinder(plan.w, plan.h, 54.dp)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                "${plan.fps}",
                                style = MaterialTheme.typography.headlineLarge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, fontFeatureSettings = "tnum"),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "FPS",
                                style = MaterialTheme.typography.titleMedium,
                                color = crimson,
                                modifier = Modifier.padding(bottom = 4.dp),
                            )
                        }
                        Text(
                            "${plan.w}×${plan.h} · ${com.srrecorder.app.ui.codecName(plan.q.mime)} · ${stringResource(R.string.mbps_s, mb)}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    stringResource(R.string.free_for, fmtSize(ctx, free), fmtHours(ctx, left)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                Box(Modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant)) {
                    Box(Modifier.fillMaxWidth(freeRatio).height(5.dp).clip(CircleShape).background(crimson))
                }
            }
        }
        val innerOn = p.needsInner
        val micOn = p.needsMic
        val camOn = p.cam
        val islandOn = p.bubbleShow > 0
        fun toggleAudio(toggleInner: Boolean) {
            val nextInner = if (toggleInner) !innerOn else innerOn
            val nextMic = if (!toggleInner) !micOn else micOn
            val nextAudio = when {
                nextInner && nextMic -> Prefs.AUDIO_BOTH
                nextInner -> Prefs.AUDIO_INNER
                nextMic -> Prefs.AUDIO_MIC
                else -> Prefs.AUDIO_NONE
            }
            save { it.copy(audio = nextAudio) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuickTile(
                icon = if (innerOn) Icons.Rounded.VolumeUp else Icons.Rounded.VolumeOff,
                label = stringResource(R.string.qt_sound),
                active = innerOn,
                modifier = Modifier.weight(1f),
            ) { toggleAudio(toggleInner = true) }
            QuickTile(
                icon = if (micOn) Icons.Rounded.Mic else Icons.Rounded.MicOff,
                label = stringResource(R.string.qt_mic),
                active = micOn,
                modifier = Modifier.weight(1f),
            ) { toggleAudio(toggleInner = false) }
            QuickTile(
                icon = Icons.Outlined.Videocam,
                label = stringResource(R.string.qt_cam),
                active = camOn,
                modifier = Modifier.weight(1f),
            ) { save { it.copy(cam = !it.cam) } }
            QuickTile(
                icon = Icons.Rounded.RadioButtonChecked,
                label = stringResource(R.string.qt_island),
                active = islandOn,
                modifier = Modifier.weight(1f),
            ) { save { it.copy(bubbleShow = if (it.bubbleShow > 0) 0 else 2) } }
        }
    }
}

@Composable
private fun QuickTile(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val bg = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer
    val fg = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
    val border = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = bg,
        border = androidx.compose.foundation.BorderStroke(com.srrecorder.app.ui.theme.ZenkaiTokens.Hairline, border),
        modifier = modifier.height(66.dp),
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(icon, label, tint = fg, modifier = Modifier.size(22.dp))
            Spacer(Modifier.height(4.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The running recording: time, what really goes into the file, and its buttons. */
@Composable
private fun Live(s: RecState) {
    val ctx = LocalContext.current
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(s.phase) { while (true) { now = SystemClock.elapsedRealtime(); delay(500) } }
    val blink = rememberInfiniteTransition(label = "blink")
    val a by blink.animateFloat(1f, 0.25f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "a")
    val paused = s.phase == Phase.PAUSED
    val accentBorder = if (s.phase == Phase.RECORDING) RecRed.copy(alpha = 0.35f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
    val dotColor = when {
        paused -> MaterialTheme.colorScheme.outline
        s.finalizing || s.phase == Phase.RECOVERING || s.phase == Phase.STARTING -> MaterialTheme.colorScheme.primary
        else -> RecRed
    }
    Surface(
        shape = RoundedCornerShape(com.srrecorder.app.ui.theme.ZenkaiTokens.CardRadius),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = androidx.compose.foundation.BorderStroke(com.srrecorder.app.ui.theme.ZenkaiTokens.Hairline, accentBorder),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).alpha(if (s.phase == Phase.RECORDING) a else 1f).clip(CircleShape).background(dotColor))
                Spacer(Modifier.width(10.dp))
                val big = when (s.phase) {
                    Phase.RECORDING, Phase.PAUSED -> Rec.clock(s.elapsed(now))
                    Phase.COUNTDOWN -> s.countdown.toString()
                    Phase.STOPPING, Phase.FINALIZING -> stringResource(R.string.saving)
                    Phase.RECOVERING -> stringResource(R.string.recovered_title)
                    else -> "…"
                }
                Text(big, style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum"))
                Spacer(Modifier.width(10.dp))
                Text(stringResource(when (s.phase) {
                    Phase.PAUSED -> R.string.n_paused
                    Phase.COUNTDOWN -> R.string.starting_soon
                    Phase.STOPPING, Phase.FINALIZING -> R.string.saving_text
                    Phase.RECOVERING -> R.string.saving_text
                    Phase.STARTING -> R.string.n_preparing
                    else -> R.string.n_recording
                }), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            }
            if (s.recording && s.w > 0) {
                Spacer(Modifier.height(6.dp))
                val fps = if (s.fps >= 0 && !paused) stringResource(R.string.fps_real, s.fps, s.fpsChosen) else "${s.fpsChosen} FPS"
                val sound = when (s.sound) {
                    Prefs.AUDIO_MIC -> stringResource(R.string.audio_mic)
                    Prefs.AUDIO_INNER -> stringResource(R.string.audio_inner)
                    Prefs.AUDIO_BOTH -> stringResource(R.string.audio_both)
                    else -> stringResource(R.string.audio_none)
                }
                Text("${s.w}×${s.h} · $fps · ${s.codec} · $sound", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                // Fewer frames is normal for a still picture, so this is a note, not a warning.
                if (s.fps in 0 until s.fpsChosen * 2 / 3 && !paused) Text(stringResource(R.string.fps_low), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
                val warn = listOfNotNull(
                    if (s.micBusy) stringResource(R.string.mic_busy) else null,
                    if (s.hot) stringResource(R.string.hot) else null,
                    if (s.parts > 0) stringResource(R.string.parts, s.parts) else null,
                )
                warn.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 2.dp)) }
                Spacer(Modifier.height(10.dp))
                if (s.marks > 0) Text(stringResource(R.string.marks_n, s.marks), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
                Spacer(Modifier.height(2.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Ctl(if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, stringResource(if (paused) R.string.resume else R.string.pause)) {
                        CaptureService.send(ctx, if (paused) CaptureService.ACTION_RESUME else CaptureService.ACTION_PAUSE)
                    }
                    Ctl(Icons.Outlined.ScreenshotMonitor, stringResource(R.string.screenshot)) { CaptureService.send(ctx, CaptureService.ACTION_SHOT) }
                    Ctl(Icons.Outlined.Flag, stringResource(R.string.mark)) { CaptureService.send(ctx, CaptureService.ACTION_MARK) }
                    Ctl(Icons.Outlined.Brush, stringResource(R.string.draw), on = s.drawOn) { CaptureService.send(ctx, CaptureService.ACTION_DRAW) }
                    Ctl(Icons.Outlined.Videocam, stringResource(R.string.facecam), on = s.camOn) { CaptureService.send(ctx, CaptureService.ACTION_CAM) }
                    Spacer(Modifier.weight(1f))
                    FilledIconButton(onClick = { CaptureService.send(ctx, CaptureService.ACTION_STOP) }, colors = IconButtonDefaults.filledIconButtonColors(containerColor = RecRed, contentColor = Color.White), modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Rounded.Stop, stringResource(R.string.stop))
                    }
                }
            }
        }
    }
}

@Composable
private fun Ctl(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, on: Boolean = false, onClick: () -> Unit) {
    FilledTonalIconButton(
        onClick = onClick, modifier = Modifier.size(46.dp),
        colors = if (on) IconButtonDefaults.filledTonalIconButtonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)
        else IconButtonDefaults.filledTonalIconButtonColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
    ) { Icon(icon, desc) }
}

/** One recording as a row: picture, name, length, size and date, and a menu. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VideoRow(
    v: Item, on: Boolean, choosing: Boolean,
    onClick: () -> Unit, onLong: () -> Unit,
    onShare: (() -> Unit)?, onTrim: (() -> Unit)?, onRename: (() -> Unit)?, onInfo: (() -> Unit)?, onDelete: (() -> Unit)?,
    modifier: Modifier = Modifier,
    badge: String? = null,
    fav: Boolean = false,
    onFav: (() -> Unit)? = null,
    note: String? = null,
) {
    val ctx = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    Row(
        modifier.fillMaxWidth()
            .background(if (on) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f) else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLong)
            .padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(112.dp).height(68.dp).clip(RoundedCornerShape(14.dp))) {
            Thumb(v, Modifier.fillMaxSize())
            if (v.duration > 0) Text(
                fmtDur(v.duration), color = Color.White, style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp).background(Color(0x99000000), RoundedCornerShape(6.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
            )
            if (on) Box(Modifier.fillMaxSize().background(Color(0x66000000)), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.CheckCircle, null, tint = Color.White, modifier = Modifier.size(30.dp))
            }
            if (badge != null) Text(
                badge, color = Color.White, style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.align(Alignment.TopStart).padding(4.dp).background(MaterialTheme.colorScheme.primary, CircleShape).padding(horizontal = 7.dp, vertical = 1.dp),
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (fav) Icon(Icons.Rounded.Star, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp).padding(end = 2.dp))
                Text(v.name.substringBeforeLast('.'), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val dims = if (v.width > 0 && v.height > 0) " · ${v.width}×${v.height}" else ""
            Text(fmtSize(ctx, v.size) + dims, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            Text(fmtDate(ctx, v.date) + (note?.let { " · $it" } ?: ""), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        if (!choosing && (onShare != null || onDelete != null)) Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.more), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                onShare?.let { DropdownMenuItem(text = { Text(stringResource(R.string.share)) }, leadingIcon = { Icon(Icons.Outlined.Share, null) }, onClick = { menu = false; it() }) }
                onFav?.let { DropdownMenuItem(text = { Text(stringResource(if (fav) R.string.fav_off else R.string.fav_on)) }, leadingIcon = { Icon(if (fav) Icons.Rounded.Star else Icons.Outlined.StarOutline, null) }, onClick = { menu = false; it() }) }
                onTrim?.let { DropdownMenuItem(text = { Text(stringResource(R.string.trim)) }, leadingIcon = { Icon(Icons.Outlined.ContentCut, null) }, onClick = { menu = false; it() }) }
                onRename?.let { DropdownMenuItem(text = { Text(stringResource(R.string.rename)) }, leadingIcon = { Icon(Icons.Outlined.DriveFileRenameOutline, null) }, onClick = { menu = false; it() }) }
                onInfo?.let { DropdownMenuItem(text = { Text(stringResource(R.string.info)) }, leadingIcon = { Icon(Icons.Outlined.Info, null) }, onClick = { menu = false; it() }) }
                onDelete?.let { DropdownMenuItem(text = { Text(stringResource(R.string.delete)) }, leadingIcon = { Icon(Icons.Rounded.Delete, null) }, onClick = { menu = false; it() }) }
            }
        }
    }
}
