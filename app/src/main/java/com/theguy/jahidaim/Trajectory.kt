package com.theguy.jahidaim

import kotlin.math.hypot
import kotlin.math.sqrt

data class Vec(val x: Double, val y: Double) {
    operator fun plus(o: Vec) = Vec(x + o.x, y + o.y)
    operator fun minus(o: Vec) = Vec(x - o.x, y - o.y)
    operator fun times(k: Double) = Vec(x * k, y * k)
    fun dot(o: Vec) = x * o.x + y * o.y
    fun len() = hypot(x, y)
    fun unit(): Vec {
        val l = len()
        require(l > 1e-9) { "cannot normalize a near-zero vector" }
        return Vec(x / l, y / l)
    }
}

/** Playable rectangle in screen pixels, y grows downward. Values come from the device's own screen, not the game's memory. */
data class Board(val left: Double, val top: Double, val right: Double, val bottom: Double)

enum class SegKind { STRIKER, COIN }
data class Segment(val a: Vec, val b: Vec, val kind: SegKind)

private fun wallHit(p: Vec, d: Vec, bd: Board, r: Double): Pair<Double, Vec>? {
    var best: Pair<Double, Vec>? = null
    fun take(t: Double, n: Vec) { if (t > 1e-6 && (best == null || t < best!!.first)) best = t to n }
    if (d.x > 1e-9) take((bd.right - r - p.x) / d.x, Vec(-1.0, 0.0))
    if (d.x < -1e-9) take((bd.left + r - p.x) / d.x, Vec(1.0, 0.0))
    if (d.y > 1e-9) take((bd.bottom - r - p.y) / d.y, Vec(0.0, -1.0))
    if (d.y < -1e-9) take((bd.top + r - p.y) / d.y, Vec(0.0, 1.0))
    return best
}

private fun circleHit(p: Vec, d: Vec, c: Vec, rr: Double): Double? {
    val m = p - c
    val b = m.dot(d)
    val disc = b * b - (m.dot(m) - rr * rr)
    if (disc < 0) return null
    val t = -b - sqrt(disc)
    return if (t > 1e-6) t else null
}

/**
 * Traces the striker from [start] along [dir]. Bounces off walls up to [maxBounces];
 * stops at the first coin and also returns the coin's departure path.
 * Contact distance is strikerR + coinR. Friction and spin are not modelled —
 * this is a straight-line/elastic-bounce approximation only.
 */
fun trace(
    start: Vec, dir: Vec, coins: List<Vec>, board: Board,
    strikerR: Double, coinR: Double, maxBounces: Int = 3
): List<Segment> {
    require(strikerR > 0 && coinR > 0 && maxBounces in 0..8)
    val out = ArrayList<Segment>()
    var p = start
    var d = dir.unit()
    for (i in 0..maxBounces) {
        val wall = wallHit(p, d, board, strikerR)
        var hitT: Double? = null
        var hitCoin: Vec? = null
        for (c in coins) {
            val t = circleHit(p, d, c, strikerR + coinR) ?: continue
            if (hitT == null || t < hitT) { hitT = t; hitCoin = c }
        }
        if (hitT != null && (wall == null || hitT < wall.first)) {
            val contact = p + d * hitT
            out += Segment(p, contact, SegKind.STRIKER)
            val coinDir = (hitCoin!! - contact).unit()
            val cw = wallHit(hitCoin, coinDir, board, coinR)
            val end = hitCoin + coinDir * (cw?.first ?: 0.0)
            out += Segment(hitCoin, end, SegKind.COIN)
            return out
        }
        if (wall == null) return out
        val hit = p + d * wall.first
        out += Segment(p, hit, SegKind.STRIKER)
        d = d - wall.second * (2.0 * d.dot(wall.second))
        p = hit
    }
    return out
}
