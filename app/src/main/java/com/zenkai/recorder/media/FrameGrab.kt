package com.zenkai.recorder.media

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.zenkai.recorder.core.Prefs

/**
 * Grabs a single exact frame from a video recording and saves it to Pictures/Zenkai
 * (using the user's configured screenshot format).
 */
object FrameGrab {
    fun save(ctx: Context, p: Prefs, src: Item, positionMs: Long): Uri {
        val mmr = MediaMetadataRetriever()
        val bmp = try {
            mmr.setDataSource(ctx, src.uri)
            val timeUs = (positionMs.coerceAtLeast(0L)) * 1000L
            mmr.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                ?: mmr.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: error("unable to decode frame")
        } finally {
            runCatching { mmr.release() }
        }
        return try {
            Storage.saveBitmap(ctx, p, bmp)
        } finally {
            bmp.recycle()
        }
    }
}
