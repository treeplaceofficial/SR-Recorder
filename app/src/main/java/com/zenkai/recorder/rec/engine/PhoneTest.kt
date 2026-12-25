package com.zenkai.recorder.rec.engine

import android.content.Context
import android.os.SystemClock
import com.zenkai.recorder.App
import com.zenkai.recorder.core.Prefs
import com.zenkai.recorder.rec.Rec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * "What this phone holds": every kind of encoder at the screen's own size, 1080 and 720, about a second each,
 * as fast as it takes busy pictures. One run answers for 30, 60 and the screen's rate alike. Under 30 seconds; can be stopped.
 */
object PhoneTest {
    private const val LIMIT_MS = 26_000L

    fun sig(hz: Int) = "${android.os.Build.FINGERPRINT}|$hz"

    /** What was found on this phone as it is now; empty when nothing was, or the system has been updated since. */
    fun of(p: Prefs, hz: Int): Verified = if (p.phoneSig == sig(hz)) Verified.parse(p.phoneRuns) else Verified(emptyList())

    /** Null when a recording is running. Cancelling keeps what has been measured so far out of the settings. */
    suspend fun run(ctx: Context, progress: (Float) -> Unit): Verified? = withContext(Dispatchers.IO) {
        if (Rec.state.value.busy) return@withContext null
        val app = App.app
        val seen = if (App.visible) ScreenTest.hz() else 0
        val told = Rates.ceiling(Quality.rates(ctx), 0)
        if (seen > 0) app.settings.update { it.copy(hzSeen = if (seen >= told + 2) seen else 0) }
        val p = app.settings.now()
        val hz = Quality.displayHz(ctx, p)
        val s = com.zenkai.recorder.ui.screenSize(ctx)
        val short = minOf(s.w, s.h)
        // The most likely to be used first, so that a slow phone that runs out of time knows these.
        val sizes = (listOf(short) + listOf(1080, 720).filter { it < short }).distinct()
        val mimes = listOf(android.media.MediaFormat.MIMETYPE_VIDEO_HEVC, android.media.MediaFormat.MIMETYPE_VIDEO_AVC) + if (Encoders.av1()) listOf(Encoders.AV1) else emptyList()
        val all = sizes.flatMap { z -> mimes.map { it to z } }
        val from = SystemClock.elapsedRealtime()
        val runs = ArrayList<Verified.Run>()
        for ((i, job) in all.withIndex()) {
            coroutineContext.ensureActive()
            if (SystemClock.elapsedRealtime() - from > LIMIT_MS) break
            progress(i.toFloat() / all.size)
            val (mime, z) = job
            val k = z.toDouble() / short
            val w = Geometry.even((s.w * k).toInt())
            val h = Geometry.even((s.h * k).toInt())
            val pick = Encoders.pick(mime, w, h, minOf(hz, 60), 0) ?: continue
            // An encoder that lists only a smaller size is tested, and counted, at that one.
            val r = EncoderTest.run(pick, seconds = 1.1)
            runs += Verified.Run(mime, pick.w, pick.h, r.fps)
        }
        coroutineContext.ensureActive()
        progress(1f)
        val v = Verified(runs)
        app.settings.update { it.copy(phoneSig = sig(hz), phoneRuns = v.text()) }
        v
    }
}
