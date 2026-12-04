package com.guy.carromaid

import java.io.IOException

/** Blocking root shell helpers. Call from a background dispatcher. */
object Root {
    fun run(cmd: String): String {
        val p = ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
        val out = p.inputStream.readBytes().toString(Charsets.UTF_8)
        val code = p.waitFor()
        return "exit=$code ${out.trim()}"
    }

    fun screencap(): ByteArray {
        val p = ProcessBuilder("su", "-c", "screencap -p").start()
        val data = p.inputStream.readBytes()
        val err = p.errorStream.readBytes().toString(Charsets.UTF_8)
        val code = p.waitFor()
        if (code != 0 || data.isEmpty()) throw IOException("screencap exit=$code $err")
        return data
    }

    fun swipe(x1: Double, y1: Double, x2: Double, y2: Double, ms: Int) {
        val r = run("input swipe ${x1.toInt()} ${y1.toInt()} ${x2.toInt()} ${y2.toInt()} $ms")
        if (!r.startsWith("exit=0")) throw IOException(r)
    }
}
