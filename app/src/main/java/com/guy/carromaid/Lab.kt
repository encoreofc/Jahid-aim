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
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Data collection for the values that are still unknown. Everything is written to
 * <externalFilesDir>/lab (on the phone: /sdcard/Android/data/com.guy.carromaid/files/lab).
 * `grab` returns a 720x1604 frame or null.
 */
object Lab {
    fun dir(ctx: Context): File = File(ctx.getExternalFilesDir(null), "lab").also { it.mkdirs() }

    private fun stamp() = SimpleDateFormat("HHmmss_SSS", Locale.US).format(Date())

    private fun saveJpg(bmp: Bitmap, f: File) =
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }

    private fun summary(ctx: Context, line: String) = File(dir(ctx), "summary.csv").appendText(line + "\n")

    private fun p(v: Double?) = if (v == null) "none" else "%.1f".format(Locale.US, v)

    /** Frame + per-circle detection log + threshold sweep + pocket positions. */
    suspend fun dump(ctx: Context, tag: String, grab: suspend () -> Bitmap?): Pair<String, Detection?> {
        val bmp = grab() ?: return "capture failed" to null
        val id = "${tag}_${stamp()}"
        val lines = ArrayList<String>()
        val det = withContext(Dispatchers.Default) { Detector.detect(bmp, Params()) { lines.add(it) } }
        withContext(Dispatchers.Default) {
            val pockets = Detector.findPockets(bmp)
            lines.add("pockets_found," + pockets.joinToString(";") { "%.0f:%.0f".format(Locale.US, it.x, it.y) })
            lines.add("pockets_config," + Geo.POCKETS.joinToString(";") { "%.0f:%.0f".format(Locale.US, it.x, it.y) })
            for (edge in intArrayOf(80, 120, 160)) for (votes in intArrayOf(30, 45, 60)) {
                val d = Detector.detect(bmp, Params(edge, votes, Geo.STRIKER_MIN_VOTES))
                lines.add(
                    "sweep,edge=$edge,coinVotes=$votes,black=${d.coins.count { it.color == CoinColor.BLACK }}," +
                        "white=${d.coins.count { it.color == CoinColor.WHITE }}," +
                        "red=${d.coins.count { it.color == CoinColor.RED }}",
                )
            }
        }
        saveJpg(bmp, File(dir(ctx), "$id.jpg"))
        File(dir(ctx), "$id.txt").writeText(lines.joinToString("\n"))
        summary(ctx, "dump,$id,coins=${det.coins.size},striker_any=${p(det.strikerAny?.x)}:${p(det.strikerAny?.y)}")
        return "saved $id (${det.coins.size} coins)" to det
    }

    /** Does a swipe along the bar move the striker, and does knob x equal striker x? */
    suspend fun slide(ctx: Context, grab: suspend () -> Bitmap?, targetX: Double = 300.0): String {
        val (m0, d0) = dump(ctx, "slide_before", grab)
        val sx = d0?.strikerX ?: return "$m0; striker not detected on baseline"
        withContext(Dispatchers.IO) { Root.swipe(sx, Geo.BAR_Y, targetX, Geo.BAR_Y, 400) }
        delay(800)
        val (_, d1) = dump(ctx, "slide_after", grab)
        summary(ctx, "slide,from=${p(sx)},to=$targetX,after=${p(d1?.strikerAny?.x)},after_y=${p(d1?.strikerAny?.y)}")
        return "slide from ${sx.toInt()} to ${targetX.toInt()}, now ${d1?.strikerAny?.x?.toInt()}"
    }

    private fun same(a: Detection, b: Detection): Boolean {
        val sa = a.strikerAny
        val sb = b.strikerAny
        if ((sa == null) != (sb == null)) return false
        if (sa != null && sb != null && hypot(sa.x - sb.x, sa.y - sb.y) > 1.5) return false
        return a.coins.size == b.coins.size &&
            a.coins.all { c -> b.coins.any { hypot(it.x - c.x, it.y - c.y) < 1.5 } }
    }

    /**
     * Straight pull test: grabs the striker where it is detected (must be on the baseline) and drags
     * `pull` px straight down (same=false) or up (same=true). Logs the striker trace until the board is still.
     * Shows how pull length maps to travel, and whether pulling opposite to the aim is correct.
     */
    suspend fun pull(ctx: Context, grab: suspend () -> Bitmap?, pull: Float, same: Boolean): String {
        val b0 = grab() ?: return "capture failed"
        val d0 = withContext(Dispatchers.Default) { Detector.detect(b0) }
        val st = d0.strikerAny ?: return "striker not detected"
        if (abs(st.y - Geo.BASELINE_Y) > 30) return "striker not on baseline (y=${st.y.toInt()})"
        val id = "pull_${stamp()}"
        saveJpg(b0, File(dir(ctx), "${id}_f00.jpg"))
        val endY = if (same) st.y - pull else st.y + pull
        val t0 = SystemClock.elapsedRealtime()
        withContext(Dispatchers.IO) { Root.swipe(st.x, st.y, st.x, endY, 300) }
        val csv = StringBuilder("t_ms,striker_x,striker_y,coins\n")
        var prev: Detection? = null
        var still = 0
        var frame = 1
        var lastBmp: Bitmap = b0
        var lastDet: Detection = d0
        while (SystemClock.elapsedRealtime() - t0 < 8000) {
            val b = grab() ?: break
            val d = withContext(Dispatchers.Default) { Detector.detect(b) }
            val t = SystemClock.elapsedRealtime() - t0
            csv.append("$t,${p(d.strikerAny?.x)},${p(d.strikerAny?.y)},${d.coins.size}\n")
            if (frame <= 3 || frame % 4 == 0) saveJpg(b, File(dir(ctx), "${id}_f%02d.jpg".format(frame)))
            still = if (prev != null && same(prev, d)) still + 1 else 0
            prev = d; lastBmp = b; lastDet = d; frame++
            if (still >= 2 && t > 2000) break
        }
        saveJpg(lastBmp, File(dir(ctx), "${id}_last.jpg"))
        File(dir(ctx), "$id.csv").writeText(csv.toString())
        val e = lastDet.strikerAny
        val travel = if (e == null) null else hypot(e.x - st.x, e.y - st.y)
        summary(
            ctx,
            "pull,$id,pull_px=$pull,drag=${if (same) "up" else "down"},start=${p(st.x)}:${p(st.y)}," +
                "end=${p(e?.x)}:${p(e?.y)},straight_travel=${p(travel)},frames=${frame - 1}",
        )
        return "pull test saved ($id)"
    }

    /**
     * Once per second: striker position, whether it sits on the baseline, coin counts, and whether the board changed.
     * Saves a frame whenever the on-baseline state flips (max 40 frames). Used to find a turn signal.
     */
    suspend fun record(ctx: Context, grab: suspend () -> Bitmap?, say: (String) -> Unit) {
        val id = "rec_${stamp()}"
        val f = File(dir(ctx), "$id.csv")
        f.writeText("t_ms,striker_x,striker_y,on_baseline,black,white,red,changed\n")
        val t0 = SystemClock.elapsedRealtime()
        var prev: Detection? = null
        var prevOn: Boolean? = null
        var saved = 0
        while (true) {
            val b = grab()
            if (b != null) {
                val d = withContext(Dispatchers.Default) { Detector.detect(b) }
                val on = d.strikerX != null
                val changed = prev?.let { !same(it, d) } ?: true
                f.appendText(
                    "${SystemClock.elapsedRealtime() - t0},${p(d.strikerAny?.x)},${p(d.strikerAny?.y)},$on," +
                        "${d.coins.count { it.color == CoinColor.BLACK }},${d.coins.count { it.color == CoinColor.WHITE }}," +
                        "${d.coins.count { it.color == CoinColor.RED }},$changed\n",
                )
                if (prevOn != on && saved < 40) {
                    saveJpg(b, File(dir(ctx), "${id}_s${saved}_${if (on) "on" else "off"}.jpg")); saved++
                }
                prev = d; prevOn = on
                say("rec $id: on_baseline=$on frames_saved=$saved")
            }
            delay(1000)
        }
    }
}
