package com.srrecorder.app.tile

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.srrecorder.app.R
import com.srrecorder.app.rec.CaptureService
import com.srrecorder.app.rec.Phase
import com.srrecorder.app.rec.ProjectionActivity
import com.srrecorder.app.rec.Rec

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
