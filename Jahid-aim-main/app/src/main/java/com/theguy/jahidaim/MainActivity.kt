package com.theguy.jahidaim

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var rootStatus: TextView
    private lateinit var offsetStatus: TextView
    private lateinit var copyStatus: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 96, 48, 48)
        }

        val title = TextView(this).apply { text = "Jahid Aim" ; textSize = 22f }
        offsetStatus = TextView(this).apply { textSize = 14f }
        rootStatus = TextView(this).apply { textSize = 14f }
        copyStatus = TextView(this).apply { textSize = 13f; setTextIsSelectable(true) }

        val btnOverlayPerm = Button(this).apply {
            text = "Grant overlay permission"
            setOnClickListener { requestOverlayPermission() }
        }
        val btnCheckRoot = Button(this).apply {
            text = "Check root (su)"
            setOnClickListener { checkRoot() }
        }
        val btnStart = Button(this).apply {
            text = "Start overlay"
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    Toast.makeText(this@MainActivity, "Grant overlay permission first", Toast.LENGTH_SHORT).show()
                } else {
                    OverlayService.start(this@MainActivity)
                }
            }
        }
        val btnCopyApks = Button(this).apply {
            text = "Copy game APKs + arm64 libs"
            setOnClickListener { copyGameApks() }
        }
        val btnInspect = Button(this).apply {
            text = "Inspect game install (find engine .so)"
            setOnClickListener { inspectGame() }
        }
        val btnLive = Button(this).apply {
            text = "Start match recording"
            setOnClickListener {
                copyStatus.text = "recording started (log: Downloads/JahidAim/match_*.log)"
                LiveScan.start(this@MainActivity) { m -> runOnUiThread { copyStatus.text = m } }
            }
        }
        val btnRecon = Button(this).apply {
            text = "Root recon (pid, maps, copy engine .so)"
            setOnClickListener { rootRecon() }
        }
        val btnExport = Button(this).apply {
            text = "Export libs to Downloads/JahidAim"
            setOnClickListener { exportLibs() }
        }
        val btnStop = Button(this).apply {
            text = "Stop overlay"
            setOnClickListener {
                LiveScan.stop()
                OverlayService.stop(this@MainActivity)
            }
        }

        layout.addView(title)
        layout.addView(offsetStatus)
        layout.addView(rootStatus)
        layout.addView(btnOverlayPerm)
        layout.addView(btnCheckRoot)
        layout.addView(btnStart)
        layout.addView(btnCopyApks)
        layout.addView(btnInspect)
        layout.addView(btnLive)
        layout.addView(btnRecon)
        layout.addView(btnExport)
        layout.addView(btnStop)
        layout.addView(copyStatus)
        setContentView(layout)

        refreshOffsetStatus()
    }

    override fun onResume() {
        super.onResume()
        refreshOffsetStatus()
    }

    private fun refreshOffsetStatus() {
        val config = OffsetConfig.load(this)
        offsetStatus.text = if (config.isReady)
            "offsets: ready (${config.buildName} ${config.buildVersion})"
        else
            "offsets: NOT configured — reading is disabled until offsets.json is filled in"
    }

    private fun requestOverlayPermission() {
        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            startActivity(intent)
        } else {
            Toast.makeText(this, "Already granted", Toast.LENGTH_SHORT).show()
        }
    }

    /** Copies the installed game APKs and extracts arm64 .so files, off the UI thread. */
    private fun copyGameApks() {
        copyStatus.text = "copying..."
        Thread {
            val msg = try {
                val apks = ApkExtractor.copyInstalledApks(this)
                val libs = ApkExtractor.extractArm64Libs(apks, java.io.File(filesDir, "carrom_libs"))
                val listing = libs.sortedByDescending { it.length() }
                    .joinToString("\n") { "${it.name}  ${it.length() / 1024} KB" }
                val hasEngine = libs.any { it.name.startsWith("libgame-CARROM") }
                "copied ${apks.size} APK(s), ${libs.size} arm64 .so file(s)\n" +
                    "engine (libgame-CARROM*) present: $hasEngine\n$listing"
            } catch (e: Exception) {
                "APK copy failed: ${e.message ?: e.javaClass.simpleName}"
            }
            runOnUiThread { copyStatus.text = msg }
        }.start()
    }

    /** Writes a report of the game's install layout to the screen and to Downloads/JahidAim/inspect.txt. */
    private fun inspectGame() {
        copyStatus.text = "inspecting..."
        Thread {
            val msg = try {
                val report = ApkExtractor.inspectInstall(this)
                val saved = try {
                    ApkExtractor.exportTextToDownloads(this, "inspect.txt", report)
                    "\n(saved to Downloads/JahidAim/inspect.txt)"
                } catch (e: Exception) { "\n(save failed: ${e.message})" }
                report + saved
            } catch (e: Exception) {
                "inspect failed: ${e.message ?: e.javaClass.simpleName}"
            }
            runOnUiThread { copyStatus.text = msg }
        }.start()
    }

    /** Needs root and the game running. Output also goes to Downloads/JahidAim/recon.txt. */
    private fun rootRecon() {
        copyStatus.text = "root recon running..."
        Thread {
            val report = RootRecon.run(this)
            val saved = try {
                ApkExtractor.exportTextToDownloads(this, "recon.txt", report)
                "\n(saved to Downloads/JahidAim/recon.txt)"
            } catch (e: Exception) { "\n(save failed: ${e.message})" }
            runOnUiThread { copyStatus.text = report + saved }
        }.start()
    }

    /** Copies the extracted libraries into the public Downloads folder, off the UI thread. */
    private fun exportLibs() {
        copyStatus.text = "exporting..."
        Thread {
            val msg = try {
                val files = java.io.File(filesDir, "carrom_libs").listFiles()?.toList().orEmpty()
                if (files.isEmpty()) "nothing to export: run Copy game APKs first"
                else "exported ${ApkExtractor.exportToDownloads(this, files)} file(s) to Downloads/JahidAim"
            } catch (e: Exception) {
                "export failed: ${e.message ?: e.javaClass.simpleName}"
            }
            runOnUiThread { copyStatus.text = msg }
        }.start()
    }

    /** Just confirms `su` answers; does not request or cache any token beyond this call. */
    private fun checkRoot() {
        Thread {
            val result = try {
                val p = Runtime.getRuntime().exec(arrayOf("su", "-c", "id"))
                val out = p.inputStream.bufferedReader().readText().trim()
                p.waitFor()
                if (out.contains("uid=0")) "root OK: $out" else "su ran but did not return uid=0: $out"
            } catch (e: Exception) {
                "no root / su not found: ${e.message}"
            }
            runOnUiThread { rootStatus.text = result }
        }.start()
    }
}
