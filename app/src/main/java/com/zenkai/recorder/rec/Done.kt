package com.zenkai.recorder.rec

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.util.Size
import androidx.core.app.NotificationCompat
import com.zenkai.recorder.App
import com.zenkai.recorder.R
import com.zenkai.recorder.ui.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** "Saved" notifications with open, share and delete. */
object Done {
    private const val NID_VIDEO = 20
    private const val NID_SHOT = 21
    const val ACTION_DELETE = "com.zenkai.recorder.DELETE"
    const val EXTRA_NID = "nid"

    private fun openIntent(ctx: Context, uri: Uri, video: Boolean): PendingIntent = PendingIntent.getActivity(
        ctx, if (video) 30 else 31,
        Intent(ctx, MainActivity::class.java).setAction(MainActivity.ACTION_OPEN).setData(uri)
            .putExtra(MainActivity.EXTRA_VIDEO, video)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun shareIntent(ctx: Context, uri: Uri, mime: String, req: Int): PendingIntent {
        val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val chooser = Intent.createChooser(send, ctx.getString(R.string.share)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(ctx, req, chooser, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun deleteIntent(ctx: Context, uri: Uri, nid: Int): PendingIntent = PendingIntent.getBroadcast(
        ctx, nid, Intent(ctx, DoneReceiver::class.java).setAction(ACTION_DELETE).setData(uri).putExtra(EXTRA_NID, nid),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    /** [why] is a line about a stop the person did not ask for, 0 when they did. */
    fun video(ctx: Context, uri: Uri, elapsed: Long, why: Int = 0) {
        App.app.scope.launch(Dispatchers.IO) {
            val thumb = thumb(ctx, uri)
            val n = NotificationCompat.Builder(ctx, App.CH_DONE)
                .setSmallIcon(R.drawable.ic_stat_rec)
                .setContentTitle(ctx.getString(R.string.n_saved))
                .setContentText(if (why != 0) ctx.getString(why) else ctx.getString(R.string.n_saved_text, Rec.clock(elapsed)))
                .setStyle(if (why != 0) NotificationCompat.BigTextStyle().bigText(ctx.getString(why) + "\n" + ctx.getString(R.string.n_saved_text, Rec.clock(elapsed))) else null)
                .setLargeIcon(thumb)
                .setAutoCancel(true)
                .setContentIntent(openIntent(ctx, uri, true))
                .addAction(R.drawable.ic_share, ctx.getString(R.string.share), shareIntent(ctx, uri, "video/mp4", 40))
                .addAction(R.drawable.ic_delete, ctx.getString(R.string.delete), deleteIntent(ctx, uri, NID_VIDEO))
                .build()
            runCatching { ctx.getSystemService(NotificationManager::class.java).notify(NID_VIDEO, n) }
        }
    }

    fun shot(ctx: Context, uri: Uri, bmp: Bitmap?) {
        val small = bmp?.let { runCatching { Bitmap.createScaledBitmap(it, (it.width / 3).coerceAtLeast(1), (it.height / 3).coerceAtLeast(1), true) }.getOrNull() }
        val b = NotificationCompat.Builder(ctx, App.CH_DONE)
            .setSmallIcon(R.drawable.ic_shot)
            .setContentTitle(ctx.getString(R.string.shot_saved))
            .setAutoCancel(true)
            .setContentIntent(openIntent(ctx, uri, false))
            .addAction(R.drawable.ic_share, ctx.getString(R.string.share), shareIntent(ctx, uri, "image/*", 41))
            .addAction(R.drawable.ic_delete, ctx.getString(R.string.delete), deleteIntent(ctx, uri, NID_SHOT))
        if (small != null) b.setLargeIcon(small).setStyle(NotificationCompat.BigPictureStyle().bigPicture(small).bigLargeIcon(null as Bitmap?))
        runCatching { ctx.getSystemService(NotificationManager::class.java).notify(NID_SHOT, b.build()) }
    }

    private fun thumb(ctx: Context, uri: Uri): Bitmap? = runCatching {
        if (Build.VERSION.SDK_INT >= 29) ctx.contentResolver.loadThumbnail(uri, Size(256, 256), null)
        else android.media.MediaMetadataRetriever().run {
            try { setDataSource(ctx, uri); getFrameAtTime(0) } finally { release() }
        }
    }.getOrNull()
}

class DoneReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Done.ACTION_DELETE) return
        val uri = intent.data ?: return
        Reports.forget(ctx, uri)
        runCatching { ctx.contentResolver.delete(uri, null, null) }.recoverCatching {
            android.provider.DocumentsContract.deleteDocument(ctx.contentResolver, uri)
        }
        ctx.getSystemService(NotificationManager::class.java).cancel(intent.getIntExtra(Done.EXTRA_NID, 0))
        android.widget.Toast.makeText(ctx, R.string.deleted, android.widget.Toast.LENGTH_SHORT).show()
    }
}
