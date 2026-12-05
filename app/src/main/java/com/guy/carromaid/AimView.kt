package com.guy.carromaid

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View

class AimView(ctx: Context) : View(ctx) {
    private var coins: List<Coin> = emptyList()
    private var shot: Shot? = null
    var enabledLines = true

    private fun paint(color: Int, w: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color; style = Paint.Style.STROKE; strokeWidth = w
    }
    private val pocketPaint = paint(Color.RED, 3f)
    private val coinPaint = paint(Color.GREEN, 3f)
    private val strikerLine = paint(Color.YELLOW, 4f)
    private val coinLine = paint(Color.MAGENTA, 4f)

    fun show(coins: List<Coin>, shot: Shot?) {
        this.coins = coins; this.shot = shot; invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (!enabledLines) return
        val loc = IntArray(2)
        getLocationOnScreen(loc)
        canvas.translate(-loc[0].toFloat(), -loc[1].toFloat())
        // pockets are always drawn as an alignment check against the real board
        for (p in Geo.POCKETS) canvas.drawCircle(p.x.toFloat(), p.y.toFloat(), 30f, pocketPaint)
        for (c in coins) canvas.drawCircle(c.x.toFloat(), c.y.toFloat(), Geo.COIN_R.toFloat(), coinPaint)
        val s = shot ?: return
        val t = coins[s.target]
        canvas.drawLine(s.strikerX.toFloat(), s.strikerY.toFloat(), s.ghost.x.toFloat(), s.ghost.y.toFloat(), strikerLine)
        canvas.drawCircle(s.ghost.x.toFloat(), s.ghost.y.toFloat(), Geo.STRIKER_R.toFloat(), strikerLine)
        canvas.drawLine(t.x.toFloat(), t.y.toFloat(), s.pocket.x.toFloat(), s.pocket.y.toFloat(), coinLine)
    }
}
