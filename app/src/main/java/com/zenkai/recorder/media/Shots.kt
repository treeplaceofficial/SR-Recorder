package com.zenkai.recorder.media

import android.graphics.Bitmap
import android.media.Image

object Shots {
    /** How many pixels of [img] have this colour (or nearly: the picture may be scaled). Only the lower right part is looked at, every second pixel each way. */
    fun count(img: Image, color: Int): Int {
        val plane = img.planes[0]
        val buf = plane.buffer
        val r = color shr 16 and 255
        val g = color shr 8 and 255
        val b = color and 255
        var n = 0
        for (y in img.height * 3 / 4 until img.height step 2) for (x in img.width * 3 / 4 until img.width step 2) {
            val p = y * plane.rowStride + x * plane.pixelStride
            if (kotlin.math.abs((buf.get(p).toInt() and 255) - r) < 24 && kotlin.math.abs((buf.get(p + 1).toInt() and 255) - g) < 24 && kotlin.math.abs((buf.get(p + 2).toInt() and 255) - b) < 24) n++
        }
        return n
    }

    /** RGBA rows may carry padding at the end: copy, then cut it off. */
    fun toBitmap(img: Image): Bitmap {
        val plane = img.planes[0]
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val padded = rowStride / pixelStride
        val buf = plane.buffer
        buf.rewind()
        val full = Bitmap.createBitmap(padded, img.height, Bitmap.Config.ARGB_8888)
        full.copyPixelsFromBuffer(buf)
        if (padded == img.width) return full
        val cut = Bitmap.createBitmap(full, 0, 0, img.width, img.height)
        full.recycle()
        return cut
    }
}
