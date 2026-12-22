package com.srrecorder.app.rec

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
import com.srrecorder.app.App.Companion.prefs
import com.srrecorder.app.R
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
            ctx.startActivity(i)
        }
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
        mode = intent.getIntExtra(CaptureService.EXTRA_MODE, CaptureService.MODE_RECORD)
        if (savedInstanceState != null) return // the system question is already on its way back
        val s = Rec.state.value
        if (s.busy) {
            if (s.recording && mode == CaptureService.MODE_SHOT) {
                val app = applicationContext
                com.srrecorder.app.App.app.scope.launch { kotlinx.coroutines.delay(650); CaptureService.send(app, CaptureService.ACTION_SHOT) }
            }
            finish(); return
        }
        val p = prefs.now()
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
        // The panel on screen stays out of the video only when one app is recorded (Android 14+):
        // with the panel on, the system dialog offers that first; the person still decides.
        val panel = mode == CaptureService.MODE_RECORD && p.bubble && !whole
        if (panel && Build.VERSION.SDK_INT in 34..36 && !p.tipApp) {
            Toast.makeText(this, R.string.tip_one_app, Toast.LENGTH_LONG).show()
            com.srrecorder.app.App.app.scope.launch { prefs.update { it.copy(tipApp = true) } }
        }
        val i = when {
            Build.VERSION.SDK_INT >= 34 && whole -> mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            // Android 17: the dialog opens on "entire screen", or on "one app" when the panel is on.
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
