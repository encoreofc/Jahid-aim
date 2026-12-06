package com.theguy.jahidaim

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import kotlin.math.min

/**
 * A small always-on-top drag pad. Touching it does not touch the game —
 * this view's own window is the only touchable one; the full-screen draw
 * layer underneath stays FLAG_NOT_TOUCHABLE so real game input still passes
 * through everywhere else. Reports a direction vector (not a screen
 * position) so the caller can anchor the predicted line at the striker's
 * real screen position instead of at wherever this pad happens to sit.
 */
class JoystickView(context: Context) : View(context) {

    var onVector: ((dx: Float, dy: Float) -> Unit)? = null
    var onRelease: (() -> Unit)? = null

    private var originX = 0f
    private var originY = 0f
    private var active = false
    private var curX = 0f
    private var curY = 0f

    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(90, 255, 255, 255)
        style = Paint.Style.FILL
    }
    private val stickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(200, 255, 80, 80)
        style = Paint.Style.FILL
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                originX = event.x; originY = event.y
                curX = event.x; curY = event.y
                active = true
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                if (!active) return true
                curX = event.x; curY = event.y
                val dx = curX - originX
                val dy = curY - originY
                if (dx != 0f || dy != 0f) onVector?.invoke(dx, dy)
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                active = false
                onRelease?.invoke()
                invalidate()
            }
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val baseR = min(width, height) / 2f - 4f
        // Base follows the touch origin while dragging, so the drawn vector matches onVector.
        val bx = if (active) originX else cx
        val by = if (active) originY else cy
        canvas.drawCircle(bx, by, baseR, basePaint)
        val sx = if (active) curX else cx
        val sy = if (active) curY else cy
        canvas.drawCircle(sx, sy, baseR / 3f, stickPaint)
    }
}
