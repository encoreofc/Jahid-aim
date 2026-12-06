package com.guy.carromaid

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.hypot

/**
 * One START/STOP recording session. Never shoots. Every cycle: capture, detect, solve, log one CSV row;
 * save a frame + per-circle log when the board or striker state changes.
 */
object Session {
    /** OWN comes from the score-bar icon match; the color rules are only the fallback. */
    fun isOwn(c: Coin, own: CoinColor?): Boolean =
        c.color == CoinColor.OWN ||
            (own != null && (c.color == own || (own == CoinColor.WHITE && c.color == CoinColor.BLUE)))

    private fun stamp() = SimpleDateFormat("MMdd_HHmmss", Locale.US).format(Date())

    private fun num(v: Double?) = if (v == null) "none" else "%.1f".format(Locale.US, v)

    // Tolerant: the game's own aim dots can make one coin flicker in or out between captures.
    private fun coinsStill(a: Detection, b: Detection): Boolean {
        val small = if (a.coins.size <= b.coins.size) a.coins else b.coins
        val big = if (a.coins.size <= b.coins.size) b.coins else a.coins
        if (big.size - small.size > 2) return false
        return small.all { c -> big.any { hypot(it.x - c.x, it.y - c.y) < 2.0 } }
    }

    private fun samePos(a: Detection, b: Detection): Boolean {
        val sa = a.strikerAny
        val sb = b.strikerAny
        if ((sa == null) != (sb == null)) return false
        if (sa != null && sb != null && hypot(sa.x - sb.x, sa.y - sb.y) > 1.5) return false
        return a.coins.size == b.coins.size &&
            a.coins.all { c -> b.coins.any { hypot(it.x - c.x, it.y - c.y) < 1.5 } }
    }

    suspend fun run(
        ctx: Context,
        own: CoinColor?,
        grab: suspend () -> Bitmap?,
        hideLines: (Boolean) -> Unit,
        show: (Detection, Shot?) -> Unit,
        say: (String) -> Unit,
    ) {
        val id = stamp()
        val dir = Lab.dir(ctx)
        val csv = File(dir, "sess_$id.csv")
        csv.writeText(
            "t_ms,striker_x,striker_y,on_baseline,black,white,red,blue,other,own_n,hud_ok,changed,still," +
                "shot_striker_x,shot_aim_x,shot_aim_y,shot_pocket,shot_target,grab_ms,detect_ms,solve_ms\n",
        )
        val t0 = SystemClock.elapsedRealtime()
        var prev: Detection? = null
        var prevOn: Boolean? = null
        var prevCount = -1
        var saved = 0
        var cycle = 0
        var fails = 0
        while (true) {
            hideLines(true)
            delay(120)
            val tg = SystemClock.elapsedRealtime()
            val b = grab()
            val grabMs = SystemClock.elapsedRealtime() - tg
            hideLines(false)
            if (b == null) {
                fails++
                say("capture failing ($fails)")
                delay(2000)
                continue
            }
            val lines = ArrayList<String>()
            val td = SystemClock.elapsedRealtime()
            val det = withContext(Dispatchers.Default) { Detector.detect(b, Params()) { lines.add(it) } }
            val detectMs = SystemClock.elapsedRealtime() - td
            val targets = det.coins.indices.filter { isOwn(det.coins[it], own) }
            val on = det.strikerX != null
            val still = prev?.let { coinsStill(it, det) } ?: false
            val ts = SystemClock.elapsedRealtime()
            // Draw a shot only on our turn (striker on our baseline) and when the coins stopped moving.
            val shot = if (!on || !still || targets.isEmpty()) null
            else withContext(Dispatchers.Default) { Solver.bestShot(det.coins, targets) }
            val solveMs = SystemClock.elapsedRealtime() - ts
            if (still) show(det, shot) else show(Detection(emptyList(), null), null)

            val changed = prev?.let { !samePos(it, det) } ?: true
            val t = SystemClock.elapsedRealtime() - t0
            csv.appendText(
                "$t,${num(det.strikerAny?.x)},${num(det.strikerAny?.y)},$on," +
                    "${det.coins.count { it.color == CoinColor.BLACK }},${det.coins.count { it.color == CoinColor.WHITE }}," +
                    "${det.coins.count { it.color == CoinColor.RED }},${det.coins.count { it.color == CoinColor.BLUE }}," +
                    "${det.coins.count { it.color == CoinColor.OTHER }},${targets.size},${det.hudOk},$changed,$still," +
                    "${num(shot?.strikerX)},${num(shot?.aimX)},${num(shot?.aimY)}," +
                    "${shot?.let { "%.0f:%.0f".format(Locale.US, it.pocket.x, it.pocket.y) } ?: "none"}," +
                    "${shot?.let { val c = det.coins[it.target]; "%.0f:%.0f".format(Locale.US, c.x, c.y) } ?: "none"}," +
                    "$grabMs,$detectMs,$solveMs\n",
            )
            val event = prevOn != on || prevCount != det.coins.size || cycle % 15 == 0
            if (event && saved < 120) {
                val ev = "ev_${id}_c$cycle"
                File(dir, "$ev.txt").writeText(lines.joinToString("\n"))
                File(dir, "$ev.jpg").outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 80, it) }
                saved++
            }
            prev = det; prevOn = on; prevCount = det.coins.size
            cycle++
            say("recording: $cycle cycles, coins=${det.coins.size}, own=${targets.size}, " + (if (on) "your turn" else "waiting"))
            delay(1000)
        }
    }
}
