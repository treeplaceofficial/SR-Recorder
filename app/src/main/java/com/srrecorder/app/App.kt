package com.srrecorder.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import com.srrecorder.app.core.Crash
import com.srrecorder.app.core.Settings
import com.srrecorder.app.media.Storage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var settings: Settings
        private set

    override fun onCreate() {
        super.onCreate()
        app = this
        Crash.watch(this)
        settings = Settings(this, scope)
        channels()
        scope.launch { runCatching { settings.migrate() } }
        // Files left unfinished by a killed process cannot be played: take them away.
        scope.launch(Dispatchers.IO) {
            val saved = runCatching { Storage.dropBroken(this@App) }.getOrDefault(0)
            com.srrecorder.app.rec.Reports.prune(this@App)
            if (saved > 0) runCatching {
                val n = androidx.core.app.NotificationCompat.Builder(this@App, CH_DONE)
                    .setSmallIcon(R.drawable.ic_stat_rec)
                    .setContentTitle(getString(R.string.recovered_title))
                    .setContentText(resources.getQuantityString(R.plurals.recovered, saved, saved))
                    .setAutoCancel(true)
                    .setContentIntent(android.app.PendingIntent.getActivity(this@App, 7, android.content.Intent(this@App, com.srrecorder.app.ui.MainActivity::class.java), android.app.PendingIntent.FLAG_IMMUTABLE))
                    .build()
                getSystemService(NotificationManager::class.java).notify(4242, n)
            }
        }
    }

    private fun channels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_REC, getString(R.string.ch_rec), NotificationManager.IMPORTANCE_LOW).apply {
            setShowBadge(false); setSound(null, null); enableVibration(false)
        })
        nm.createNotificationChannel(NotificationChannel(CH_DONE, getString(R.string.ch_done), NotificationManager.IMPORTANCE_DEFAULT).apply {
            setShowBadge(false); setSound(null, null)
        })
        nm.createNotificationChannel(NotificationChannel(CH_TOOL, getString(R.string.ch_tool), NotificationManager.IMPORTANCE_MIN).apply {
            setShowBadge(false); setSound(null, null)
        })
    }

    companion object {
        const val CH_REC = "rec"
        const val CH_DONE = "done"
        const val CH_TOOL = "tool"
        lateinit var app: App
            private set
        val Context.prefs get() = (applicationContext as App).settings
    }
}
