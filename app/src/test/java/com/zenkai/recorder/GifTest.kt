package com.zenkai.recorder

import com.zenkai.recorder.media.Gif
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import kotlin.random.Random

/** Writes GIFs whose pixels are known; the host check decodes them and compares every pixel. */
class GifTest {
    @Test
    fun writesKnownPictures() {
        val dir = File(System.getProperty("java.io.tmpdir"), "srgif").apply { mkdirs() }
        val rnd = Random(7)
        val cases = listOf(
            Triple(64, 48, "noise"), Triple(320, 200, "runs"), Triple(37, 91, "mixed"), Triple(640, 360, "noise"), Triple(1, 1, "one"),
        )
        for ((n, c) in cases.withIndex()) {
            val (w, h, kind) = c
            val idx = ByteArray(w * h) { i ->
                when (kind) {
                    "noise" -> rnd.nextInt(252)
                    "runs" -> (i / 97) % 252
                    "one" -> 5
                    else -> if (rnd.nextInt(4) == 0) rnd.nextInt(252) else (i / 13) % 40
                }.toByte()
            }
            File(dir, "case$n.idx").writeBytes(idx)
            FileOutputStream(File(dir, "case$n.gif")).use { os ->
                Gif.header(os, w, h)
                Gif.frame(os, w, h, idx, 10)
                Gif.frame(os, w, h, idx.reversedArray(), 10)
                os.write(0x3B)
            }
        }
    }
}
