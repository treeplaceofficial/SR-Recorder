package com.zenkai.recorder.ui.library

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
import androidx.compose.foundation.verticalScroll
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
import com.zenkai.recorder.R
import com.zenkai.recorder.media.Item
import com.zenkai.recorder.media.Storage
import com.zenkai.recorder.media.Thumbs
import com.zenkai.recorder.ui.Lib
import com.zenkai.recorder.ui.fmtDate
import com.zenkai.recorder.ui.fmtDur
import com.zenkai.recorder.ui.fmtSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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
            items.all { it.name.endsWith(".gif", true) } -> "image/gif"
            items.none { it.video } -> "image/*"
            else -> "*/*"
        }
        val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uris[0])
        else Intent(Intent.ACTION_SEND_MULTIPLE).setType(type).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { ctx.startActivity(Intent.createChooser(send, ctx.getString(R.string.share)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /** Opens a recording or screenshot in an external player, gallery, or video editor. */
    fun openWith(ctx: Context, item: Item) {
        val uri = Storage.shareable(ctx, item)
        val type = when {
            item.video -> "video/*"
            item.name.endsWith(".gif", true) -> "image/gif"
            else -> "image/*"
        }
        val view = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, type)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { ctx.startActivity(Intent.createChooser(view, ctx.getString(R.string.open_with)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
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

private fun num(v: Double, digits: Int = 1): String = String.format(Locale.getDefault(), "%.${digits}f", v)

private fun rate(ctx: Context, bps: Double): String =
    if (bps < 1_000_000) ctx.getString(R.string.kbps, (bps / 1000).toInt()) else ctx.getString(R.string.mbps_f, num(bps / 1_000_000))

/** "9:20" for 1200×2670, or the plain ratio when it is no common one. */
private fun aspect(w: Int, h: Int): String {
    if (w <= 0 || h <= 0) return ""
    val big = maxOf(w, h).toDouble() / minOf(w, h)
    val known = listOf(1 to 1, 5 to 4, 4 to 3, 3 to 2, 16 to 10, 16 to 9, 2 to 1, 18 to 9, 19 to 9, 19.5 to 9, 20 to 9, 21 to 9, 22 to 9)
    val hit = known.minByOrNull { (a, c) -> kotlin.math.abs(a.toDouble() / c.toDouble() - big) }!!
    val r = hit.first.toDouble() / hit.second.toDouble()
    val name = if (kotlin.math.abs(r - big) / big < 0.015) {
        val a = hit.first.toString().removeSuffix(".0"); val c = hit.second.toString()
        if (w < h) "$c:$a" else "$a:$c"
    } else if (w < h) "1:${num(big, 2)}" else "${num(big, 2)}:1"
    return name
}

private fun folder(ctx: Context, item: Item): String? {
    if (item.where != Item.Where.STORE || Build.VERSION.SDK_INT < 29) return null
    return runCatching {
        ctx.contentResolver.query(item.uri, arrayOf(android.provider.MediaStore.MediaColumns.RELATIVE_PATH), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0)?.trimEnd('/') else null
        }
    }.getOrNull()
}

/** What one track holds: its frame times, their bytes and key frames; and where it really ends. */
private class Scan(val times: LongArray, val bytes: Long, val keys: Long, val first: Long, val last: Long, val end: Long, val partial: Boolean)

private fun scan(ex: MediaExtractor, track: Int, budgetMs: Long): Scan {
    var times = LongArray(4096)
    var n = 0
    var bytes = 0L
    var keys = 0L
    var partial = false
    ex.selectTrack(track)
    ex.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
    val began = android.os.SystemClock.elapsedRealtime()
    val buf = if (Build.VERSION.SDK_INT < 28) java.nio.ByteBuffer.allocate(8 shl 20) else null
    while (true) {
        val t = ex.sampleTime
        if (t < 0) break
        val size = if (Build.VERSION.SDK_INT >= 28) ex.sampleSize else ex.readSampleData(buf!!, 0).toLong()
        if (size > 0) bytes += size
        if (n == times.size) times = times.copyOf(n * 2)
        times[n++] = t
        if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) keys++
        if (!ex.advance()) break
        // A long recording at a high bitrate is not read to its end: what was read stands for the rest.
        if (android.os.SystemClock.elapsedRealtime() - began > budgetMs) { partial = true; break }
    }
    times = times.copyOf(n)
    val last = times.maxOrNull() ?: -1
    var end = last
    if (partial) {
        // The length is exact all the same: jump to the last whole picture and go on to the end from there.
        ex.seekTo(Long.MAX_VALUE / 2, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        while (ex.sampleTime >= 0) { end = maxOf(end, ex.sampleTime); if (!ex.advance()) break }
    }
    ex.unselectTrack(track)
    return Scan(times, bytes, keys, times.minOrNull() ?: -1, last, end, partial)
}

/** The length of a track as the file itself gives it. */
private fun length(f: MediaFormat): Long? = runCatching { f.getLong(MediaFormat.KEY_DURATION) }.getOrNull()?.takeIf { it > 0 }

private fun videoCodec(mime: String, f: MediaFormat): String {
    val name = when (mime) {
        MediaFormat.MIMETYPE_VIDEO_AVC -> "H.264"
        MediaFormat.MIMETYPE_VIDEO_HEVC -> "H.265"
        MediaFormat.MIMETYPE_VIDEO_AV1 -> "AV1"
        MediaFormat.MIMETYPE_VIDEO_VP9 -> "VP9"
        else -> mime.removePrefix("video/").uppercase()
    }
    val profile = runCatching { f.getInteger(MediaFormat.KEY_PROFILE) }.getOrNull()
    val pName = when {
        profile == null -> null
        mime == MediaFormat.MIMETYPE_VIDEO_AVC -> mapOf(1 to "Baseline", 2 to "Main", 4 to "Extended", 8 to "High", 16 to "High 10", 65536 to "Constrained Baseline", 524288 to "Constrained High")[profile]
        mime == MediaFormat.MIMETYPE_VIDEO_HEVC -> mapOf(1 to "Main", 2 to "Main 10", 4 to "Main Still", 4096 to "Main 10 HDR10", 8192 to "Main 10 HDR10+")[profile]
        else -> null
    }
    return if (pName != null) "$name · $pName" else name
}

/** The colour marks the file carries, so that every player shows the same colours. */
private fun colors(ctx: Context, f: MediaFormat): String? {
    fun g(k: String) = runCatching { f.getInteger(k) }.getOrNull()
    val std = when (g(MediaFormat.KEY_COLOR_STANDARD)) {
        MediaFormat.COLOR_STANDARD_BT709 -> "BT.709"
        MediaFormat.COLOR_STANDARD_BT601_PAL, MediaFormat.COLOR_STANDARD_BT601_NTSC -> "BT.601"
        MediaFormat.COLOR_STANDARD_BT2020 -> "BT.2020"
        else -> return null
    }
    val range = when (g(MediaFormat.KEY_COLOR_RANGE)) { MediaFormat.COLOR_RANGE_LIMITED -> ctx.getString(R.string.range_limited); MediaFormat.COLOR_RANGE_FULL -> ctx.getString(R.string.range_full); else -> null }
    val tr = when (g(MediaFormat.KEY_COLOR_TRANSFER)) { MediaFormat.COLOR_TRANSFER_SDR_VIDEO -> "SDR"; MediaFormat.COLOR_TRANSFER_HLG -> "HLG"; MediaFormat.COLOR_TRANSFER_ST2084 -> "HDR10"; else -> null }
    return listOfNotNull(std, range, tr).joinToString(" · ")
}

private fun audioCodec(mime: String, f: MediaFormat): String {
    if (mime != MediaFormat.MIMETYPE_AUDIO_AAC) return mime.removePrefix("audio/").uppercase()
    // The kind of AAC is in the first bits of its setup data.
    val aot = runCatching { f.getByteBuffer("csd-0")?.let { (it.get(0).toInt() and 0xFF) shr 3 } }.getOrNull()
        ?: runCatching { f.getInteger(MediaFormat.KEY_AAC_PROFILE) }.getOrNull()
    return when (aot) {
        2 -> "AAC-LC"
        5 -> "HE-AAC"
        29 -> "HE-AAC v2"
        else -> "AAC"
    }
}

/** A crash-safe recording (fragmented MP4) has an "mvex" box in its header. */
private fun fragmented(ctx: Context, item: Item): Boolean = runCatching {
    ctx.contentResolver.openInputStream(item.uri)?.use { ins ->
        val head = ByteArray(256 * 1024)
        var n = 0
        while (n < head.size) { val r = ins.read(head, n, head.size - n); if (r <= 0) break; n += r }
        String(head, 0, n, Charsets.ISO_8859_1).contains("mvex")
    } ?: false
}.getOrDefault(false)

private fun facts(ctx: Context, item: Item): Facts {
    val rows = ArrayList<Pair<Int, String>>()
    rows += R.string.i_name to item.name
    rows += R.string.i_size to fmtSize(ctx, item.size)
    rows += R.string.i_date to fmtDate(ctx, item.date)
    if (!item.video) {
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { ctx.contentResolver.openInputStream(item.uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, o) } }
        val w = if (o.outWidth > 0) o.outWidth else item.width
        val h = if (o.outHeight > 0) o.outHeight else item.height
        if (w > 0 && h > 0) rows += R.string.i_resolution to "$w×$h · ${aspect(w, h)} · " + ctx.getString(R.string.megapixels, num(w * h / 1e6))
        o.outMimeType?.let { m ->
            rows += R.string.i_format to when (m) { "image/png" -> ctx.getString(R.string.fmt_png); "image/jpeg" -> "JPEG"; "image/webp" -> "WebP"; else -> m.removePrefix("image/").uppercase() }
        }
        if (Build.VERSION.SDK_INT >= 26) o.outColorSpace?.let { rows += R.string.i_color to it.name }
        folder(ctx, item)?.let { rows += R.string.i_folder to it }
        return Facts(rows)
    }
    var dur = item.duration
    var w = item.width
    var h = item.height
    val r = MediaMetadataRetriever()
    try {
        r.setDataSource(ctx, item.uri)
        dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0 } ?: item.duration
        w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: item.width
        h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: item.height
        val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        if (rot == 90 || rot == 270) { val t = w; w = h; h = t }
    } catch (_: Exception) {
    } finally { runCatching { r.release() } }
    rows += R.string.i_duration to fmtDur(dur)
    if (w > 0 && h > 0) rows += R.string.i_resolution to "$w×$h · ${aspect(w, h)}"

    val ex = MediaExtractor()
    try {
        ex.setDataSource(ctx, item.uri, null)
        val sounds = ArrayList<String>()
        var videoUs = 0L
        val audioUs = ArrayList<Long>()
        for (i in 0 until ex.trackCount) {
            val f = ex.getTrackFormat(i)
            val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
            when {
                mime.startsWith("video/") -> {
                    val sc = scan(ex, i, 15_000)
                    val st = com.zenkai.recorder.media.FrameStats.of(sc.times)
                    if (st != null) {
                        val span = (sc.last - sc.first).coerceAtLeast(0L)
                        val avg = st.avgFps
                        // Read only in part: the counts stand for the whole length.
                        val frames = if (sc.partial && sc.end > sc.first) (avg * (sc.end - sc.first) / 1e6).toLong() + 1 else st.frames.toLong()
                        val approx = if (sc.partial) "≈ " else ""
                        val partialNote = if (sc.partial) "\n" + ctx.getString(R.string.i_part_read, fmtDur(span / 1000)) else ""
                        rows += R.string.i_fps to ctx.getString(R.string.i_fps_full, num(avg), st.peak, approx + String.format(Locale.getDefault(), "%,d", frames))
                        rows += R.string.i_gaps to ctx.getString(R.string.i_gaps_v, num(st.minMs, 2), num(st.maxMs, 2)) +
                            "\n" + ctx.getString(R.string.i_gaps_pct, num(st.p50Ms, 2), num(st.p95Ms, 2), num(st.p99Ms, 2)) + partialNote
                        rows += R.string.i_even to ctx.getString(R.string.i_even_off, ctx.getString(if (st.steady) R.string.i_even_yes else R.string.i_even_no), num(st.offShare * 100)) + partialNote
                        if (st.durationUs > 0) rows += R.string.i_video_bitrate to approx + rate(ctx, sc.bytes * 8.0 * 1_000_000 / st.durationUs)
                        if (sc.keys > 1 && span > 0) rows += R.string.i_keyframes to ctx.getString(R.string.i_keyframe_every, num(span / 1e6 / (sc.keys - 1)))
                        videoUs = length(f) ?: (sc.end - sc.first + (st.durationUs - span))
                    }
                    rows += R.string.i_codec to videoCodec(mime, f)
                    colors(ctx, f)?.let { rows += R.string.i_color to it }
                }
                mime.startsWith("audio/") -> {
                    val sr = runCatching { f.getInteger(MediaFormat.KEY_SAMPLE_RATE) }.getOrDefault(0)
                    val ch = runCatching { f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }.getOrDefault(0)
                    val sc = scan(ex, i, 6000)
                    val span = (sc.last - sc.first).coerceAtLeast(0)
                    val bps = runCatching { f.getInteger(MediaFormat.KEY_BIT_RATE).toDouble() }.getOrNull()?.takeIf { it > 0 }
                        ?: if (span > 0) sc.bytes * 8.0 * 1_000_000 * (sc.times.size - 1) / sc.times.size / span else null
                    if (span > 0) audioUs += length(f) ?: (sc.end - sc.first + span / (sc.times.size - 1))
                    sounds += listOfNotNull(
                        audioCodec(mime, f),
                        if (sr > 0) ctx.getString(R.string.khz, num(sr / 1000.0, if (sr % 1000 == 0) 0 else 1)) else null,
                        ctx.getString(if (ch >= 2) R.string.stereo_short else R.string.mono_short),
                        bps?.let { ctx.getString(R.string.kbps, (it / 1000).toInt()) },
                    ).joinToString(" · ")
                }
            }
        }
        if (videoUs > 0) rows += R.string.i_lengths to (listOf(ctx.getString(R.string.i_len_video, num(videoUs / 1e6, 2))) + audioUs.mapIndexed { i, a ->
            val diff = String.format(Locale.getDefault(), "%+d", Math.round((a - videoUs) / 1000.0))
            if (audioUs.size == 1) ctx.getString(R.string.i_len_audio, num(a / 1e6, 2), diff) else ctx.getString(R.string.i_len_audio_n, i + 1, num(a / 1e6, 2), diff)
        }).joinToString("\n")
        rows += R.string.i_sound to when (sounds.size) {
            0 -> ctx.getString(R.string.i_no_sound)
            1 -> sounds[0]
            else -> ctx.getString(R.string.i_tracks, sounds.size) + "\n" + sounds.joinToString("\n")
        }
    } catch (_: Exception) {
    } finally { runCatching { ex.release() } }
    if (dur > 0 && item.size > 0) rows += R.string.i_bitrate to rate(ctx, item.size * 8.0 * 1000 / dur)
    // In plain words, only when there is something to tell.
    com.zenkai.recorder.rec.Reports.of(ctx, item.uri, item.name)?.let { j ->
        listOfNotNull(j.repeats()?.let { ctx.getString(R.string.note_repeats, it) }, j.lowered()?.let { ctx.getString(R.string.note_lowered, num(it, 0)) })
            .takeIf { it.isNotEmpty() }?.let { rows += R.string.i_note to it.joinToString("\n") }
    }
    rows += R.string.i_format to ctx.getString(if (fragmented(ctx, item)) R.string.fmt_mp4_safe else R.string.fmt_mp4)
    folder(ctx, item)?.let { rows += R.string.i_folder to it }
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
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                (f?.rows ?: emptyList()).forEach { (k, v) ->
                    Row(Modifier.padding(vertical = 5.dp)) {
                        Text(stringResource(k), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(124.dp))
                        Text(v, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (f == null) Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    androidx.compose.material3.CircularProgressIndicator(Modifier.padding(end = 12.dp).width(20.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.i_reading))
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
        dismissButton = if (!item.video) null else ({
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            TextButton(enabled = f != null, onClick = {
                val rows = f?.rows.orEmpty().filter { it.first != R.string.i_name && it.first != R.string.i_folder }
                scope.launch {
                    val text = withContext(Dispatchers.IO) { com.zenkai.recorder.rec.Reports.text(ctx, item.uri, item.name, rows) }
                    ctx.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("Zenkai", text))
                    Toast.makeText(ctx, R.string.rp_copied, Toast.LENGTH_SHORT).show()
                }
            }) { Text(stringResource(R.string.rp_copy)) }
        }),
    )
}
