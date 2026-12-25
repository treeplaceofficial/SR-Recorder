package com.zenkai.recorder.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.LruCache
import android.util.Size

/** Small pictures for the library, kept in memory. */
object Thumbs {
    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun cached(item: Item): Bitmap? = cache.get(item.uri.toString())

    fun load(ctx: Context, item: Item, px: Int = 384): Bitmap? {
        cache.get(item.uri.toString())?.let { return it }
        val b = runCatching {
            if (item.where == Item.Where.STORE && Build.VERSION.SDK_INT >= 29) ctx.contentResolver.loadThumbnail(item.uri, Size(px, px), null)
            else if (item.video) MediaMetadataRetriever().run {
                try {
                    setDataSource(ctx, item.uri)
                    val f = if (Build.VERSION.SDK_INT >= 27) getScaledFrameAtTime(500_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, px, px) else getFrameAtTime(500_000)
                    f
                } finally { release() }
            } else ctx.contentResolver.openInputStream(item.uri)?.use { s ->
                val o = BitmapFactory.Options().apply { inSampleSize = 4 }
                BitmapFactory.decodeStream(s, null, o)
            }
        }.getOrNull()
        if (b != null) cache.put(item.uri.toString(), b)
        return b
    }

    fun forget(item: Item) { cache.remove(item.uri.toString()) }
}
