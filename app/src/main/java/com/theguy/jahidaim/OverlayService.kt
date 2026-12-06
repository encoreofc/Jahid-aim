package com.theguy.jahidaim

import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView

/**
 * Draws a single status line plus (once the reader reports a position) a dot
 * at the striker's last known location. Deliberately does not draw a
 * trajectory yet: that needs coin positions, which offsets.json does not
 * have gated-off placeholders for drawing fake data instead of real values.
 */
class OverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var root: FrameLayout
    private lateinit var statusText: TextView
    private lateinit var dotView: DotView
    private var bridge: RootReaderBridge? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        startForegroundWithNotification()
        setupOverlayView()
        startReading()
        LiveScan.start(this) { msg -> mainHandler.post { statusText.text = msg } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        LiveScan.stop()
        bridge?.stop()
        if (::windowManager.isInitialized && ::root.isInitialized) {
            try { windowManager.removeView(root) } catch (_: Exception) {}
        }
        super.onDestroy()
    }

    private fun startForegroundWithNotification() {
        val channelId = "jahidaim_overlay"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "JahidAim overlay", NotificationManager.IMPORTANCE_MIN)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val stopIntent = Intent(this, OverlayService::class.java).apply { action = ACTION_STOP }
        val stopPending = PendingIntent.getService(
            this, 0, stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = Notification.Builder(this, channelId)
            .setContentTitle("JahidAim overlay running")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPending)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(1, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, notification)
        }
    }

    private fun setupOverlayView() {
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        root = FrameLayout(this)
        statusText = TextView(this).apply {
            setTextColor(Color.YELLOW)
            textSize = 14f
            setBackgroundColor(Color.argb(140, 0, 0, 0))
            setPadding(16, 8, 16, 8)
        }
        dotView = DotView(this)

        root.addView(dotView, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        root.addView(statusText, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START))

        val overlayType =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        windowManager.addView(root, params)
    }

    private fun startReading() {
        val config = OffsetConfig.load(this)
        statusText.text = "build: ${config.buildName} / ${config.buildVersion}"
        val b = RootReaderBridge(this)
        bridge = b
        b.start(config) { state ->
            mainHandler.post { render(state) }
        }
    }

    private fun render(state: ReaderState) {
        when (state) {
            is ReaderState.Striker -> {
                statusText.text = "striker: %.1f, %.1f".format(state.x, state.y)
                dotView.setPoint(state.x, state.y)
            }
            ReaderState.OffsetsNotConfigured -> {
                statusText.text = "offsets not configured for this build — see offsets.json"
                dotView.setPoint(null, null)
            }
            ReaderState.GameNotRunning -> {
                statusText.text = "game process not found — open the game first"
                dotView.setPoint(null, null)
            }
            ReaderState.ModuleNotFound -> {
                statusText.text = "module not mapped yet — waiting"
                dotView.setPoint(null, null)
            }
            ReaderState.Stale -> {
                statusText.text = "reads failing — chain likely wrong for this build"
                dotView.setPoint(null, null)
            }
            is ReaderState.Error -> {
                statusText.text = "error: ${state.message}"
                dotView.setPoint(null, null)
            }
            ReaderState.Idle -> Unit
        }
    }

    /** Minimal custom view: a single dot at a reported point, in the view's own pixel space. */
    private class DotView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.RED
            style = Paint.Style.FILL
        }
        private var px: Float? = null
        private var py: Float? = null

        fun setPoint(x: Float?, y: Float?) {
            px = x; py = y
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val x = px ?: return
            val y = py ?: return
            canvas.drawCircle(x, y, 14f, paint)
        }
    }

    companion object {
        const val ACTION_STOP = "com.theguy.jahidaim.action.STOP"

        fun start(context: Context) {
            context.startForegroundService(Intent(context, OverlayService::class.java))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, OverlayService::class.java).apply { action = ACTION_STOP })
        }
    }
}
