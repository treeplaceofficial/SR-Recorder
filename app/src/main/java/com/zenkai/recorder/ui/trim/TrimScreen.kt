package com.zenkai.recorder.ui.trim

import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.CallMerge
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.zenkai.recorder.App
import com.zenkai.recorder.R
import com.zenkai.recorder.media.Item
import com.zenkai.recorder.media.Merger
import com.zenkai.recorder.ui.Header
import com.zenkai.recorder.ui.Lib
import com.zenkai.recorder.ui.TopBar
import com.zenkai.recorder.ui.videos.Empty
import com.zenkai.recorder.ui.videos.VideoRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A video from elsewhere on the phone, opened only for trimming. */
private fun outside(ctx: android.content.Context, uri: Uri): Item {
    val name = runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull() ?: "video.mp4"
    val r = MediaMetadataRetriever()
    val dur = runCatching { r.setDataSource(ctx, uri); r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() }.getOrNull() ?: 0L
    runCatching { r.release() }
    return Item(uri, name, true, 0, System.currentTimeMillis(), dur, 0, 0, Item.Where.STORE)
}

/** The original's trimming tab, plus joining parts of one recording. */
@Composable
fun TrimScreen(onTrim: (Item, Boolean) -> Unit, onBack: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    val res = androidx.compose.ui.platform.LocalResources.current
    val scope = rememberCoroutineScope()
    val videos by Lib.videos.collectAsState()
    val loaded by Lib.loaded.collectAsState()
    var joining by remember { mutableStateOf(false) }
    val order = remember { mutableStateListOf<Uri>() }
    var progress by remember { mutableStateOf<Float?>(null) }
    var prog by remember { mutableFloatStateOf(0f) }
    BackHandler(joining) { joining = false; order.clear() }
    androidx.compose.runtime.DisposableEffect(joining) {
        com.zenkai.recorder.ui.Chrome.fab.value = !joining
        onDispose { com.zenkai.recorder.ui.Chrome.fab.value = true }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val item = withContext(Dispatchers.IO) { outside(ctx, uri) }
            onTrim(item, true)
        }
    }

    Column(Modifier.fillMaxSize()) {
        if (joining) TopBar(stringResource(R.string.join_pick, order.size), nav = { IconButton(onClick = { joining = false; order.clear() }) { Icon(Icons.Rounded.Close, stringResource(R.string.cancel)) } })
        else TopBar(
            stringResource(R.string.video_trimmer),
            nav = onBack?.let { back ->
                { IconButton(onClick = back) { Icon(androidx.compose.material.icons.Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back)) } }
            },
        )

        LazyVerticalGrid(GridCells.Adaptive(380.dp), Modifier.weight(1f), contentPadding = PaddingValues(bottom = if (joining) 16.dp else 32.dp)) {
            item(key = "top", span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                        if (!joining) {
                            val btnShape = RoundedCornerShape(com.zenkai.recorder.ui.theme.ZenkaiTokens.CardRadius)
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) }, modifier = Modifier.fillMaxWidth().height(50.dp), shape = btnShape) {
                                    Icon(Icons.Outlined.ContentCut, null); Spacer(Modifier.width(10.dp)); Text(stringResource(R.string.add_video))
                                }
                                FilledTonalButton(onClick = { joining = true; order.clear() }, enabled = videos.size >= 2, modifier = Modifier.fillMaxWidth().height(50.dp), shape = btnShape) {
                                    Icon(Icons.Outlined.CallMerge, null); Spacer(Modifier.width(10.dp)); Text(stringResource(R.string.join_long))
                                }
                            }
                            Text(stringResource(R.string.trim_tab_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp))
                        } else {
                            Text(stringResource(R.string.join_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Header(stringResource(R.string.my_recordings))
                }
            }
            if (loaded && videos.isEmpty()) item(key = "empty", span = { GridItemSpan(maxLineSpan) }) { Empty(Icons.Outlined.VideoLibrary, stringResource(R.string.empty_trim_title), stringResource(R.string.empty_trim_hint)) }
            items(videos, key = { it.uri.toString() }) { v ->
                val n = order.indexOf(v.uri)
                VideoRow(
                    v, n >= 0, joining,
                    onClick = {
                        if (joining) { if (n >= 0) order.remove(v.uri) else order.add(v.uri) } else onTrim(v, false)
                    },
                    onLong = { if (!joining) { joining = true; order.clear() }; if (v.uri !in order) order.add(v.uri) },
                    onShare = null, onTrim = null, onRename = null, onInfo = null, onDelete = null,
                    badge = if (n >= 0) (n + 1).toString() else null,
                )
            }
        }
        if (joining) Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.navigationBarsPadding().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { joining = false; order.clear() }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.cancel)) }
                Button(
                    enabled = order.size >= 2 && progress == null,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val items = order.mapNotNull { u -> videos.firstOrNull { it.uri == u } }
                        progress = 0f; prog = 0f
                        scope.launch {
                            val r = withContext(Dispatchers.IO) { runCatching { Merger.merge(ctx, App.app.settings.now(), items) { prog = it } } }
                            progress = null
                            if (r.isSuccess) {
                                Toast.makeText(ctx, R.string.joined, Toast.LENGTH_SHORT).show()
                                joining = false; order.clear(); Lib.refresh(ctx)
                            } else {
                                val e = r.exceptionOrNull()
                                Toast.makeText(ctx, if (e is Merger.Mismatch) res.getString(R.string.join_mismatch) else res.getString(R.string.err_join, e?.message ?: ""), Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                ) { Text(stringResource(R.string.join_go, order.size)) }
            }
        }
    }
    if (progress != null) AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.joining)) },
        text = { LinearProgressIndicator(progress = { prog }, modifier = Modifier.fillMaxWidth()) },
        confirmButton = {},
    )
}
