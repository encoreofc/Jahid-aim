package com.guy.carromaid

import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

enum class CoinColor { BLACK, WHITE, RED, BLUE, OTHER, OWN }

data class Coin(val x: Double, val y: Double, val color: CoinColor)

data class Shot(
    val strikerX: Double,
    val strikerY: Double,
    val aimX: Double,
    val aimY: Double,
    val target: Int,
    val pocket: P,
    val ghost: P,
    val score: Double,
)

/** Straight-line ghost-ball model only: no friction, no cushion bounces. Screen px, y down. */
object Solver {
    private fun norm(dx: Double, dy: Double): P? {
        val l = hypot(dx, dy)
        return if (l > 1e-9) P(dx / l, dy / l) else null
    }

    private fun segDist(px: Double, py: Double, ax: Double, ay: Double, bx: Double, by: Double): Double {
        val abx = bx - ax
        val aby = by - ay
        val d = abx * abx + aby * aby
        val t = if (d < 1e-12) 0.0 else max(0.0, min(1.0, ((px - ax) * abx + (py - ay) * aby) / d))
        return hypot(px - (ax + abx * t), py - (ay + aby * t))
    }

    private fun clear(
        coins: List<Coin>, skip: Int,
        ax: Double, ay: Double, bx: Double, by: Double, r: Double,
    ): Boolean = coins.indices.all { i ->
        i == skip || segDist(coins[i].x, coins[i].y, ax, ay, bx, by) >= r + Geo.COIN_R + Geo.MARGIN
    }

    fun bestShot(coins: List<Coin>, targets: List<Int>, samples: Int = 25): Shot? {
        require(samples in 2..200)
        val cosLim = cos(Math.toRadians(Geo.MAX_CUT_DEG))
        val minX = Geo.POCKETS.minOf { it.x }
        val maxX = Geo.POCKETS.maxOf { it.x }
        val minY = Geo.POCKETS.minOf { it.y }
        val maxY = Geo.POCKETS.maxOf { it.y }
        var best: Shot? = null
        for (ti in targets) {
            val c = coins[ti]
            for (pk in Geo.POCKETS) {
                val dir = norm(pk.x - c.x, pk.y - c.y) ?: continue // direction the coin must travel
                val gx = c.x - dir.x * (Geo.COIN_R + Geo.STRIKER_R)
                val gy = c.y - dir.y * (Geo.COIN_R + Geo.STRIKER_R)
                if (gx <= minX || gx >= maxX || gy <= minY || gy >= maxY) continue
                if (!clear(coins, ti, c.x, c.y, pk.x, pk.y, Geo.COIN_R)) continue
                for (s in 0 until samples) {
                    val sx = Geo.BASE_X_MIN + (Geo.BASE_X_MAX - Geo.BASE_X_MIN) * s / (samples - 1)
                    val sy = Geo.BASELINE_Y
                    if (coins.any { hypot(it.x - sx, it.y - sy) < Geo.STRIKER_R + Geo.COIN_R + 1 }) continue
                    val aim = norm(gx - sx, gy - sy) ?: continue
                    if (aim.x * dir.x + aim.y * dir.y < cosLim) continue
                    if (!clear(coins, ti, sx, sy, gx, gy, Geo.STRIKER_R)) continue
                    val score = hypot(gx - sx, gy - sy) + 0.5 * hypot(pk.x - c.x, pk.y - c.y)
                    if (best == null || score < best.score) {
                        best = Shot(sx, sy, aim.x, aim.y, ti, pk, P(gx, gy), score)
                    }
                }
            }
        }
        return best
    }
}
