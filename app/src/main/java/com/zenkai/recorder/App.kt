package com.zenkai.recorder

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import com.zenkai.recorder.core.Crash
import com.zenkai.recorder.core.Settings
import com.zenkai.recorder.media.Storage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var settings: Settings
        private set

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(com.zenkai.recorder.core.LocaleHelper.wrap(base))
    }

    override fun onCreate() {
        super.onCreate()
        app = this
        Crash.watch(this)
        settings = Settings(this, scope)
        val began = System.currentTimeMillis() / 1000
        channels()
        scope.launch { runCatching { settings.migrate() } }
        // Files left unfinished by a killed process cannot be played: take them away.
        scope.launch(Dispatchers.IO) {
            runCatching { com.zenkai.recorder.core.Phone.look(this@App) }
            // Pieces that sharing left behind.
            runCatching { java.io.File(cacheDir, "share").deleteRecursively() }
            // A recording that did not end: note why the process ended, for its report and for one piece of advice.
            com.zenkai.recorder.core.Phone.Running.take(this@App)?.let { uri ->
                val why = com.zenkai.recorder.core.Phone.lastExit(this@App)
                com.zenkai.recorder.rec.Reports.cut(this@App, uri, why)
                runCatching { settings.update { it.copy(killed = why + 100) } }
            }
            val recovery = runCatching { Storage.recoverAll(this@App, began) }.getOrDefault(Storage.RecoverySummary())
            val saved = recovery.recovered
            com.zenkai.recorder.rec.Reports.prune(this@App)
            if (saved > 0) runCatching {
                val n = androidx.core.app.NotificationCompat.Builder(this@App, CH_DONE)
                    .setSmallIcon(R.drawable.ic_stat_rec)
                    .setContentTitle(getString(R.string.recovered_title))
                    .setContentText(resources.getQuantityString(R.plurals.recovered, saved, saved))
                    .setAutoCancel(true)
                    .setContentIntent(android.app.PendingIntent.getActivity(this@App, 7, android.content.Intent(this@App, com.zenkai.recorder.ui.MainActivity::class.java), android.app.PendingIntent.FLAG_IMMUTABLE))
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
        /** The app's own screen is before the person. */
        @Volatile var visible = false
        val Context.prefs get() = (applicationContext as App).settings
    }
}
