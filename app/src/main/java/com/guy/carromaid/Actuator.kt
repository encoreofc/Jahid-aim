package com.guy.carromaid

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs

object Actuator {
    /**
     * 1) slide the striker along the bar to the planned x, 2) pull back opposite to the aim direction.
     * Pull direction is inferred from the screenshots (aim arrow up-left, trail down-right); not yet verified in-game.
     */
    suspend fun fire(shot: Shot, strikerNowX: Double, pullPx: Float) {
        val tx = shot.strikerX
        require(tx in Geo.BAR_X_MIN..Geo.BAR_X_MAX) { "planned striker x outside bar range" }
        withContext(Dispatchers.IO) {
            if (abs(tx - strikerNowX) > 2) {
                Root.swipe(strikerNowX, Geo.BAR_Y, tx, Geo.BAR_Y, 400)
            }
        }
        delay(500)
        withContext(Dispatchers.IO) {
            Root.swipe(
                tx, Geo.BASELINE_Y,
                tx - shot.aimX * pullPx, Geo.BASELINE_Y - shot.aimY * pullPx, 300,
            )
        }
    }
}
