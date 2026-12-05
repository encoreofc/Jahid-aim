package com.guy.carromaid

import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.delay

/** Root-free screen capture through MediaProjection. grab() returns the newest frame (cached if the screen is static). */
class ScreenGrabber(private val projection: MediaProjection, w: Int, h: Int, dpi: Int) {
    private val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
    private val display: VirtualDisplay
    private var cache: Bitmap? = null

    init {
        val handler = Handler(Looper.getMainLooper())
        projection.registerCallback(object : MediaProjection.Callback() {}, handler)
        display = projection.createVirtualDisplay(
            "carromaid", w, h, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface, null, handler,
        )
    }

    private fun toBitmap(img: Image): Bitmap {
        val plane = img.planes[0]
        val rowPixels = plane.rowStride / plane.pixelStride
        val full = Bitmap.createBitmap(rowPixels, img.height, Bitmap.Config.ARGB_8888)
        full.copyPixelsFromBuffer(plane.buffer)
        return if (rowPixels == img.width) full else Bitmap.createBitmap(full, 0, 0, img.width, img.height)
    }

    private fun latest(): Bitmap? {
        val img = reader.acquireLatestImage()
        if (img != null) {
            try { cache = toBitmap(img) } finally { img.close() }
        }
        return cache
    }

    suspend fun grab(): Bitmap? {
        repeat(12) {
            val b = latest()
            if (b != null) return b
            delay(50)
        }
        return null
    }

    fun release() {
        runCatching { display.release() }
        runCatching { reader.close() }
        runCatching { projection.stop() }
    }
}
