package com.guy.carromaid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.hypot

class SolverTest {
    private val coin = Coin(359.0, 817.0, CoinColor.WHITE)

    @Test fun noTargetsGivesNoShot() = assertNull(Solver.bestShot(listOf(coin), emptyList()))

    @Test fun ghostCoinPocketAreCollinear() {
        val s = Solver.bestShot(listOf(coin), listOf(0))
        assertNotNull(s)
        s!!
        val a = hypot(coin.x - s.ghost.x, coin.y - s.ghost.y)
        assertEquals(Geo.COIN_R + Geo.STRIKER_R, a, 1e-6)
        val ux = (coin.x - s.ghost.x) / a
        val uy = (coin.y - s.ghost.y) / a
        val l = hypot(s.pocket.x - coin.x, s.pocket.y - coin.y)
        assertEquals(ux, (s.pocket.x - coin.x) / l, 1e-6)
        assertEquals(uy, (s.pocket.y - coin.y) / l, 1e-6)
    }

    @Test fun blockerOnCoinToPocketLineRejectsThatPocket() {
        val s1 = Solver.bestShot(listOf(coin), listOf(0))!!
        val blocker = Coin((coin.x + s1.pocket.x) / 2, (coin.y + s1.pocket.y) / 2, CoinColor.BLACK)
        val s2 = Solver.bestShot(listOf(coin, blocker), listOf(0))
        if (s2 != null) assertNotEquals(s1.pocket, s2.pocket)
    }
}
