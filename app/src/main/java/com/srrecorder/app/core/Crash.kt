package com.srrecorder.app.core

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Build
import com.srrecorder.app.BuildConfig
import com.srrecorder.app.R
import java.io.File

/**
 * Keeps the last crash on the phone and offers to send it at the next start.
 * Only the error and where it came from: no file names, no pictures.
 */
object Crash {
    private fun file(ctx: Context) = File(ctx.filesDir, "crash.txt")

    fun watch(ctx: Context) {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                val head = "SR Recorder ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}), Android ${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT}), " +
                    "${Build.MANUFACTURER} ${Build.MODEL}, thread ${t.name}\n"
                file(ctx).writeText(head + Scrub.text(e.stackTraceToString().take(12_000)))
            }
            before?.uncaughtException(t, e)
        }
    }

    /** A note about a failure that did not crash, kept the same way (the last one only). */
    fun note(ctx: Context, where: String, e: Throwable) {
        runCatching {
            File(ctx.filesDir, "last_error.txt").writeText(
                "SR Recorder ${BuildConfig.VERSION_NAME}, Android ${Build.VERSION.SDK_INT}, ${Build.MANUFACTURER} ${Build.MODEL}\n$where\n" + Scrub.text(e.stackTraceToString().take(8000))
            )
        }
    }

    fun lastError(ctx: Context): String? = runCatching { File(ctx.filesDir, "last_error.txt").takeIf { it.exists() }?.readText() }.getOrNull()

    fun offer(a: Activity) {
        val f = file(a)
        if (!f.exists()) return
        val text = runCatching { f.readText() }.getOrDefault("")
        f.delete()
        if (text.isBlank()) return
        runCatching {
            AlertDialog.Builder(a).setTitle(R.string.crash_title).setMessage(R.string.crash_text)
                .setPositiveButton(R.string.crash_send) { _, _ ->
                    a.startActivity(
                        Intent.createChooser(
                            Intent(Intent.ACTION_SEND).setType("text/plain")
                                .putExtra(Intent.EXTRA_SUBJECT, "SR Recorder crash").putExtra(Intent.EXTRA_TEXT, text), null
                        )
                    )
                }
                .setNegativeButton(R.string.close, null).show()
        }
    }
}
