package com.guy.carromaid

import android.graphics.Bitmap
import android.graphics.Color
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class Detection(
    val coins: List<Coin>,
    val strikerX: Double?,
    val strikerAny: P? = null,
    val hudOk: Boolean = false,
)

data class Params(
    val edgeThr: Int = Geo.EDGE_THR,
    val coinMinVotes: Int = Geo.COIN_MIN_VOTES,
    val strikerMinVotes: Int = Geo.STRIKER_MIN_VOTES,
)

/**
 * Fixed-radius Hough circle voting on the board region (thresholds untuned, see Geo and Params).
 * Own vs opponent coins: each board coin is matched to the closer of the two score-bar coin icons
 * (left = you, right = opponent), so any skin works. If the icons look alike or cannot be read,
 * it falls back to the older color rules. The red queen near the board center is kept as RED.
 * strikerX is set only when the striker is within 30 px of our baseline; strikerAny is anywhere in the ROI.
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

        val ownSig = sig(bmp, Geo.HUD_OWN_X, Geo.HUD_Y, 10)
        val oppSig = sig(bmp, Geo.HUD_OPP_X, Geo.HUD_Y, 10)
        val sigs = if (ownSig != null && oppSig != null && dist(ownSig, oppSig) > Geo.HUD_MIN_DIST) ownSig to oppSig else null
        log?.invoke(
            "hud,ok=${sigs != null},own=${ownSig?.joinToString("/") { "%.0f".format(Locale.US, it) }}," +
                "opp=${oppSig?.joinToString("/") { "%.0f".format(Locale.US, it) }}",
        )

        val coins = ArrayList<Coin>()
        for (p in coinPeaks) {
            val pt = toP(p)
            val hsv = meanHsv(f, p.x, p.y, Geo.COIN_R.toInt())
            val cls = hsv?.let { classify(it) }
            val emb = embFraction(f, p.x, p.y, Geo.COIN_R.toInt())
            val nearCenter = hypot(pt.x - Geo.CENTER.x, pt.y - Geo.CENTER.y) <= 90
            val color = when {
                cls == CoinColor.RED && nearCenter -> CoinColor.RED
                sigs != null -> {
                    val s = sig(bmp, pt.x.roundToInt(), pt.y.roundToInt(), 10)
                    if (s == null) CoinColor.OTHER
                    else if (dist(s, sigs.first) <= dist(s, sigs.second)) CoinColor.OWN else CoinColor.OTHER
                }
                else -> when (cls) {
                    CoinColor.BLACK -> if (emb > Geo.EMBLEM_FRAC) CoinColor.OTHER else CoinColor.BLACK
                    CoinColor.WHITE, CoinColor.BLUE -> cls
                    else -> CoinColor.OTHER
                }
            }
            val status = when {
                Geo.POCKETS.any { hypot(pt.x - it.x, pt.y - it.y) < 44 } -> "near_pocket"
                base != null && hypot(pt.x - base.x, pt.y - base.y) < 30 -> "near_striker"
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
        return Detection(coins, base?.x, any, sigs != null)
    }

    /** Dark pocket discs (r~30). For comparing against Geo.POCKETS. */
    fun findPockets(bmp: Bitmap, edgeThr: Int = Geo.EDGE_THR, minVotes: Int = 80): List<P> {
        val f = frame(bmp)
        return hough(f, 30.0, edgeThr, minVotes)
            .map { P((it.x + Geo.ROI_X0).toDouble(), (it.y + Geo.ROI_Y0).toDouble()) }
    }

    /** mean R, G, B and a bright-pixel share (x255) over a disc, in full-frame coordinates. */
    private fun sig(bmp: Bitmap, cx: Int, cy: Int, r: Int): DoubleArray? {
        var sr = 0L; var sg = 0L; var sb = 0L; var n = 0; var bright = 0
        for (dy in -r..r) for (dx in -r..r) {
            if (dx * dx + dy * dy > r * r) continue
            val x = cx + dx
            val y = cy + dy
            if (x < 0 || y < 0 || x >= bmp.width || y >= bmp.height) continue
            val c = bmp.getPixel(x, y)
            val rr = Color.red(c); val gg = Color.green(c); val bb = Color.blue(c)
            sr += rr; sg += gg; sb += bb; n++
            if ((rr * 299 + gg * 587 + bb * 114) / 1000 > Geo.EMBLEM_GRAY) bright++
        }
        if (n == 0) return null
        return doubleArrayOf(sr.toDouble() / n, sg.toDouble() / n, sb.toDouble() / n, 255.0 * bright / n)
    }

    private fun dist(a: DoubleArray, b: DoubleArray): Double {
        var s = 0.0
        for (i in a.indices) { val d = a[i] - b[i]; s += d * d }
        return sqrt(s)
    }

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
            (hue < 20f || hue > 330f) && s > 0.47f -> CoinColor.RED
            hue in 190f..260f && s > 0.45f && v > 0.2f -> CoinColor.BLUE
            v < 0.35f -> CoinColor.BLACK
            s < 0.27f && v > 0.59f -> CoinColor.WHITE
            else -> null
        }
    }

    private fun hough(f: Frame, radius: Double, edgeThr: Int, minVotes: Int): List<Peak> {
        val w = f.w
        val h = f.h
        val gray = f.gray
        val acc = IntArray(w * h)
        val thr2 = edgeThr.toLong() * edgeThr
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val i = y * w + x
                val gx = -gray[i - w - 1] + gray[i - w + 1] - 2 * gray[i - 1] + 2 * gray[i + 1] -
                    gray[i + w - 1] + gray[i + w + 1]
                val gy = -gray[i - w - 1] - 2 * gray[i - w] - gray[i - w + 1] +
                    gray[i + w - 1] + 2 * gray[i + w] + gray[i + w + 1]
                val m2 = gx.toLong() * gx + gy.toLong() * gy
                if (m2 < thr2) continue
                val mag = sqrt(m2.toDouble())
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
            if (kept.none { val dx = it.x - c.x; val dy = it.y - c.y; dx * dx + dy * dy < 484 }) kept.add(c)
            if (kept.size >= 60) break
        }
        return kept
    }
}
