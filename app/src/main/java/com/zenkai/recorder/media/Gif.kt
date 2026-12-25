package com.zenkai.recorder.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import com.zenkai.recorder.core.Prefs
import java.io.BufferedOutputStream
import java.io.OutputStream

/**
 * A short piece of a recording as an animated GIF: on the phone, without a watermark.
 * 10 frames a second, the long side up to 640 px, a fixed palette with ordered dithering
 * (screen pictures keep their flat colors and stay sharp).
 */
object Gif {
    const val MAX_MS = 15_000L
    private const val FPS = 10
    private const val LONG_SIDE = 640

    // 6 × 7 × 6 levels of red, green and blue: 252 colors, the rest of the 256 unused.
    private val RL = 6; private val GL = 7; private val BL = 6
    private val BAYER = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)

    class NoSpace : Exception("not enough storage space")
    class Cancelled : Exception("cancelled")
    private const val MIN_FREE_BYTES = 50L * 1024 * 1024 // 50 MiB

    fun make(
        ctx: Context,
        p: Prefs,
        item: Item,
        fromMs: Long,
        toMs: Long,
        cancelled: () -> Boolean = { false },
        progress: (Float) -> Unit,
    ): Uri {
        val free = Storage.free()
        if (free in 1 until MIN_FREE_BYTES) throw NoSpace()
        val end = minOf(toMs, fromMs + MAX_MS)
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(ctx, item.uri)
            val vw = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: item.width
            val vh = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: item.height
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            var w = if (rot % 180 != 0) vh else vw
            var h = if (rot % 180 != 0) vw else vh
            if (w <= 0 || h <= 0) { w = 360; h = 640 }
            val k = minOf(1.0, LONG_SIDE.toDouble() / maxOf(w, h))
            val gw = (w * k).toInt().coerceAtLeast(2)
            val gh = (h * k).toInt().coerceAtLeast(2)
            val out = Storage.newOut(ctx, p, "image/gif", ".gif", Environment.DIRECTORY_PICTURES)
            var ok = false
            try {
                BufferedOutputStream(ParcelFileDescriptor.AutoCloseOutputStream(ParcelFileDescriptor.dup(out.pfd.fileDescriptor)), 1 shl 16).use { os ->
                    header(os, gw, gh)
                    val step = 1000L / FPS
                    val count = ((end - fromMs) / step).toInt().coerceAtLeast(1)
                    val pixels = IntArray(gw * gh)
                    val idx = ByteArray(gw * gh)
                    for (i in 0 until count) {
                        if (cancelled()) throw Cancelled()
                        val t = (fromMs + i * step) * 1000
                        val frame = runCatching {
                            if (Build.VERSION.SDK_INT >= 27) r.getScaledFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST, gw, gh)
                            else r.getFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST)
                        }.getOrNull() ?: continue
                        val bmp = if (frame.width == gw && frame.height == gh) frame else Bitmap.createScaledBitmap(frame, gw, gh, true).also { frame.recycle() }
                        bmp.getPixels(pixels, 0, gw, 0, 0, gw, gh)
                        bmp.recycle()
                        quantize(pixels, idx, gw, gh)
                        frame(os, gw, gh, idx, delayCs = 100 / FPS)
                        progress((i + 1f) / count)
                    }
                    os.write(0x3B)
                }
                ok = true
            } finally {
                if (!ok) out.discard()
            }
            return out.commit()
        } finally {
            runCatching { r.release() }
        }
    }

    private fun quantize(px: IntArray, idx: ByteArray, w: Int, h: Int) {
        for (y in 0 until h) for (x in 0 until w) {
            val c = px[y * w + x]
            val d = BAYER[(y and 3) * 4 + (x and 3)] - 7.5f // -7.5 .. 7.5
            fun lv(v: Int, levels: Int): Int {
                val s = 255f / (levels - 1)
                return ((v + d * s / 16f) / s + 0.5f).toInt().coerceIn(0, levels - 1)
            }
            val r = lv((c shr 16) and 0xFF, RL)
            val g = lv((c shr 8) and 0xFF, GL)
            val b = lv(c and 0xFF, BL)
            idx[y * w + x] = ((r * GL + g) * BL + b).toByte()
        }
    }

    private fun le16(os: OutputStream, v: Int) { os.write(v and 0xFF); os.write((v shr 8) and 0xFF) }

    internal fun header(os: OutputStream, w: Int, h: Int) {
        os.write("GIF89a".toByteArray(Charsets.US_ASCII))
        le16(os, w); le16(os, h)
        os.write(0xF7) // global color table, 8 bits a color, 256 entries
        os.write(0); os.write(0)
        for (i in 0 until 256) {
            if (i < RL * GL * BL) {
                val r = i / (GL * BL); val g = (i / BL) % GL; val b = i % BL
                os.write(r * 255 / (RL - 1)); os.write(g * 255 / (GL - 1)); os.write(b * 255 / (BL - 1))
            } else { os.write(0); os.write(0); os.write(0) }
        }
        // Loop forever.
        os.write(byteArrayOf(0x21, 0xFF.toByte(), 0x0B)); os.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
        os.write(byteArrayOf(0x03, 0x01, 0x00, 0x00, 0x00))
    }

    internal fun frame(os: OutputStream, w: Int, h: Int, idx: ByteArray, delayCs: Int) {
        os.write(byteArrayOf(0x21, 0xF9.toByte(), 0x04, 0x00)); le16(os, delayCs); os.write(0); os.write(0)
        os.write(0x2C); le16(os, 0); le16(os, 0); le16(os, w); le16(os, h); os.write(0)
        lzw(os, idx, 8)
    }

    /** GIF's LZW with variable code size, written in sub-blocks of up to 255 bytes. */
    internal fun lzw(os: OutputStream, data: ByteArray, minBits: Int) {
        os.write(minBits)
        val clear = 1 shl minBits
        val eoi = clear + 1
        val block = ByteArray(255)
        var blockLen = 0
        var acc = 0
        var accBits = 0
        var bits = minBits + 1
        fun put(code: Int) {
            acc = acc or (code shl accBits); accBits += bits
            while (accBits >= 8) {
                block[blockLen++] = (acc and 0xFF).toByte(); acc = acc ushr 8; accBits -= 8
                if (blockLen == 255) { os.write(255); os.write(block, 0, 255); blockLen = 0 }
            }
        }
        val table = HashMap<Int, Int>(8192)
        var next = eoi + 1
        put(clear)
        if (data.isEmpty()) { put(eoi) } else {
            var prefix = data[0].toInt() and 0xFF
            for (i in 1 until data.size) {
                val c = data[i].toInt() and 0xFF
                val key = (prefix shl 8) or c
                val found = table[key]
                if (found != null) { prefix = found; continue }
                put(prefix)
                if (next < 4096) {
                    table[key] = next++
                    if (next > (1 shl bits) && bits < 12) bits++
                } else {
                    put(clear); table.clear(); next = eoi + 1; bits = minBits + 1
                }
                prefix = c
            }
            put(prefix)
            put(eoi)
        }
        if (accBits > 0) { block[blockLen++] = (acc and 0xFF).toByte(); if (blockLen == 255) { os.write(255); os.write(block, 0, 255); blockLen = 0 } }
        if (blockLen > 0) { os.write(blockLen); os.write(block, 0, blockLen) }
        os.write(0)
    }
}
