package com.theguy.jahidaim

import android.content.Context
import java.io.File

/**
 * Runs assets/recon.sh under su and returns its combined output. Read-only on
 * the game; its only write is copying libcpp_code* into Downloads/JahidAim.
 */
object RootRecon {
    fun run(context: Context): String {
        val script = File(context.filesDir, "recon.sh")
        context.assets.open("recon.sh").use { i -> script.outputStream().use { i.copyTo(it) } }
        return try {
            val p = ProcessBuilder("su", "-c", "sh ${script.absolutePath}")
                .redirectErrorStream(true)
                .start()
            val out = p.inputStream.bufferedReader().readText()
            p.waitFor()
            out.ifBlank { "recon produced no output (su denied?)" }
        } catch (e: Exception) {
            "no root / su not found: ${e.message}"
        }
    }
}
