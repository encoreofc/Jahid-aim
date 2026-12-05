package com.guy.carromaid

import android.graphics.Bitmap
import android.graphics.Color
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.roundToInt

data class Detection(val coins: List<Coin>, val strikerX: Double?, val strikerAny: P? = null)

data class Params(
    val edgeThr: Int = Geo.EDGE_THR,
    val coinMinVotes: Int = Geo.COIN_MIN_VOTES,
    val strikerMinVotes: Int = Geo.STRIKER_MIN_VOTES,
)

/**
 * Fixed-radius Hough circle voting on the board region. Thresholds are untuned (see Geo and Params).
 * Red is accepted only near the board center (queen start); red elsewhere is board marking.
 * strikerX is set only when the striker is within 30 px of the baseline; strikerAny is anywhere in the ROI.
 */
object Detector {
    private class Peak(val x: Int, val y: Int, val votes: Int)
    private class Frame(val px: IntArray, val gray: IntArray, val w: Int, val h: Int)

    private fun frame(bmp: Bitmap): Frame {
        val w = Geo.ROI_X1 - Geo.ROI_X0
        val h = Geo.ROI_Y1 - Geo.ROI_Y0
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, Geo.ROI_X0, Geo.ROI_Y0, w, h)
        val gray = IntArray(w * h) {
            val c = px[it]
            (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000
        }
        return Frame(px, gray, w, h)
    }

    fun detect(bmp: Bitmap, params: Params = Params(), log: ((String) -> Unit)? = null): Detection {
        val f = frame(bmp)
        val coinPeaks = hough(f, Geo.COIN_R, params.edgeThr, params.coinMinVotes)
        val strikerPeaks = hough(f, Geo.STRIKER_R, params.edgeThr, params.strikerMinVotes)
        val lo = (Geo.BASELINE_Y - 30 - Geo.ROI_Y0).toInt()
        val hi = (Geo.BASELINE_Y + 30 - Geo.ROI_Y0).toInt()
        fun toP(p: Peak) = P((p.x + Geo.ROI_X0).toDouble(), (p.y + Geo.ROI_Y0).toDouble())
        val any = strikerPeaks.firstOrNull()?.let { toP(it) }
        val base = strikerPeaks.firstOrNull { it.y in lo..hi }?.let { toP(it) }
        log?.invoke("params,edge=${params.edgeThr},coinVotes=${params.coinMinVotes},strikerVotes=${params.strikerMinVotes}")
        log?.invoke("striker_any,x=${any?.x},y=${any?.y},votes=${strikerPeaks.firstOrNull()?.votes}")
        log?.invoke("striker_baseline,x=${base?.x},y=${base?.y}")

        val coins = ArrayList<Coin>()
        for (p in coinPeaks) {
            val pt = toP(p)
            val hsv = meanHsv(f, p.x, p.y, Geo.COIN_R.toInt())
            val cls = hsv?.let { classify(it) }
            val nearCenter = hypot(pt.x - Geo.CENTER.x, pt.y - Geo.CENTER.y) <= 90
            // Opponent coins carry avatar pictures, so their average color is unreliable: anything that is
            // not clearly black/white/blue (and not the queen at the center) is kept as OTHER, a blocker only.
            val emb = embFraction(f, p.x, p.y, Geo.COIN_R.toInt())
            val color = when (cls) {
                CoinColor.BLACK -> if (emb > Geo.EMBLEM_FRAC) CoinColor.OTHER else CoinColor.BLACK
                CoinColor.WHITE, CoinColor.BLUE -> cls
                CoinColor.RED -> if (nearCenter) CoinColor.RED else CoinColor.OTHER
                else -> CoinColor.OTHER
            }
            val status = when {
                Geo.POCKETS.any { hypot(pt.x - it.x, pt.y - it.y) < 44 } -> "near_pocket"
                any != null && hypot(pt.x - any.x, pt.y - any.y) < 30 -> "near_striker"
                else -> "kept"
            }
            log?.invoke(
                "coin,%.0f,%.0f,votes=%d,hsv=%.0f/%.2f/%.2f,emb=%.3f,%s,%s".format(
                    Locale.US, pt.x, pt.y, p.votes,
                    hsv?.get(0) ?: -1f, hsv?.get(1) ?: -1f, hsv?.get(2) ?: -1f, emb, color, status,
                ),
            )
            if (status == "kept") coins.add(Coin(pt.x, pt.y, color))
        }
        return Detection(coins, base?.x, any)
    }

    /** Dark pocket discs (r~30). For comparing against Geo.POCKETS. */
    fun findPockets(bmp: Bitmap, edgeThr: Int = Geo.EDGE_THR, minVotes: Int = 80): List<P> {
        val f = frame(bmp)
        return hough(f, 30.0, edgeThr, minVotes)
            .map { P((it.x + Geo.ROI_X0).toDouble(), (it.y + Geo.ROI_Y0).toDouble()) }
    }

    /** Share of bright pixels inside the coin; plain dark coins stay near 0, emblem coins do not. */
    private fun embFraction(f: Frame, cx: Int, cy: Int, r: Int): Double {
        val rr = (r * 0.75).toInt().coerceAtLeast(4)
        var n = 0
        var bright = 0
        for (dy in -rr..rr) for (dx in -rr..rr) {
            if (dx * dx + dy * dy > rr * rr) continue
            val x = cx + dx
            val y = cy + dy
            if (x < 0 || y < 0 || x >= f.w || y >= f.h) continue
            n++
            if (f.gray[y * f.w + x] > Geo.EMBLEM_GRAY) bright++
        }
        return if (n == 0) 0.0 else bright.toDouble() / n
    }

    private fun meanHsv(f: Frame, cx: Int, cy: Int, r: Int): FloatArray? {
        val rr = (r * 0.5).toInt().coerceAtLeast(3)
        var sr = 0L; var sg = 0L; var sb = 0L; var n = 0
        for (dy in -rr..rr) for (dx in -rr..rr) {
            if (dx * dx + dy * dy > rr * rr) continue
            val x = cx + dx
            val y = cy + dy
            if (x < 0 || y < 0 || x >= f.w || y >= f.h) continue
            val c = f.px[y * f.w + x]
            sr += Color.red(c); sg += Color.green(c); sb += Color.blue(c); n++
        }
        if (n == 0) return null
        val hsv = FloatArray(3)
        Color.RGBToHSV((sr / n).toInt(), (sg / n).toInt(), (sb / n).toInt(), hsv)
        return hsv
    }

    private fun classify(hsv: FloatArray): CoinColor? {
        val hue = hsv[0]; val s = hsv[1]; val v = hsv[2]
        return when {
            hue in 190f..260f && s > 0.45f && v > 0.2f -> CoinColor.BLUE
            v < 0.35f -> CoinColor.BLACK
            (hue < 20f || hue > 330f) && s > 0.47f -> CoinColor.RED
            s < 0.27f && v > 0.59f -> CoinColor.WHITE
            else -> null
        }
    }

    private fun hough(f: Frame, radius: Double, edgeThr: Int, minVotes: Int): List<Peak> {
        val w = f.w
        val h = f.h
        val gray = f.gray
        val acc = IntArray(w * h)
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val i = y * w + x
                val gx = -gray[i - w - 1] + gray[i - w + 1] - 2 * gray[i - 1] + 2 * gray[i + 1] -
                    gray[i + w - 1] + gray[i + w + 1]
                val gy = -gray[i - w - 1] - 2 * gray[i - w] - gray[i - w + 1] +
                    gray[i + w - 1] + 2 * gray[i + w] + gray[i + w + 1]
                val mag = hypot(gx.toDouble(), gy.toDouble())
                if (mag < edgeThr) continue
                val ux = gx / mag
                val uy = gy / mag
                for (s in intArrayOf(-1, 1)) {
                    val cx = (x + s * radius * ux).roundToInt()
                    val cy = (y + s * radius * uy).roundToInt()
                    if (cx in 0 until w && cy in 0 until h) acc[cy * w + cx]++
                }
            }
        }
        val cands = ArrayList<Peak>()
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            var sum = 0
            for (dy in -1..1) for (dx in -1..1) sum += acc[(y + dy) * w + x + dx]
            if (sum >= minVotes) cands.add(Peak(x, y, sum))
        }
        cands.sortByDescending { it.votes }
        val kept = ArrayList<Peak>()
        for (c in cands) {
            if (kept.none { hypot((it.x - c.x).toDouble(), (it.y - c.y).toDouble()) < 22 }) kept.add(c)
            if (kept.size >= 60) break
        }
        return kept
    }
}
