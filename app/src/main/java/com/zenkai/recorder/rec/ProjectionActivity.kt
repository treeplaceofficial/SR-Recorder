package com.zenkai.recorder.rec

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.zenkai.recorder.App.Companion.prefs
import com.zenkai.recorder.R
import kotlinx.coroutines.launch

/**
 * An invisible screen that asks what is needed (sound, camera, notifications) and then the
 * system's own question about capturing the screen; the answer goes to [CaptureService].
 * Every start (app button, tile, floating button) comes through here, so each session gets a fresh consent.
 */
class ProjectionActivity : ComponentActivity() {
    companion object {
        fun start(ctx: Context, mode: Int) {
            val i = Intent(ctx, ProjectionActivity::class.java).putExtra(CaptureService.EXTRA_MODE, mode)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            asked = android.os.SystemClock.elapsedRealtime()
            runCatching { ctx.startActivity(i) }
            watch(ctx.applicationContext, i)
        }

        /** When the question was asked for, and when this screen last came up. */
        @Volatile private var asked = 0L
        @Volatile private var came = 0L

        /**
         * Some shells silently drop windows opened from the background. When nothing has come up in two seconds,
         * a notification does the same with one tap, and says where that is allowed on this phone.
         */
        fun watch(app: Context, i: Intent) {
            val from = asked
            com.zenkai.recorder.App.app.scope.launch {
                kotlinx.coroutines.delay(2000)
                if (came >= from || Rec.state.value.busy) return@launch
                val row = com.zenkai.recorder.core.Phone.found.entry.rows.firstOrNull { it.kind == com.zenkai.recorder.core.Firmware.Kind.POPUP }
                val text = app.getString(R.string.tap_to_start_text) + if (row != null) "\n" + com.zenkai.recorder.core.Phone.where(app, row) else ""
                val n = androidx.core.app.NotificationCompat.Builder(app, com.zenkai.recorder.App.CH_DONE)
                    .setSmallIcon(R.drawable.ic_stat_rec).setContentTitle(app.getString(R.string.tap_to_start)).setContentText(text)
                    .setStyle(androidx.core.app.NotificationCompat.BigTextStyle().bigText(text)).setAutoCancel(true).setTimeoutAfter(60_000)
                    .setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH)
                    .setContentIntent(android.app.PendingIntent.getActivity(app, 50, i, android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)).build()
                runCatching { app.getSystemService(android.app.NotificationManager::class.java).notify(NID, n) }
            }
        }

        fun expect() { asked = android.os.SystemClock.elapsedRealtime() }
        private const val NID = 51
    }

    private var mode = CaptureService.MODE_RECORD

    private val perms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { ask() }

    private val consent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK && r.data != null) {
            val i = Intent(this, CaptureService::class.java).setAction(CaptureService.ACTION_START)
                .putExtra(CaptureService.EXTRA_CODE, r.resultCode)
                .putExtra(CaptureService.EXTRA_DATA, r.data)
                .putExtra(CaptureService.EXTRA_MODE, mode)
            runCatching { ContextCompat.startForegroundService(this, i) }
                .onFailure { Toast.makeText(this, getString(R.string.err_start), Toast.LENGTH_LONG).show() }
        }
        finish()
        overridePendingTransitionCompat()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        came = android.os.SystemClock.elapsedRealtime()
        getSystemService(android.app.NotificationManager::class.java).cancel(NID)
        mode = intent.getIntExtra(CaptureService.EXTRA_MODE, CaptureService.MODE_RECORD)
        if (savedInstanceState != null) return // the system question is already on its way back
        val s = Rec.state.value
        if (s.busy) {
            if (s.recording && mode == CaptureService.MODE_SHOT) {
                val app = applicationContext
                com.zenkai.recorder.App.app.scope.launch { kotlinx.coroutines.delay(650); CaptureService.send(app, CaptureService.ACTION_SHOT) }
            }
            finish(); return
        }
        val p = prefs.now()
        if (mode == CaptureService.MODE_RECORD && com.zenkai.recorder.core.Phone.powerSave(this)) Toast.makeText(this, R.string.save_warn, Toast.LENGTH_LONG).show()
        val need = ArrayList<String>()
        fun missing(perm: String) = checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED
        if (Build.VERSION.SDK_INT >= 33 && missing(Manifest.permission.POST_NOTIFICATIONS)) need += Manifest.permission.POST_NOTIFICATIONS
        if (mode == CaptureService.MODE_RECORD) {
            if (p.hasAudio && missing(Manifest.permission.RECORD_AUDIO)) need += Manifest.permission.RECORD_AUDIO
            if (p.cam && missing(Manifest.permission.CAMERA)) need += Manifest.permission.CAMERA
        }
        if (Build.VERSION.SDK_INT < 29 && missing(Manifest.permission.WRITE_EXTERNAL_STORAGE)) need += Manifest.permission.WRITE_EXTERNAL_STORAGE
        if (need.isEmpty()) ask() else perms.launch(need.toTypedArray())
    }

    private fun ask() {
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val p = prefs.now()
        val whole = p.wholeScreen
        // The button on screen stays out of the video only when one app is recorded (Android 14+):
        // Android 17 offers that first, before it one hint is shown; the person still decides.
        val panel = mode == CaptureService.MODE_RECORD && p.bubbleShow == 1 && !whole
        if (panel && Build.VERSION.SDK_INT in 34..36 && !p.tipApp) {
            Toast.makeText(this, R.string.tip_one_app, Toast.LENGTH_LONG).show()
            com.zenkai.recorder.App.app.scope.launch { prefs.update { it.copy(tipApp = true) } }
        }
        val i = when {
            Build.VERSION.SDK_INT >= 34 && whole -> mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            // Android 17: the dialog opens on "entire screen", or on "one app" when the button must stay out of the video.
            Build.VERSION.SDK_INT >= 37 -> runCatching {
                mpm.createScreenCaptureIntent(MediaProjectionConfig.Builder()
                    .setInitiallySelectedSource(if (panel) MediaProjectionConfig.PROJECTION_SOURCE_APP else MediaProjectionConfig.PROJECTION_SOURCE_DISPLAY)
                    .setAudioRequested(p.needsInner)
                    .build())
            }.getOrElse { mpm.createScreenCaptureIntent() }
            else -> mpm.createScreenCaptureIntent()
        }
        runCatching { consent.launch(i) }.onFailure { finish() }
    }

    @Suppress("DEPRECATION")
    private fun overridePendingTransitionCompat() {
        if (Build.VERSION.SDK_INT >= 34) overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0) else overridePendingTransition(0, 0)
    }
}
