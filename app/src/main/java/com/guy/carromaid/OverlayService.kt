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
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.DisplayMetrics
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class OverlayService : Service() {
    private lateinit var wm: WindowManager
    private lateinit var panel: LinearLayout
    private lateinit var labPanel: LinearLayout
    private lateinit var aimView: AimView
    private lateinit var status: TextView
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var sessionJob: Job? = null
    private var labJob: Job? = null
    private var grabber: ScreenGrabber? = null
    private var sameDir = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return }
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        buildOverlay()
    }

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val data = intent?.getParcelableExtra<Intent>("data")
        startForegroundCompat(data != null)
        if (!::panel.isInitialized) return START_NOT_STICKY
        if (data != null && grabber == null) {
            try {
                val rc = intent.getIntExtra("rc", 0)
                val proj = getSystemService(MediaProjectionManager::class.java).getMediaProjection(rc, data)
                val dm = DisplayMetrics()
                wm.defaultDisplay.getRealMetrics(dm)
                grabber = ScreenGrabber(proj, dm.widthPixels, dm.heightPixels, dm.densityDpi)
                status.text = "screen capture ready (${dm.widthPixels}x${dm.heightPixels})"
            } catch (e: Exception) {
                status.text = "capture setup failed: ${e.message}"
            }
        } else if (data == null) {
            status.text = "no capture permission: using root capture"
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        sessionJob?.cancel()
        labJob?.cancel()
        scope.cancel()
        grabber?.release()
        if (::panel.isInitialized) {
            runCatching { wm.removeView(panel) }
            runCatching { wm.removeView(labPanel) }
            runCatching { wm.removeView(aimView) }
        }
        super.onDestroy()
    }

    private fun startForegroundCompat(withProjection: Boolean) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("overlay", "Overlay", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "overlay")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("Carrom Aid running")
            .build()
        when {
            Build.VERSION.SDK_INT >= 34 -> {
                var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                if (withProjection) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                startForeground(1, n, type)
            }
            Build.VERSION.SDK_INT >= 29 && withProjection ->
                startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            else -> startForeground(1, n)
        }
    }

    private fun say(s: String) { status.text = s }

    private fun hideLines(h: Boolean) { aimView.visibility = if (h) View.INVISIBLE else View.VISIBLE }

    private suspend fun grab(): Bitmap? {
        val bmp = try {
            val g = grabber
            if (g != null) g.grab() else {
                val bytes = withContext(Dispatchers.IO) { Root.screencap() }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }
        } catch (e: Exception) {
            say("capture failed: ${e.message}"); return null
        }
        if (bmp != null && (bmp.width != Geo.SCREEN_W || bmp.height != Geo.SCREEN_H)) {
            say("frame ${bmp.width}x${bmp.height}, expected ${Geo.SCREEN_W}x${Geo.SCREEN_H}"); return null
        }
        return bmp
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

        buildLabPanel()
        labPanel.visibility = View.GONE

        status = TextView(this).apply { setTextColor(Color.WHITE); textSize = 12f; text = "ready" }
        val startBtn = Button(this).apply {
            text = "START"; textSize = 14f
            setOnClickListener { toggleSession(this) }
        }
        val labBtn = Button(this).apply {
            text = "Lab"; textSize = 11f
            setOnClickListener {
                labPanel.visibility = if (labPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            }
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(startBtn); addView(labBtn)
        }
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.argb(200, 20, 20, 20))
            setPadding(12, 6, 12, 6)
            addView(row); addView(status)
        }
        val pp = LayoutParams(
            LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
            LayoutParams.TYPE_APPLICATION_OVERLAY, LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START; x = 0; y = 0 }
        wm.addView(panel, pp)
    }

    private fun toggleSession(btn: Button) {
        if (sessionJob?.isActive == true) { sessionJob?.cancel(); return }
        btn.text = "STOP & SAVE"
        val own = Prefs.ownColor(this)
        sessionJob = scope.launch {
            try {
                Session.run(
                    this@OverlayService, own, ::grab,
                    { h -> hideLines(h) },
                    { d, s -> aimView.show(d.coins, s) },
                    ::say,
                )
            } finally {
                aimView.show(emptyList(), null)
                hideLines(false)
                btn.text = "START"
                say(Export.zipToDownloads(this@OverlayService))
            }
        }
    }

    // Lab panel (hidden by default): sits below the board so it never overlaps the detection region.
    private fun buildLabPanel() {
        labPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.argb(200, 20, 20, 60))
            setPadding(8, 4, 8, 4)
        }
        fun btn(label: String, onClick: () -> Unit) = Button(this).apply {
            text = label; textSize = 11f; isAllCaps = false
            minWidth = 0; minHeight = 0; minimumHeight = 0; setPadding(12, 4, 12, 4)
            setOnClickListener { onClick() }
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(btn("Dump") { runLab { Lab.dump(this, "dump", ::grab).first } })
        row.addView(btn("Slide") { runLab { Lab.slide(this, ::grab) } })
        row.addView(btn("Pull") {
            val pull = Prefs.labPull(this)
            if (pull == null) say("Set lab pull px in the app first")
            else runLab { Lab.pull(this, ::grab, pull, sameDir) }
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

    private fun runLab(block: suspend () -> String) {
        if (sessionJob?.isActive == true) { say("press STOP & SAVE first"); return }
        labJob?.cancel()
        labJob = scope.launch {
            hideLines(true); delay(150)
            try { say(block()) } catch (e: Exception) { say("lab error: ${e.message}") } finally { hideLines(false) }
        }
    }
}
