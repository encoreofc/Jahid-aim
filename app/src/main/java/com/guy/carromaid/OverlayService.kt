package com.guy.carromaid

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.hypot

class OverlayService : Service() {
    private lateinit var wm: WindowManager
    private lateinit var panel: LinearLayout
    private lateinit var aimView: AimView
    private lateinit var status: TextView
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var loopJob: Job? = null
    private var autoFire = false
    private lateinit var labPanel: LinearLayout
    private var labJob: Job? = null
    private var recording = false
    private var sameDir = false

    private class Result(val det: Detection, val shot: Shot?)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startForegroundCompat()
        if (!Settings.canDrawOverlays(this)) {
            stopSelf(); return
        }
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        buildOverlay()
    }

    override fun onDestroy() {
        loopJob?.cancel()
        labJob?.cancel()
        scope.cancel()
        if (::panel.isInitialized) {
            runCatching { wm.removeView(panel) }
            runCatching { wm.removeView(labPanel) }
            runCatching { wm.removeView(aimView) }
        }
        super.onDestroy()
    }

    private fun startForegroundCompat() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("overlay", "Overlay", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "overlay")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("Carrom Aid overlay running")
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, n)
        }
    }

    private fun buildOverlay() {
        aimView = AimView(this)
        val dp = LayoutParams(
            LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT,
            LayoutParams.TYPE_APPLICATION_OVERLAY,
            LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE or
                LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START }
        wm.addView(aimView, dp)

        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.argb(200, 20, 20, 20))
            setPadding(16, 8, 16, 8)
        }
        status = TextView(this).apply { setTextColor(Color.WHITE); textSize = 12f; text = "idle" }
        fun sw(label: String, on: (Boolean) -> Unit, init: Boolean) = Switch(this).apply {
            text = label; setTextColor(Color.WHITE); isChecked = init
            setOnCheckedChangeListener { _, v -> on(v) }
        }
        panel.addView(sw("Aim lines", { aimView.enabledLines = it; aimView.invalidate() }, true))
        panel.addView(sw("Allow shooting", { autoFire = it }, false))
        panel.addView(sw("Loop", { if (it) startLoop() else loopJob?.cancel() }, false))
        panel.addView(Button(this).apply {
            text = "Analyze / shoot"
            setOnClickListener { scope.launch { runOnce(shoot = autoFire) } }
        })
        panel.addView(status)
        val pp = LayoutParams(
            LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
            LayoutParams.TYPE_APPLICATION_OVERLAY, LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START; x = 0; y = 0 }
        wm.addView(panel, pp)
        buildLabPanel()
    }

    // Lab panel sits below the board (y > 1165) so it never overlaps the detection region.
    private fun buildLabPanel() {
        labPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.argb(200, 20, 20, 60))
            setPadding(8, 4, 8, 4)
        }
        fun btn(label: String, onClick: (Button) -> Unit) = Button(this).apply {
            text = label; textSize = 11f; isAllCaps = false
            minWidth = 0; minHeight = 0; minimumHeight = 0; setPadding(12, 4, 12, 4)
            setOnClickListener { onClick(this) }
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(btn("Dump") { runLab { Lab.dump(this, "dump", ::grab).first } })
        row.addView(btn("Slide") { runLab { Lab.slide(this, ::grab) } })
        row.addView(btn("Pull") {
            val pull = Prefs.labPull(this)
            if (pull == null) say("Set lab pull px in the app first")
            else runLab { Lab.pull(this, ::grab, pull, sameDir) }
        })
        row.addView(btn("Rec") { b ->
            if (!recording) {
                recording = true; b.text = "Stop"
                labJob?.cancel()
                labJob = scope.launch {
                    setUiVisible(false); labPanel.visibility = View.VISIBLE
                    try { Lab.record(this@OverlayService, ::grab) { s -> status.text = s } }
                    finally { setUiVisible(true) }
                }
            } else {
                recording = false; b.text = "Rec"; labJob?.cancel()
            }
        })
        labPanel.addView(row)
        labPanel.addView(Switch(this).apply {
            text = "pull same dir as drag-up"; textSize = 11f; setTextColor(Color.WHITE)
            setOnCheckedChangeListener { _, v -> sameDir = v }
        })
        val lp = LayoutParams(
            LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
            LayoutParams.TYPE_APPLICATION_OVERLAY, LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START; x = 0; y = 1190 }
        wm.addView(labPanel, lp)
    }

    private suspend fun grab(): Bitmap? = try {
        val bytes = withContext(Dispatchers.IO) { Root.screencap() }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        if (bmp != null && (bmp.width != Geo.SCREEN_W || bmp.height != Geo.SCREEN_H)) {
            say("frame ${bmp.width}x${bmp.height}, expected ${Geo.SCREEN_W}x${Geo.SCREEN_H}"); null
        } else bmp
    } catch (e: Exception) {
        say("capture failed: ${e.message}"); null
    }

    private fun runLab(block: suspend () -> String) {
        if (recording) { say("stop Rec first"); return }
        labJob?.cancel()
        labJob = scope.launch {
            setUiVisible(false); delay(150)
            try { say(block()) } catch (e: Exception) { say("lab error: ${e.message}") } finally { setUiVisible(true) }
        }
    }

    private fun say(s: String) { status.text = s }

    private fun setUiVisible(v: Boolean) {
        val vis = if (v) View.VISIBLE else View.INVISIBLE
        panel.visibility = vis
        aimView.visibility = vis
    }

    private suspend fun analyze(): Result? {
        val own = Prefs.ownColor(this)
        if (own == null) { say("Set own color in the app first"); return null }
        setUiVisible(false)
        delay(150)
        val bytes = try {
            withContext(Dispatchers.IO) { Root.screencap() }
        } catch (e: Exception) {
            setUiVisible(true); say("capture failed: ${e.message}"); return null
        }
        setUiVisible(true)
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        if (bmp == null) { say("could not decode capture"); return null }
        if (bmp.width != Geo.SCREEN_W || bmp.height != Geo.SCREEN_H) {
            say("frame ${bmp.width}x${bmp.height}, config expects ${Geo.SCREEN_W}x${Geo.SCREEN_H}"); return null
        }
        val det = withContext(Dispatchers.Default) { Detector.detect(bmp) }
        val targets = det.coins.indices.filter { det.coins[it].color == own }
        val shot = withContext(Dispatchers.Default) { Solver.bestShot(det.coins, targets) }
        aimView.show(det.coins, shot)
        say("coins=${det.coins.size} own=${targets.size} striker=${det.strikerX?.toInt()} " +
            (if (shot == null) "no clear shot" else "shot x=${shot.strikerX.toInt()}"))
        return Result(det, shot)
    }

    private suspend fun fireIfPossible(r: Result): Boolean {
        val pull = Prefs.pullPx(this)
        if (pull == null) { say("Pull length unset in the app"); return false }
        val sx = r.det.strikerX
        if (r.shot == null || sx == null) return false
        return try {
            Actuator.fire(r.shot, sx, pull); true
        } catch (e: Exception) {
            say("fire failed: ${e.message}"); false
        }
    }

    private suspend fun runOnce(shoot: Boolean) {
        val r = analyze() ?: return
        if (shoot) fireIfPossible(r)
    }

    private fun same(a: List<Coin>, b: List<Coin>) =
        a.size == b.size && a.all { c -> b.any { hypot(it.x - c.x, it.y - c.y) < 2.0 } }

    // Turn heuristic (assumption from screenshots): our striker is detected on our baseline.
    // Fires only when the board is unchanged between two captures and 6 s have passed since the last shot.
    private fun startLoop() {
        loopJob?.cancel()
        loopJob = scope.launch {
            var prev: List<Coin>? = null
            var lastFire = 0L
            while (isActive) {
                val r = analyze()
                if (r != null) {
                    val stable = prev != null && same(prev, r.det.coins)
                    prev = r.det.coins
                    val now = System.currentTimeMillis()
                    if (autoFire && stable && r.det.strikerX != null && r.shot != null && now - lastFire > 6000) {
                        if (fireIfPossible(r)) { lastFire = now; prev = null }
                    }
                }
                delay(1200)
            }
        }
    }
}
