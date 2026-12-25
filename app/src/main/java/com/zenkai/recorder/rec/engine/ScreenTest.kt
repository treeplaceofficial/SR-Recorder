package com.zenkai.recorder.rec.engine

import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Counts how many times a second the screen really draws this app's window. Some phones hide their
 * highest rate from apps in the list of modes; then the measured one is the truth.
 */
object ScreenTest {
    /** Frames a second, 0 when nothing could be measured. The app must be on the screen. */
    suspend fun hz(ms: Long = 1000): Int {
        val times = ArrayList<Long>(300)
        withTimeoutOrNull(ms + 1500) {
            suspendCancellableCoroutine { c ->
                Handler(Looper.getMainLooper()).post {
                    val ch = Choreographer.getInstance()
                    ch.postFrameCallback(object : Choreographer.FrameCallback {
                        override fun doFrame(ns: Long) {
                            times += ns
                            if (ns - times[0] >= ms * 1_000_000 || !c.isActive) { if (c.isActive) c.resume(Unit) } else ch.postFrameCallback(this)
                        }
                    })
                }
            }
        }
        return Rates.measured(times)
    }
}
