package com.srrecorder.app.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Outline
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.srrecorder.app.App
import com.srrecorder.app.R
import com.srrecorder.app.core.Prefs
import kotlinx.coroutines.launch

/**
 * The face camera in a round (or rounded) window over the screen.
 * Drag to move, pinch to resize, double tap to switch cameras.
 */
class FaceCam(
    private val ctx: Context,
    private val owner: LifecycleOwner,
    private val p: Prefs,
    private val onFail: (String) -> Unit,
) {
    private val wm = Overlay.wm(ctx)
    private var side = (minOf(Overlay.screen(ctx).first, Overlay.screen(ctx).second) * p.camPct.coerceIn(10, 70) / 100f).toInt()
    private var front = p.camFront
    private var provider: ProcessCameraProvider? = null
    private var shown = false
    private val preview = PreviewView(ctx).apply {
        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        scaleType = PreviewView.ScaleType.FILL_CENTER
    }
    private val frame = FrameLayout(ctx).apply {
        addView(preview, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        background = Overlay.round(0xFF1F2023.toInt(), 0f)
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) {
                when (p.camShape) { 0 -> o.setOval(0, 0, v.width, v.height); 1 -> o.setRoundRect(0, 0, v.width, v.height, v.width * 0.18f); else -> o.setRect(0, 0, v.width, v.height) }
            }
        }
        alpha = p.camAlpha.coerceIn(0.3f, 1f)
        contentDescription = ctx.getString(R.string.facecam)
    }
    private val lp = Overlay.params(side, side)

    fun show() {
        if (shown) return
        val (sw, sh) = Overlay.screen(ctx)
        lp.x = (p.camX * (sw - side)).toInt().coerceIn(0, (sw - side).coerceAtLeast(0))
        lp.y = (p.camY * (sh - side)).toInt().coerceIn(0, (sh - side).coerceAtLeast(0))
        shown = Overlay.add(wm, frame, lp)
        if (!shown) { onFail(ctx.getString(R.string.need_overlay)); return }
        touch()
        val f = ProcessCameraProvider.getInstance(ctx)
        f.addListener({
            runCatching { provider = f.get(); bind() }.onFailure { onFail(ctx.getString(R.string.err_camera)) }
        }, ContextCompat.getMainExecutor(ctx))
    }

    private fun bind() {
        val pr = provider ?: return
        val pv = Preview.Builder().build().also { it.setSurfaceProvider(preview.surfaceProvider) }
        val want = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        val sel = if (runCatching { pr.hasCamera(want) }.getOrDefault(false)) want
        else if (front) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
        pr.unbindAll()
        pr.bindToLifecycle(owner, sel, pv)
    }

    private fun flip() {
        front = !front
        runCatching { bind() }.onFailure { front = !front; runCatching { bind() } }
        val f = front
        App.app.scope.launch { App.app.settings.update { it.copy(camFront = f) } }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun touch() {
        val short = minOf(Overlay.screen(ctx).first, Overlay.screen(ctx).second)
        val min = short / 10
        val max = short * 7 / 10
        val scale = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                side = (side * d.scaleFactor).toInt().coerceIn(min, max)
                lp.width = side; lp.height = side
                runCatching { wm.updateViewLayout(frame, lp) }
                frame.invalidateOutline()
                return true
            }
        })
        val taps = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean { flip(); return true }
        })
        var dx = 0f; var dy = 0f; var sx = 0; var sy = 0
        frame.setOnTouchListener { _, e ->
            scale.onTouchEvent(e)
            taps.onTouchEvent(e)
            if (scale.isInProgress || e.pointerCount > 1) return@setOnTouchListener true
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { dx = e.rawX; dy = e.rawY; sx = lp.x; sy = lp.y }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = (sx + e.rawX - dx).toInt(); lp.y = (sy + e.rawY - dy).toInt()
                    runCatching { wm.updateViewLayout(frame, lp) }
                }
                MotionEvent.ACTION_UP -> {
                    val (sw, sh) = Overlay.screen(ctx)
                    lp.x = lp.x.coerceIn(0, (sw - side).coerceAtLeast(0)); lp.y = lp.y.coerceIn(0, (sh - side).coerceAtLeast(0))
                    runCatching { wm.updateViewLayout(frame, lp) }
                    val fx = if (sw > side) lp.x.toFloat() / (sw - side) else 0f
                    val fy = if (sh > side) lp.y.toFloat() / (sh - side) else 0f
                    // A pinch changes the size in the settings too, as % of the screen's short side.
                    val pct = (side * 100f / short).toInt().coerceIn(10, 70)
                    App.app.scope.launch { App.app.settings.update { it.copy(camX = fx, camY = fy, camPct = pct) } }
                }
            }
            true
        }
    }

    fun hide() {
        if (!shown) return
        shown = false
        runCatching { provider?.unbindAll() }
        Overlay.remove(wm, frame)
    }
}
