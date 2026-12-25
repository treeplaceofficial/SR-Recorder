package com.zenkai.recorder.rec.engine

import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Display
import com.zenkai.recorder.core.Prefs
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Turns the settings into the sizes of one recording: the video, and the screen picture it is made from.
 * The screens, the summary line and the recording service all ask here, so they always agree.
 */
object Quality {
    /** Picture shapes, width:height. 0 is the screen's own shape, the last one the person's own size. */
    val ASPECTS: List<Pair<Int, Int>> = listOf(
        0 to 0, 9 to 16, 16 to 9, 3 to 4, 4 to 3, 1 to 1, 4 to 5, 2 to 3, 3 to 2, 9 to 21, 21 to 9, 1 to 2, 2 to 1, -1 to -1,
    )
    val CUSTOM = ASPECTS.lastIndex

    /** Short sides offered; 0 is the screen's own. */
    val SHORT_SIDES = listOf(0, 2160, 1440, 1080, 900, 720, 540, 480, 360, 240)

    data class Plan(
        /** The video file's size before the encoder adjusts it. */
        val outW: Int, val outH: Int,
        /** The picture taken from the screen. */
        val srcW: Int, val srcH: Int,
        /** Another shape than the screen: cut the edges, or keep all with bars. */
        val crop: Boolean,
        /** The screen picture is drawn again (other shape or a watermark), not passed straight on. */
        val compose: Boolean,
        /** The video type: H.264, H.265 or AV1. */
        val mime: String,
        val screenHz: Int,
    ) {
        val upscaled get() = min(outW, outH) > min(srcW, srcH) + 2
        /** A more efficient type than H.264 (H.265 or AV1): less bitrate for the same picture. */
        val hevc get() = mime != android.media.MediaFormat.MIMETYPE_VIDEO_AVC
    }

    /** The rates of the screen at the resolution it has now: some screens are faster at a lower one. */
    fun rates(ctx: Context): List<Float> = runCatching {
        val d = ctx.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val now = d.mode
        d.supportedModes.filter { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight }
            .map { it.refreshRate }.ifEmpty { listOf(now.refreshRate) }
    }.getOrDefault(listOf(60f))

    /** The most new frames a second the screen gives; asked anew each time, because it depends on its settings. */
    fun displayHz(ctx: Context, p: Prefs): Int = Rates.ceiling(rates(ctx), p.hzSeen)

    private fun even(v: Double) = max(2, v.roundToInt() and 1.inv())

    /**
     * [sw]×[sh] is the screen as it is held now. [watermark] says whether something is drawn into the video,
     * which needs the picture to be drawn again even when the shape is the screen's.
     */
    fun plan(ctx: Context, p: Prefs, sw: Int, sh: Int, watermark: Boolean): Plan {
        val hz = displayHz(ctx, p)
        val a = ASPECTS.getOrElse(p.aspect) { ASPECTS[0] }
        val (ow, oh) = size(p, sw, sh)
        val sameShape = abs(ow.toDouble() / oh - sw.toDouble() / sh) < 0.01 ||
            (a.first == 0 && p.aspect != CUSTOM) // the screen's shape, turned as asked: the system fits it as before
        val compose = !sameShape || watermark
        val crop = p.fit == 0
        val (srcW, srcH) = if (!compose || sameShape) {
            ow to oh
        } else {
            // The screen picture at the size the video needs from it, never larger than the screen.
            val k = if (crop) max(ow.toDouble() / sw, oh.toDouble() / sh) else min(ow.toDouble() / sw, oh.toDouble() / sh)
            val kk = min(k, 1.0)
            even(sw * kk) to even(sh * kk)
        }
        val mime = when {
            // Auto keeps to H.265 or H.264: every app opens those.
            p.codecAuto -> if (Encoders.bestHevc(ow, oh)) android.media.MediaFormat.MIMETYPE_VIDEO_HEVC else android.media.MediaFormat.MIMETYPE_VIDEO_AVC
            p.av1 && Encoders.av1() -> Encoders.AV1
            p.hevc -> android.media.MediaFormat.MIMETYPE_VIDEO_HEVC
            else -> android.media.MediaFormat.MIMETYPE_VIDEO_AVC
        }
        return Plan(ow, oh, srcW, srcH, crop, compose, mime, hz)
    }

    /** The video's width and height for these settings on a [sw]×[sh] screen. */
    fun size(p: Prefs, sw: Int, sh: Int): Pair<Int, Int> {
        val a = ASPECTS.getOrElse(p.aspect) { ASPECTS[0] }
        val screenShort = min(sw, sh)
        return when {
            p.aspect == CUSTOM -> (p.customW.coerceIn(128, 8192) and 1.inv()) to (p.customH.coerceIn(128, 8192) and 1.inv())
            a.first == 0 -> Geometry.target(sw, sh, p.orientation, p.resolution).let { t ->
                val ts = min(t.w, t.h)
                // Above the screen's own size: enlarged (sharper after upload where sites keep more bits for 4K).
                if (p.resolution > ts) { val k = p.resolution.toDouble() / ts; even(t.w * k) to even(t.h * k) } else t.w to t.h
            }
            else -> {
                val short = if (p.resolution > 0) p.resolution else screenShort
                val r = a.first.toDouble() / a.second
                if (r <= 1.0) even(short.toDouble()) to even(short / r) else even(short * r) to even(short.toDouble())
            }
        }
    }

    /**
     * Frames a second asked of the encoder: 0 in the settings means the screen's highest rate,
     * lowered to what the encoder test measured on this phone, if it measured less.
     */
    fun fps(p: Prefs, hz: Int, plan: Plan? = null, encoder: String? = null): Int {
        // A rate saved on a faster screen counts as the most this one gives.
        if (p.fps > 0) return min(p.fps, hz)
        if (plan != null && encoder != null && p.testFps > 0 && p.testSig == sig(encoder, plan.outW, plan.outH, hz)) {
            if (p.testFps >= hz * 0.9) return hz
            val held = Rates.USUAL.lastOrNull { it <= p.testFps * 1.05 && it >= 24 } ?: 30
            return minOf(hz, held)
        }
        // The phone check knows the other sizes and codecs too.
        if (plan != null) PhoneTest.of(p, hz).top(plan.mime, plan.outW, plan.outH, listOf(hz) + Rates.USUAL.filter { it in 24 until hz })?.let { return it }
        return hz
    }

    /** For which settings, on which system, a rung of the ladder was remembered. */
    fun rungSig(plan: Plan, p: Prefs) = "${android.os.Build.FINGERPRINT}|${plan.mime}|${min(plan.outW, plan.outH)}x${max(plan.outW, plan.outH)}|${p.fps}|${p.bitrate}|${p.bitrateMode}|${p.cfr}"

    /** "1080p": the short side, as people say it. */
    fun label(w: Int, h: Int) = "${min(w, h)}p"

    /** Which test result belongs to which phone, encoder and size (a system update tests again). */
    fun sig(encoder: String, w: Int, h: Int, hz: Int) = "${android.os.Build.FINGERPRINT}|$encoder|${w}x$h@$hz"
}
