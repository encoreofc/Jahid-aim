package com.theguy.jahidaim

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager

/**
 * Draws a small cross and lets the user drag its own window around. The
 * service owns the WindowManager.LayoutParams and updates them on drag;
 * this view only reports deltas.
 */
class CrosshairView(
    context: Context,
    private val label: String,
    private val onDrag: (dxPx: Float, dyPx: Float) -> Unit,
) : View(context) {

    private var lastX = 0f
    private var lastY = 0f

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.CYAN
        strokeWidth = 4f
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.CYAN
        textSize = 24f
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                lastX = event.rawX; lastY = event.rawY
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - lastX
                val dy = event.rawY - lastY
                lastX = event.rawX; lastY = event.rawY
                onDrag(dx, dy)
            }
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        canvas.drawLine(cx - 24f, cy, cx + 24f, cy, linePaint)
        canvas.drawLine(cx, cy - 24f, cx, cy + 24f, linePaint)
        canvas.drawText(label, cx + 16f, cy - 16f, textPaint)
    }

    companion object {
        fun defaultLayoutParams(sizePx: Int, startX: Int, startY: Int): WindowManager.LayoutParams {
            val type = android.os.Build.VERSION.SDK_INT.let {
                if (it >= android.os.Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
            }
            return WindowManager.LayoutParams(
                sizePx, sizePx, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                android.graphics.PixelFormat.TRANSLUCENT
            ).apply {
                gravity = android.view.Gravity.TOP or android.view.Gravity.START
                x = startX
                y = startY
            }
        }
    }
}
