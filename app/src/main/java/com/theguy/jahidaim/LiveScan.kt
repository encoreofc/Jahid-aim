package com.theguy.jahidaim

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Whole-match recorder. Start it any time (overlay start or the main-screen button);
 * it waits for the game, finds StrikerLogic candidates by vtable pointer, and logs every
 * change of their fields until stopped. Candidates are re-found every cycle so new
 * objects in a new round are picked up. The log is copied to
 * /sdcard/Download/JahidAim/match_<time>.log after every cycle and on stop.
 * Read-only on the game process (root, process_vm_readv).
 */
object LiveScan {
    private const val GAME_PACKAGE = "com.miniclip.carrom"
    private const val MODULE_SUBSTR = "libgame-CARROM"
    // Static candidate: StrikerLogic vtable VA from docs/carrom-19.7.0-static-findings.md.
    // Not verified at runtime; the log shows whether candidates match.
    private const val STRIKER_VTABLE_RVA = "2732210"
    private const val CYCLE_SECONDS = 20
    private const val MAX_CANDIDATES = 8
    private const val PUBLIC_DIR = "/sdcard/Download/JahidAim"

    @Volatile private var running = false
    @Volatile private var proc: Process? = null

    fun isRunning(): Boolean = running

    fun start(context: Context, status: (String) -> Unit) {
        if (running) return
        running = true
        val app = context.applicationContext
        Thread({ loop(app, status) }, "jahidaim-recorder").start()
    }

    fun stop() {
        running = false
        proc?.destroy()
    }

    private fun loop(context: Context, status: (String) -> Unit) {
        val bin = File(context.filesDir, "instscan")
        try {
            context.assets.open("instscan_arm64").use { i -> bin.outputStream().use { i.copyTo(it) } }
        } catch (e: Exception) {
            status("instscan is not in this build: ${e.message}")
            running = false
            return
        }
        Runtime.getRuntime().exec(arrayOf("chmod", "755", bin.absolutePath)).waitFor()

        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val logFile = File(context.filesDir, "match_$stamp.log")
        val publicFile = "$PUBLIC_DIR/match_$stamp.log"
        su("mkdir -p $PUBLIC_DIR")
        val t0 = System.currentTimeMillis()
        fun note(text: String) {
            logFile.appendText("[+${System.currentTimeMillis() - t0}ms] $text\n")
        }
        note("recording started")

        try {
            while (running) {
                val pid = su("pidof $GAME_PACKAGE").trim().split(" ").firstOrNull()?.toIntOrNull()
                if (pid == null) {
                    status("waiting for the game...")
                    Thread.sleep(3000)
                    continue
                }
                val found = su("${bin.absolutePath} find $pid $MODULE_SUBSTR $STRIKER_VTABLE_RVA")
                note("find pid=$pid\n$found")
                val addrs = Regex("candidate object (0x[0-9a-fA-F]+)").findAll(found)
                    .map { it.groupValues[1] }
                    .take(MAX_CANDIDATES)
                    .toList()
                if (addrs.isEmpty()) {
                    status("recording: no striker candidates yet (see log)")
                    publish(logFile, publicFile)
                    Thread.sleep(3000)
                    continue
                }
                status("recording ${addrs.size} candidate(s)...")
                val p = ProcessBuilder("su", "-c",
                    "${bin.absolutePath} watch $pid $CYCLE_SECONDS ${addrs.joinToString(" ")}")
                    .redirectErrorStream(true)
                    .start()
                proc = p
                p.inputStream.bufferedReader().forEachLine { line -> note(line) }
                p.waitFor()
                publish(logFile, publicFile)
            }
        } catch (e: Exception) {
            note("recorder error: ${e.javaClass.simpleName}: ${e.message}")
            status("recorder error: ${e.message}")
        } finally {
            note("recording stopped")
            publish(logFile, publicFile)
            running = false
            status("stopped; log in Downloads/JahidAim")
        }
    }

    private fun publish(src: File, dst: String) {
        su("cp -f ${src.absolutePath} $dst && chmod 666 $dst")
    }

    private fun su(cmd: String): String = try {
        val p = ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor()
        out
    } catch (e: Exception) {
        ""
    }
}
