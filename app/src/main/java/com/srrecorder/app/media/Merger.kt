package com.srrecorder.app.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import com.srrecorder.app.core.Prefs
import java.nio.ByteBuffer

/**
 * Joins recordings one after another without encoding again. They must have the same picture
 * (codec and size) and the same sound layout, as parts of one recording have.
 */
object Merger {
    class Mismatch : Exception("different formats")

    private data class Shape(val video: String?, val w: Int, val h: Int, val audio: List<String>)

    private fun shape(ex: MediaExtractor): Shape {
        var v: String? = null; var w = 0; var h = 0
        val a = ArrayList<String>()
        for (i in 0 until ex.trackCount) {
            val f = ex.getTrackFormat(i)
            val m = f.getString(MediaFormat.KEY_MIME) ?: continue
            if (m.startsWith("video/") && v == null) { v = m; w = f.getInteger(MediaFormat.KEY_WIDTH); h = f.getInteger(MediaFormat.KEY_HEIGHT) }
            else if (m.startsWith("audio/")) a += m + "/" + f.getInteger(MediaFormat.KEY_SAMPLE_RATE) + "/" + f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        }
        return Shape(v, w, h, a)
    }

    fun merge(ctx: Context, p: Prefs, items: List<Item>, progress: (Float) -> Unit): Uri {
        require(items.size >= 2)
        val first = MediaExtractor().apply { setDataSource(ctx, items[0].uri, null) }
        val want = try { shape(first) } finally { first.release() }
        for (it in items.drop(1)) {
            val ex = MediaExtractor().apply { setDataSource(ctx, it.uri, null) }
            val s = try { shape(ex) } finally { ex.release() }
            if (s != want) throw Mismatch()
        }
        val out = Storage.newCopy(ctx, p, items[0].name, "joined")
        try {
            val muxer = MediaMuxer(out.pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var ids: IntArray? = null
            val buf = ByteBuffer.allocateDirect(4 shl 20)
            val info = MediaCodec.BufferInfo()
            var offset = 0L
            items.forEachIndexed { n, item ->
                val ex = MediaExtractor().apply { setDataSource(ctx, item.uri, null) }
                try {
                    val tracks = (0 until ex.trackCount).filter { i -> (ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: "").let { it.startsWith("video/") || it.startsWith("audio/") } }
                    if (ids == null) {
                        ids = IntArray(ex.trackCount) { -1 }
                        for (i in tracks) ids!![i] = muxer.addTrack(ex.getTrackFormat(i))
                        muxer.start()
                    }
                    for (i in tracks) ex.selectTrack(i)
                    var end = offset
                    val last = HashMap<Int, Long>()
                    while (true) {
                        val track = ex.sampleTrackIndex
                        if (track < 0) break
                        buf.clear()
                        val size = ex.readSampleData(buf, 0)
                        if (size < 0) break
                        var pts = offset + ex.sampleTime
                        val prev = last[track] ?: -1L
                        if (pts <= prev) pts = prev + 1
                        last[track] = pts
                        end = maxOf(end, pts)
                        val flags = if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                        info.set(0, size, pts, flags)
                        val id = ids!!.getOrElse(track) { -1 }
                        if (id >= 0) muxer.writeSampleData(id, buf, info)
                        ex.advance()
                    }
                    // The next part starts one frame after the last sample of this one.
                    offset = end + 33_000
                } finally { ex.release() }
                progress((n + 1f) / items.size)
            }
            muxer.stop()
            muxer.release()
            return out.commit()
        } catch (e: Exception) {
            out.discard()
            throw e
        }
    }
}
