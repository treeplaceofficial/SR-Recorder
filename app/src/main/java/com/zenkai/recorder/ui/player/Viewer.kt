package com.zenkai.recorder.ui.player

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.zenkai.recorder.App
import com.zenkai.recorder.R
import com.zenkai.recorder.media.Item
import com.zenkai.recorder.media.Trimmer
import com.zenkai.recorder.ui.Lib
import com.zenkai.recorder.ui.fmtDur
import com.zenkai.recorder.ui.library.Actions
import com.zenkai.recorder.ui.library.RenameDialog
import com.zenkai.recorder.ui.library.InfoDialog
import com.zenkai.recorder.ui.library.DeleteDialog
import androidx.compose.material.icons.outlined.Info
import com.zenkai.recorder.ui.library.rememberDeleter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A recording with a player and trimming, or a screenshot that can be zoomed. */
@Composable
fun Viewer(item: Item, trim: Boolean = false, outside: Boolean = false, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val delete = rememberDeleter(onClose)
    var renaming by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    val bar: @Composable () -> Unit = {
        Row(
            Modifier.fillMaxWidth().background(Color(0x66000000)).statusBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back), tint = Color.White) }
            Text(item.name, color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (!outside) {
                IconButton(onClick = { Actions.openWith(ctx, item) }) { Icon(androidx.compose.material.icons.Icons.AutoMirrored.Rounded.OpenInNew, stringResource(R.string.open_with), tint = Color.White) }
                IconButton(onClick = { Actions.share(ctx, item) }) { Icon(Icons.Rounded.Share, stringResource(R.string.share), tint = Color.White) }
                IconButton(onClick = { info = true }) { Icon(Icons.Outlined.Info, stringResource(R.string.info), tint = Color.White) }
                IconButton(onClick = { renaming = true }) { Icon(Icons.Rounded.DriveFileRenameOutline, stringResource(R.string.rename), tint = Color.White) }
                IconButton(onClick = { asking = true }) { Icon(Icons.Rounded.Delete, stringResource(R.string.delete), tint = Color.White) }
            }
        }
    }
    Surface(color = Color.Black, modifier = Modifier.fillMaxSize()) {
        if (item.video) {
            // The picture stands below the bar, so nothing of the recording hides under it.
            Column(Modifier.fillMaxSize()) {
                bar()
                VideoPart(item, trim, Modifier.weight(1f))
            }
        } else {
            Box(Modifier.fillMaxSize()) {
                ImagePart(item)
                bar()
            }
        }
    }
    if (renaming) RenameDialog(item) { renaming = false }
    if (info) InfoDialog(item) { info = false }
    if (asking) DeleteDialog(1, { asking = false }) { delete(listOf(item)) }
}

@Composable
private fun ImagePart(item: Item) {
    val ctx = LocalContext.current
    if (item.name.endsWith(".gif", true) && android.os.Build.VERSION.SDK_INT >= 28) { GifPart(item); return }
    val bmp by produceState<Bitmap?>(null, item.uri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                // Large screenshots are shown at most twice the screen width.
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                ctx.contentResolver.openInputStream(item.uri)?.use { BitmapFactory.decodeStream(it, null, o) }
                var s = 1
                val max = ctx.resources.displayMetrics.widthPixels * 2
                while (o.outWidth / (s * 2) >= max) s *= 2
                ctx.contentResolver.openInputStream(item.uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s }) }
            }.getOrNull()
        }
    }
    var scale by remember { mutableFloatStateOf(1f) }
    var ox by remember { mutableFloatStateOf(0f) }
    var oy by remember { mutableFloatStateOf(0f) }
    Box(
        Modifier.fillMaxSize()
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scale = (scale * zoom).coerceIn(1f, 6f)
                    if (scale == 1f) { ox = 0f; oy = 0f } else { ox += pan.x; oy += pan.y }
                }
            }
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { if (scale > 1f) { scale = 1f; ox = 0f; oy = 0f } else scale = 2.5f }) },
        contentAlignment = Alignment.Center,
    ) {
        bmp?.let {
            Image(it.asImageBitmap(), null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = scale; scaleY = scale; translationX = ox; translationY = oy
            })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
@Composable
private fun VideoPart(item: Item, startTrim: Boolean, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val res = androidx.compose.ui.platform.LocalResources.current
    val scope = rememberCoroutineScope()
    val player = remember {
        ExoPlayer.Builder(ctx).build().apply {
            setMediaItem(MediaItem.fromUri(item.uri))
            prepare()
            playWhenReady = true
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    var duration by remember { mutableLongStateOf(item.duration) }
    var trimming by remember { mutableStateOf(startTrim) }
    var range by remember { mutableStateOf(0f..1f) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    // Moments marked while recording: jump to one, or cut a short clip around it.
    val marks = remember(item.name) { com.zenkai.recorder.core.Marks.get(ctx, item.name) }
    var picked by remember { mutableStateOf<Long?>(null) }
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY && player.duration > 0) duration = player.duration
            }
        }
        player.addListener(l)
        onDispose { player.removeListener(l) }
    }
    // While trimming, the player plays only the chosen piece.
    LaunchedEffect(trimming, range, duration) {
        if (!trimming || duration <= 0) return@LaunchedEffect
        while (true) {
            val end = (range.endInclusive * duration).toLong()
            val start = (range.start * duration).toLong()
            if (!dragging && (player.currentPosition >= end || player.currentPosition < start - 300)) player.seekTo(start)
            delay(120)
        }
    }

    Column(modifier.fillMaxSize()) {
        AndroidView(
            factory = { c -> PlayerView(c).apply { this.player = player; setShowNextButton(false); setShowPreviousButton(false); setBackgroundColor(android.graphics.Color.BLACK) } },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        )
        Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(topStart = com.zenkai.recorder.ui.theme.ZenkaiTokens.CardRadius, topEnd = com.zenkai.recorder.ui.theme.ZenkaiTokens.CardRadius), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.navigationBarsPadding().padding(horizontal = 20.dp, vertical = 14.dp)) {
                AnimatedVisibility(trimming, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                    Column {
                        Row {
                            Text(fmtDur((range.start * duration).toLong()), style = MaterialTheme.typography.labelLarge)
                            Spacer(Modifier.weight(1f))
                            Text(stringResource(R.string.piece, fmtDur(((range.endInclusive - range.start) * duration).toLong())), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.weight(1f))
                            Text(fmtDur((range.endInclusive * duration).toLong()), style = MaterialTheme.typography.labelLarge)
                        }
                        RangeSlider(
                            value = range,
                            onValueChange = { r ->
                                val moveEnd = r.endInclusive != range.endInclusive
                                range = r
                                dragging = true
                                if (duration > 0) player.seekTo(((if (moveEnd) r.endInclusive else r.start) * duration).toLong())
                            },
                            onValueChangeFinished = { dragging = false; if (duration > 0) player.seekTo((range.start * duration).toLong()) },
                            enabled = !busy,
                        )
                        if (busy) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
                        Text(stringResource(R.string.trim_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(stringResource(R.string.gif_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
                        Spacer(Modifier.height(10.dp))
                    }
                }
                if (!trimming && marks.isNotEmpty()) {
                    Text(stringResource(R.string.marks_title), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp, bottom = 10.dp)) {
                        items(marks.size) { k ->
                            val m = marks[k]
                            androidx.compose.material3.FilterChip(
                                selected = picked == m,
                                onClick = { picked = m; player.seekTo(m.coerceAtLeast(0)); player.play() },
                                label = { Text(fmtDur(m)) },
                                leadingIcon = { Icon(Icons.Outlined.Flag, null, Modifier.size(16.dp)) },
                            )
                        }
                    }
                }
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (!trimming) {
                        OutlinedButton(onClick = { trimming = true; range = 0f..1f }, enabled = !busy && duration > 0) {
                            Icon(Icons.Rounded.ContentCut, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.trim))
                        }
                        OutlinedButton(
                            enabled = !busy && duration > 0,
                            onClick = {
                                busy = true
                                player.pause()
                                val pos = player.currentPosition
                                scope.launch {
                                    val r = withContext(Dispatchers.IO) {
                                        runCatching { com.zenkai.recorder.media.FrameGrab.save(ctx, App.app.settings.now(), item, pos) }
                                    }
                                    busy = false
                                    if (r.isSuccess) {
                                        Toast.makeText(ctx, R.string.grab_saved, Toast.LENGTH_SHORT).show()
                                        Lib.refresh(ctx)
                                    } else {
                                        Toast.makeText(ctx, res.getString(R.string.err_grab, r.exceptionOrNull()?.message ?: ""), Toast.LENGTH_LONG).show()
                                    }
                                }
                            },
                        ) {
                            Icon(androidx.compose.material.icons.Icons.Outlined.PhotoCamera, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.grab_frame))
                        }
                        OutlinedButton(
                            enabled = !busy && duration > 0,
                            onClick = {
                                busy = true; progress = 0f
                                player.pause()
                                scope.launch {
                                    val r = withContext(Dispatchers.IO) {
                                        runCatching { com.zenkai.recorder.media.AudioExtractor.extract(ctx, App.app.settings.now(), item) { progress = it } }
                                    }
                                    busy = false
                                    if (r.isSuccess) {
                                        Toast.makeText(ctx, R.string.audio_saved, Toast.LENGTH_SHORT).show()
                                    } else {
                                        val err = r.exceptionOrNull()
                                        val msg = if (err is com.zenkai.recorder.media.AudioExtractor.NoAudio) res.getString(R.string.audio_none_in_video)
                                        else res.getString(R.string.err_audio_extract, err?.message ?: "")
                                        Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                                    }
                                }
                            },
                        ) {
                            Icon(androidx.compose.material.icons.Icons.Outlined.GraphicEq, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.extract_audio))
                        }
                        picked?.let { m ->
                            // A clip from 10 s before the mark to 5 s after it; the borders can still be moved.
                            FilledTonalButton(onClick = {
                                if (duration > 0) {
                                    val a = ((m - 10_000).coerceAtLeast(0).toFloat() / duration).coerceIn(0f, 1f)
                                    val b = ((m + 5_000).coerceAtMost(duration).toFloat() / duration).coerceIn(0f, 1f)
                                    trimming = true; range = a..maxOf(b, (a + 0.01f).coerceAtMost(1f))
                                    player.seekTo((a * duration).toLong())
                                }
                            }, enabled = !busy && duration > 0) {
                                Icon(Icons.Outlined.Flag, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.mark_clip))
                            }
                        }
                    } else {
                        OutlinedButton(onClick = { trimming = false }, enabled = !busy) { Text(stringResource(R.string.cancel)) }
                        Button(
                            enabled = !busy && duration > 0 && range.endInclusive - range.start > 0.002f,
                            onClick = {
                                busy = true; progress = 0f
                                player.pause()
                                val from = (range.start * duration).toLong()
                                val to = (range.endInclusive * duration).toLong()
                                scope.launch {
                                    val r = withContext(Dispatchers.IO) {
                                        runCatching { Trimmer.cut(ctx, App.app.settings.now(), item, from, to) { progress = it } }
                                    }
                                    busy = false
                                    if (r.isSuccess) {
                                        trimming = false
                                        Toast.makeText(ctx, R.string.trim_saved, Toast.LENGTH_SHORT).show()
                                        Lib.refresh(ctx)
                                    } else Toast.makeText(ctx, res.getString(R.string.err_trim, r.exceptionOrNull()?.message ?: ""), Toast.LENGTH_LONG).show()
                                }
                            },
                        ) { Text(stringResource(R.string.save_piece)) }
                        // The same piece as an animated GIF (up to 15 s): made on the phone, no watermark.
                        val gifOk = duration > 0 && ((range.endInclusive - range.start) * duration).toLong() in 300..com.zenkai.recorder.media.Gif.MAX_MS
                        OutlinedButton(
                            enabled = !busy && gifOk,
                            onClick = {
                                busy = true; progress = 0f
                                player.pause()
                                val from = (range.start * duration).toLong()
                                val to = (range.endInclusive * duration).toLong()
                                scope.launch {
                                    val r = withContext(Dispatchers.IO) {
                                        runCatching { com.zenkai.recorder.media.Gif.make(ctx, App.app.settings.now(), item, from, to) { progress = it } }
                                    }
                                    busy = false
                                    if (r.isSuccess) {
                                        Toast.makeText(ctx, R.string.gif_saved, Toast.LENGTH_SHORT).show()
                                        Lib.refresh(ctx)
                                    } else Toast.makeText(ctx, res.getString(R.string.err_gif, r.exceptionOrNull()?.message ?: ""), Toast.LENGTH_LONG).show()
                                }
                            },
                        ) { Text("GIF") }
                    }
                }
            }
        }
    }
}

/** An animated GIF made from a recording, played in a loop (Android 9 and newer). */
@androidx.annotation.RequiresApi(28)
@Composable
private fun GifPart(item: Item) {
    val ctx = LocalContext.current
    val drawable by produceState<android.graphics.drawable.Drawable?>(null, item.uri) {
        value = withContext(Dispatchers.IO) {
            runCatching { android.graphics.ImageDecoder.decodeDrawable(android.graphics.ImageDecoder.createSource(ctx.contentResolver, item.uri)) }.getOrNull()
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        drawable?.let { d ->
            androidx.compose.ui.viewinterop.AndroidView(
                factory = { c -> android.widget.ImageView(c).apply { scaleType = android.widget.ImageView.ScaleType.FIT_CENTER } },
                update = { v -> v.setImageDrawable(d); (d as? android.graphics.drawable.AnimatedImageDrawable)?.start() },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
