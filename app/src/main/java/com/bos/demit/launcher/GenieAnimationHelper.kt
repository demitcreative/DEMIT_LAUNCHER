package com.bos.demit.launcher

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator

object GenieAnimationHelper {

    fun animate(
        container: ViewGroup,
        targetView: View,
        anchorView: View,
        opening: Boolean,
        durationMs: Long = 320L,
        onEnd: () -> Unit = {}
    ) {
        val w = targetView.width
        val h = targetView.height
        if (w <= 0 || h <= 0) {
            targetView.visibility = if (opening) View.VISIBLE else View.GONE
            targetView.alpha = if (opening) 1f else 0f
            onEnd()
            return
        }

        val bmp = try {
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            val prevAlpha = targetView.alpha
            val prevVis = targetView.visibility
            targetView.visibility = View.VISIBLE
            targetView.alpha = 1f
            targetView.draw(c)
            targetView.alpha = prevAlpha
            targetView.visibility = prevVis
            b
        } catch (_: Throwable) {
            targetView.visibility = if (opening) View.VISIBLE else View.GONE
            targetView.alpha = if (opening) 1f else 0f
            onEnd()
            return
        }

        val locPanel = IntArray(2)
        targetView.getLocationOnScreen(locPanel)
        val startX = locPanel[0].toFloat()
        val startY = locPanel[1].toFloat()

        val locAnchor = IntArray(2)
        anchorView.getLocationOnScreen(locAnchor)
        val anchorCx = locAnchor[0] + anchorView.width / 2f
        val anchorCy = locAnchor[1] + anchorView.height / 2f

        val cols = 12
        val rows = 16
        val verts = FloatArray((cols + 1) * (rows + 1) * 2)
        val density = container.resources.displayMetrics.density
        val mouthH = 6f * density
        val screenCenter = container.resources.displayMetrics.widthPixels * 0.5f
        val anchorOnLeft = anchorCx < screenCenter

        var finished = false
        val overlayView = object : View(container.context) {
            var progress = if (opening) 1f else 0f
            init {
                setLayerType(LAYER_TYPE_HARDWARE, null)
            }
            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                val t = progress.coerceIn(0f, 1f)
                val locOverlay = IntArray(2)
                getLocationOnScreen(locOverlay)
                val ox = locOverlay[0].toFloat()
                val oy = locOverlay[1].toFloat()

                val pLeft = startX - ox
                val pTop = startY - oy
                val gCx = anchorCx - ox
                val gCy = anchorCy - oy
                val pCenterY = pTop + h * 0.5f

                var idx = 0
                for (r in 0..rows) {
                    val v = r.toFloat() / rows
                    val ny = (v - 0.5f) * 2f
                    for (c in 0..cols) {
                        val u = c.toFloat() / cols
                        val srcX = pLeft + u * w
                        val distU = if (anchorOnLeft) u else (1f - u)

                        val funnelPhase = ((t * 1.8f) - distU * 0.85f).coerceIn(0f, 1f)
                        val funnelEase = funnelPhase * funnelPhase * (3f - 2f * funnelPhase)

                        val pullPhase = ((t * 1.6f) - distU * 0.6f).coerceIn(0f, 1f)
                        val pullEase = pullPhase * pullPhase * (3f - 2f * pullPhase)

                        val drawX = srcX + (gCx - srcX) * pullEase
                        val curCenterY = pCenterY + (gCy - pCenterY) * funnelEase
                        val curHalfH = (h * 0.5f) * (1f - funnelEase) + (mouthH * 0.5f) * funnelEase
                        val drawY = curCenterY + ny * curHalfH

                        verts[idx++] = drawX
                        verts[idx++] = drawY
                    }
                }
                try {
                    canvas.drawBitmapMesh(bmp, cols, rows, verts, 0, null, 0, null)
                } catch (_: Throwable) {}
            }
        }

        // Sembunyikan targetView selama animasi Genie berjalan
        targetView.alpha = 0f
        targetView.visibility = View.VISIBLE

        container.addView(
            overlayView,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        val startVal = if (opening) 1f else 0f
        val endVal = if (opening) 0f else 1f
        val anim = ValueAnimator.ofFloat(startVal, endVal).apply {
            duration = durationMs
            interpolator = DecelerateInterpolator(1.35f)
            addUpdateListener { va ->
                overlayView.progress = va.animatedValue as Float
                overlayView.invalidate()
            }
        }

        anim.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                if (finished) return
                finished = true
                // Anti-kedip: tampilkan targetView DULU baru hapus overlayView
                if (opening) {
                    targetView.alpha = 1f
                    targetView.visibility = View.VISIBLE
                } else {
                    targetView.alpha = 0f
                    targetView.visibility = View.GONE
                }
                overlayView.post {
                    try { container.removeView(overlayView) } catch (_: Throwable) {}
                    try { bmp.recycle() } catch (_: Throwable) {}
                }
                onEnd()
            }
        })
        anim.start()
    }
}
