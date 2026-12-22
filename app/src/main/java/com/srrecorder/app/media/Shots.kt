package com.srrecorder.app.media

import android.graphics.Bitmap
import android.media.Image

object Shots {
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
