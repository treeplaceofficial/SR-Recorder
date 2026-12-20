package com.srrecorder.app.ui.library

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.srrecorder.app.R
import com.srrecorder.app.media.Item
import com.srrecorder.app.media.Storage
import com.srrecorder.app.media.Thumbs
import com.srrecorder.app.ui.Lib
import com.srrecorder.app.ui.fmtDate
import com.srrecorder.app.ui.fmtDur
import com.srrecorder.app.ui.fmtSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/** Share, delete with the system's question when Android asks for it, rename. */
object Actions {
    fun share(ctx: Context, item: Item) = share(ctx, listOf(item))

    fun share(ctx: Context, items: List<Item>) {
        if (items.isEmpty()) return
        val uris = ArrayList(items.map { Storage.shareable(ctx, it) })
        val type = when {
            items.all { it.video } -> "video/*"
            items.none { it.video } -> "image/*"
            else -> "*/*"
        }
        val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uris[0])
        else Intent(Intent.ACTION_SEND_MULTIPLE).setType(type).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { ctx.startActivity(Intent.createChooser(send, ctx.getString(R.string.share)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}

@Composable
fun rememberDeleter(onDone: () -> Unit): (List<Item>) -> Unit {
    val ctx = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) { Toast.makeText(ctx, R.string.deleted, Toast.LENGTH_SHORT).show(); Lib.refresh(ctx); onDone() }
    }
    return { items ->
        runCatching { Storage.delete(ctx, items) }.onSuccess { sender ->
            if (sender != null) ask.launch(IntentSenderRequest.Builder(sender).build())
            else { items.forEach { Thumbs.forget(it) }; Toast.makeText(ctx, R.string.deleted, Toast.LENGTH_SHORT).show(); Lib.refresh(ctx); onDone() }
        }.onFailure { Toast.makeText(ctx, R.string.err_delete, Toast.LENGTH_SHORT).show() }
    }
}

/** Asks before deleting, as the original does. */
@Composable
fun DeleteDialog(count: Int, onDismiss: () -> Unit, onYes: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.delete)) },
        text = { Text(stringResource(R.string.delete_ask, count)) },
        confirmButton = { TextButton(onClick = { onDismiss(); onYes() }) { Text(stringResource(R.string.delete)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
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

/** What a file really holds: size, frames, codecs, sound tracks. Read from the file itself. */
private data class Facts(val rows: List<Pair<Int, String>>)

private fun facts(ctx: Context, item: Item): Facts {
    val rows = ArrayList<Pair<Int, String>>()
    rows += R.string.i_name to item.name
    rows += R.string.i_size to fmtSize(ctx, item.size)
    rows += R.string.i_date to fmtDate(ctx, item.date)
    if (!item.video) {
        if (item.width > 0) rows += R.string.i_resolution to "${item.width}×${item.height}"
        return Facts(rows)
    }
    val r = MediaMetadataRetriever()
    try {
        r.setDataSource(ctx, item.uri)
        val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: item.duration
        val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: item.width
        val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: item.height
        val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        rows += R.string.i_duration to fmtDur(dur)
        rows += R.string.i_resolution to if (rot == 90 || rot == 270) "${h}×${w}" else "${w}×${h}"
        if (Build.VERSION.SDK_INT >= 28 && dur > 0) {
            val frames = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toLongOrNull()
            if (frames != null && frames > 0) rows += R.string.i_fps to ctx.getString(R.string.i_fps_value, String.format(Locale.US, "%.1f", frames * 1000.0 / dur), frames)
        }
        if (dur > 0 && item.size > 0) {
            val kbps = item.size * 8.0 / dur
            rows += R.string.i_bitrate to if (kbps < 1000) ctx.getString(R.string.kbps, kbps.toInt()) else ctx.getString(R.string.mbps_f, String.format(Locale.US, "%.1f", kbps / 1000.0))
        }
    } catch (_: Exception) {
    } finally { runCatching { r.release() } }
    val ex = MediaExtractor()
    try {
        ex.setDataSource(ctx, item.uri, null)
        val sounds = ArrayList<String>()
        for (i in 0 until ex.trackCount) {
            val f = ex.getTrackFormat(i)
            val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
            when {
                mime.startsWith("video/") -> rows += R.string.i_codec to when (mime) {
                    MediaFormat.MIMETYPE_VIDEO_AVC -> "H.264"
                    MediaFormat.MIMETYPE_VIDEO_HEVC -> "H.265"
                    else -> mime.removePrefix("video/")
                }
                mime.startsWith("audio/") -> {
                    val rate = runCatching { f.getInteger(MediaFormat.KEY_SAMPLE_RATE) }.getOrDefault(0)
                    val ch = runCatching { f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }.getOrDefault(0)
                    val name = if (mime == MediaFormat.MIMETYPE_AUDIO_AAC) "AAC" else mime.removePrefix("audio/")
                    sounds += "$name · ${rate} Hz · " + ctx.getString(if (ch >= 2) R.string.stereo_short else R.string.mono_short)
                }
            }
        }
        rows += R.string.i_sound to when (sounds.size) {
            0 -> ctx.getString(R.string.i_no_sound)
            1 -> sounds[0]
            else -> ctx.getString(R.string.i_tracks, sounds.size) + "\n" + sounds.joinToString("\n")
        }
    } catch (_: Exception) {
    } finally { runCatching { ex.release() } }
    return Facts(rows)
}

@Composable
fun InfoDialog(item: Item, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val f by produceState<Facts?>(null, item.uri) { value = withContext(Dispatchers.IO) { facts(ctx, item) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.info)) },
        text = {
            Column {
                (f?.rows ?: emptyList()).forEach { (k, v) ->
                    Row(Modifier.padding(vertical = 4.dp)) {
                        Text(stringResource(k), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(110.dp))
                        Text(v, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (f == null) Text("…")
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}
