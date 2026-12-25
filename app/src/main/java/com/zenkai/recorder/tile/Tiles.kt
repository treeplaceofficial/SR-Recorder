package com.zenkai.recorder.tile

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.zenkai.recorder.R
import com.zenkai.recorder.rec.CaptureService
import com.zenkai.recorder.rec.Phase
import com.zenkai.recorder.rec.ProjectionActivity
import com.zenkai.recorder.rec.Rec

/** Opens the consent screen from the quick settings panel, closing the panel first. */
private fun TileService.launch(mode: Int) {
    val i = Intent(this, ProjectionActivity::class.java).putExtra(CaptureService.EXTRA_MODE, mode).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    val go = {
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, mode, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
            startActivityAndCollapse(i)
        }
    }
    ProjectionActivity.expect()
    if (isLocked) unlockAndRun { go() } else { go(); ProjectionActivity.watch(applicationContext, i) }
}

class RecordTile : TileService() {
    override fun onStartListening() = update()

    override fun onClick() {
        val s = Rec.state.value
        when {
            s.recording -> CaptureService.send(this, CaptureService.ACTION_STOP)
            s.busy -> Unit
            else -> launch(CaptureService.MODE_RECORD)
        }
    }

    private fun update() {
        val t = qsTile ?: return
        val s = Rec.state.value
        t.state = if (s.recording || s.phase == Phase.COUNTDOWN) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.label = getString(if (s.recording) R.string.stop else R.string.tile_record)
        if (Build.VERSION.SDK_INT >= 29) t.subtitle = when {
            s.phase == Phase.PAUSED -> getString(R.string.n_paused)
            s.recording -> getString(R.string.n_recording)
            else -> null
        }
        t.updateTile()
    }
}

class ShotTile : TileService() {
    override fun onStartListening() {
        val t = qsTile ?: return
        t.state = Tile.STATE_INACTIVE
        t.label = getString(R.string.screenshot)
        t.updateTile()
    }

    override fun onClick() {
        // Through the invisible screen even while recording: the panel closes before the picture is taken.
        val s = Rec.state.value
        if (s.recording || !s.busy) launch(CaptureService.MODE_SHOT)
    }
}

/**
 * Asks the system to put the two tiles into the quick settings panel (Android 13+), one after the other.
 * Only from the app on screen, after the person tapped: the system shows its own question each time.
 */
object TileAsk {
    fun ask(ctx: android.content.Context, done: (Int) -> Unit) {
        if (Build.VERSION.SDK_INT < 33) { done(-1); return }
        val sbm = ctx.getSystemService(android.app.StatusBarManager::class.java) ?: run { done(-1); return }
        var added = 0
        fun one(cls: Class<*>, label: Int, icon: Int, next: () -> Unit) {
            runCatching {
                sbm.requestAddTileService(
                    android.content.ComponentName(ctx, cls), ctx.getString(label),
                    android.graphics.drawable.Icon.createWithResource(ctx, icon), ctx.mainExecutor,
                ) { r ->
                    if (r == android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ||
                        r == android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) added++
                    next()
                }
            }.onFailure { next() }
        }
        one(RecordTile::class.java, R.string.tile_record, R.drawable.ic_rec) {
            one(ShotTile::class.java, R.string.screenshot, R.drawable.ic_shot) { done(added) }
        }
    }
}
