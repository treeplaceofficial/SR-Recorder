package com.zenkai.recorder.rec

import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.zenkai.recorder.App
import com.zenkai.recorder.App.Companion.prefs
import com.zenkai.recorder.R
import com.zenkai.recorder.overlay.Bubble
import com.zenkai.recorder.overlay.Overlay
import com.zenkai.recorder.ui.MainActivity
import kotlinx.coroutines.launch

/** The quick button that stays on the screen between recordings: record or take a screenshot from anywhere. */
class BubbleService : LifecycleService() {
    companion object {
        private const val NID = 9
        const val ACTION_OFF = "com.zenkai.recorder.BUBBLE_OFF"

        fun start(ctx: Context) {
            if (!Overlay.can(ctx)) return
            runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, BubbleService::class.java)) }
        }

        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, BubbleService::class.java)) }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(com.zenkai.recorder.core.LocaleHelper.wrap(newBase))
    }

    private var bubble: Bubble? = null

    override fun onCreate() {
        super.onCreate()
        val off = android.app.PendingIntent.getService(this, 1, Intent(this, BubbleService::class.java).setAction(ACTION_OFF), android.app.PendingIntent.FLAG_IMMUTABLE)
        val open = android.app.PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java), android.app.PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, App.CH_TOOL)
            .setSmallIcon(R.drawable.ic_stat_rec)
            .setContentTitle(getString(R.string.quick_on))
            .setContentText(getString(R.string.quick_on_text))
            .setOngoing(true).setSilent(true)
            .setContentIntent(open)
            .addAction(R.drawable.ic_close, getString(R.string.turn_off), off)
            .build()
        val ok = runCatching {
            ServiceCompat.startForeground(this, NID, n, if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
        }.isSuccess
        if (!ok || !Overlay.can(this)) { stopSelf(); return }
        lifecycleScope.launch {
            Rec.state.collect { s -> if (s.busy) hide() else show() }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_OFF) turnOff()
        return START_STICKY
    }

    private fun show() {
        if (bubble != null) return
        if (!Overlay.can(this)) { stopSelf(); return }
        val ctx = Overlay.context(this)
        bubble = Bubble.quick(ctx, prefs.state.value,
            record = { ProjectionActivity.start(this, CaptureService.MODE_RECORD) },
            shot = { ProjectionActivity.start(this, CaptureService.MODE_SHOT) },
            close = { turnOff() }).also { it.show() }
    }

    private fun hide() { bubble?.hide(); bubble = null }

    private fun turnOff() {
        App.app.scope.launch { App.app.settings.update { it.copy(quickBubble = false) } }
        hide()
        stopSelf()
    }

    override fun onDestroy() { hide(); super.onDestroy() }
}
