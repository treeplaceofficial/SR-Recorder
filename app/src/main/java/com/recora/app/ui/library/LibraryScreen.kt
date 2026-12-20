package com.recora.app.ui.library

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.recora.app.R
import com.recora.app.media.Item
import com.recora.app.media.Storage
import com.recora.app.media.Thumbs
import com.recora.app.ui.Hint
import com.recora.app.ui.Lib
import com.recora.app.ui.Thumb
import com.recora.app.ui.fmtDate
import com.recora.app.ui.fmtDur
import com.recora.app.ui.fmtSize

/** Share, delete with the system's question when Android asks for it, rename. */
object Actions {
    fun share(ctx: Context, item: Item) {
        val uri = Storage.shareable(ctx, item)
        val send = Intent(Intent.ACTION_SEND).setType(if (item.video) "video/mp4" else "image/*")
            .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { ctx.startActivity(Intent.createChooser(send, ctx.getString(R.string.share)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}

@Composable
fun rememberDeleter(onDone: () -> Unit): (Item) -> Unit {
    val ctx = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) { Toast.makeText(ctx, R.string.deleted, Toast.LENGTH_SHORT).show(); Lib.refresh(ctx); onDone() }
    }
    return { item ->
        runCatching { Storage.delete(ctx, listOf(item)) }.onSuccess { sender ->
            if (sender != null) ask.launch(IntentSenderRequest.Builder(sender).build())
            else { Thumbs.forget(item); Toast.makeText(ctx, R.string.deleted, Toast.LENGTH_SHORT).show(); Lib.refresh(ctx); onDone() }
        }.onFailure { Toast.makeText(ctx, R.string.err_delete, Toast.LENGTH_SHORT).show() }
    }
}

@Composable
fun RenameDialog(item: Item, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var name by remember { mutableStateOf(item.name.substringBeforeLast('.')) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.rename)) },
        text = { OutlinedTextField(name, { name = it }, singleLine = true, modifier = Modifier.fillMaxWidth()) },
        confirmButton = {
            TextButton(onClick = {
                if (Storage.rename(ctx, item, name)) Lib.refresh(ctx) else Toast.makeText(ctx, R.string.err_rename, Toast.LENGTH_SHORT).show()
                onDismiss()
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LibraryScreen(onOpen: (Item) -> Unit) {
    val ctx = LocalContext.current
    var tab by rememberSaveable { mutableStateOf(0) }
    val videos by Lib.videos.collectAsState()
    val shots by Lib.shots.collectAsState()
    val loaded by Lib.loaded.collectAsState()
    val list = if (tab == 0) videos else shots
    var menu by remember { mutableStateOf<Item?>(null) }
    var renaming by remember { mutableStateOf<Item?>(null) }
    val delete = rememberDeleter {}
    val readPerm = if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_IMAGES)
    else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    var canRead by remember { mutableStateOf(readPerm.all { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) }
    val askRead = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        canRead = r.values.any { it }
        Lib.refresh(ctx)
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(150.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                Text(stringResource(R.string.tab_library), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(start = 8.dp, top = 18.dp, bottom = 12.dp))
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(tab == 0, { tab = 0 }, SegmentedButtonDefaults.itemShape(0, 2), icon = { Icon(Icons.Rounded.VideoLibrary, null, Modifier.size(18.dp)) }) {
                        Text(stringResource(R.string.videos) + if (videos.isNotEmpty()) " · ${videos.size}" else "")
                    }
                    SegmentedButton(tab == 1, { tab = 1 }, SegmentedButtonDefaults.itemShape(1, 2), icon = { Icon(Icons.Rounded.Image, null, Modifier.size(18.dp)) }) {
                        Text(stringResource(R.string.screenshots) + if (shots.isNotEmpty()) " · ${shots.size}" else "")
                    }
                }
                if (!canRead && Build.VERSION.SDK_INT >= 29) {
                    Spacer(Modifier.height(10.dp))
                    Hint(stringResource(R.string.hint_read), stringResource(R.string.allow), { askRead.launch(readPerm) })
                }
                Spacer(Modifier.height(4.dp))
            }
        }
        if (loaded && list.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.fillMaxWidth().padding(top = 80.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(if (tab == 0) Icons.Rounded.VideoLibrary else Icons.Rounded.Image, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.outline)
                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(if (tab == 0) R.string.empty_videos else R.string.empty_shots), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        items(list, key = { it.uri.toString() }) { item ->
            Box {
                Column(Modifier.clip(RoundedCornerShape(20.dp)).combinedClickable(onClick = { onOpen(item) }, onLongClick = { menu = item })) {
                    Box {
                        Thumb(item, Modifier.fillMaxWidth().aspectRatio(if (item.video) 0.75f else 0.75f).clip(RoundedCornerShape(20.dp)))
                        if (item.video && item.duration > 0) Text(
                            fmtDur(item.duration), color = Color.White, style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).background(Color(0x99000000), RoundedCornerShape(8.dp)).padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Text(item.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 6.dp, end = 6.dp, top = 6.dp))
                    Text("${fmtDate(ctx, item.date)} · ${fmtSize(ctx, item.size)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, modifier = Modifier.padding(horizontal = 6.dp))
                }
                DropdownMenu(expanded = menu == item, onDismissRequest = { menu = null }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.share)) }, leadingIcon = { Icon(Icons.Rounded.Share, null) }, onClick = { menu = null; Actions.share(ctx, item) })
                    if (item.video) DropdownMenuItem(text = { Text(stringResource(R.string.trim)) }, leadingIcon = { Icon(Icons.Rounded.ContentCut, null) }, onClick = { menu = null; onOpen(item) })
                    DropdownMenuItem(text = { Text(stringResource(R.string.rename)) }, leadingIcon = { Icon(Icons.Rounded.DriveFileRenameOutline, null) }, onClick = { menu = null; renaming = item })
                    DropdownMenuItem(text = { Text(stringResource(R.string.delete)) }, leadingIcon = { Icon(Icons.Rounded.Delete, null) }, onClick = { menu = null; delete(item) })
                }
            }
        }
    }
    renaming?.let { RenameDialog(it) { renaming = null } }
}
