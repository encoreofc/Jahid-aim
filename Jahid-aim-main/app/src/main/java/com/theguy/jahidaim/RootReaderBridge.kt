package com.theguy.jahidaim

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader

sealed class ReaderState {
    object Idle : ReaderState()
    object OffsetsNotConfigured : ReaderState()
    object GameNotRunning : ReaderState()
    object ModuleNotFound : ReaderState()
    object Stale : ReaderState()
    data class Striker(val x: Float, val y: Float) : ReaderState()
    data class Error(val message: String) : ReaderState()
}

/**
 * Owns the lifecycle of the native `reader` binary. Everything here assumes
 * root (a `su` binary reachable on PATH); it does not attempt any
 * non-root fallback such as ptrace tricks — if `su` fails, that is reported
 * plainly rather than silently degraded.
 */
class RootReaderBridge(private val context: Context) {

    private var process: Process? = null
    @Volatile private var running = false

    private val readerBinaryPath: String
        get() = File(context.filesDir, "reader").absolutePath
    private val offsetsPath: String
        get() = File(context.filesDir, "offsets.json").absolutePath

    /** Copies the asset binary + config into the app's own files dir and marks it executable. */
    private fun ensureFilesStaged() {
        // Write to a temp file and rename: overwriting a running binary fails with ETXTBSY.
        val tmpBinary = "$readerBinaryPath.tmp"
        copyAsset("reader_arm64", tmpBinary)
        Runtime.getRuntime().exec(arrayOf("chmod", "755", tmpBinary)).waitFor()
        check(File(tmpBinary).renameTo(File(readerBinaryPath))) { "cannot replace reader binary" }
        copyAsset("offsets.json", offsetsPath)
    }

    private fun copyAsset(assetName: String, destPath: String) {
        val dest = File(destPath)
        context.assets.open(assetName).use { input ->
            FileOutputStream(dest).use { output ->
                input.copyTo(output)
            }
        }
    }

    /** Runs `su -c "pidof <pkg>"`. Returns null if root was denied, su is absent, or the game isn't running. */
    private fun findGamePid(gamePackage: String): Int? {
        return try {
            val p = Runtime.getRuntime().exec(arrayOf("su", "-c", "pidof $gamePackage"))
            val out = BufferedReader(InputStreamReader(p.inputStream)).readLine()
            p.waitFor()
            out?.trim()?.split(" ")?.firstOrNull()?.toIntOrNull()
        } catch (e: Exception) {
            Log.w(TAG, "findGamePid failed: ${e.message}")
            null
        }
    }

    /**
     * Starts polling. [onState] is invoked on a background thread for every
     * line the native reader prints; the caller (OverlayService) is
     * responsible for hopping back to its own thread/handler as needed.
     */
    fun start(config: OffsetConfig, onState: (ReaderState) -> Unit) {
        if (running) return
        running = true
        Thread({
            try {
                if (!config.isReady) {
                    onState(ReaderState.OffsetsNotConfigured)
                    running = false
                    return@Thread
                }
                ensureFilesStaged()

                val pid = findGamePid(config.gamePackage)
                if (pid == null) {
                    onState(ReaderState.GameNotRunning)
                    running = false
                    return@Thread
                }

                val cmd = arrayOf("su", "-c", "$readerBinaryPath $pid $offsetsPath")
                val proc = ProcessBuilder(*cmd)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start()
                process = proc
                val reader = BufferedReader(InputStreamReader(proc.inputStream))
                var line: String? = null
                while (running && reader.readLine().also { line = it } != null) {
                    val text = line ?: continue
                    onState(parseLine(text))
                }
            } catch (e: Exception) {
                onState(ReaderState.Error(e.message ?: "unknown error starting root reader"))
            } finally {
                running = false
            }
        }, "jahidaim-root-reader").start()
    }

    fun stop() {
        running = false
        process?.destroy()
        process = null
    }

    private fun parseLine(line: String): ReaderState {
        return try {
            val j = JSONObject(line)
            when (j.optString("status")) {
                "ok" -> {
                    val s = j.getJSONObject("striker")
                    ReaderState.Striker(s.getDouble("x").toFloat(), s.getDouble("y").toFloat())
                }
                "offsets_unset" -> ReaderState.OffsetsNotConfigured
                "module_not_found" -> ReaderState.ModuleNotFound
                "module_gone" -> ReaderState.GameNotRunning
                "stale" -> ReaderState.Stale
                else -> ReaderState.Error("unrecognized reader status: $line")
            }
        } catch (e: Exception) {
            ReaderState.Error("malformed reader output: $line")
        }
    }

    companion object {
        private const val TAG = "JahidAim/RootReader"
    }
}
