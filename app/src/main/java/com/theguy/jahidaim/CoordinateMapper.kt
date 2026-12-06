package com.theguy.jahidaim

import android.content.Context
import android.graphics.PointF

/**
 * The reader reports the striker/coins in whatever internal units and axis
 * orientation the game engine uses (unknown — see README "Known gaps").
 * Rather than guess that coordinate system, this maps it empirically: the
 * user captures two points where they know both the world coordinate
 * (read live from the game) and the matching on-screen pixel, and we fit an
 * independent linear scale+offset per axis. This assumes the two axes are
 * orthogonal and the world axis isn't rotated relative to the screen — true
 * for a flat top-down board view, which is the expected case here, but it is
 * an assumption worth re-checking if the drawn dot doesn't track the real
 * piece once offsets are filled in.
 *
 * Everything this class stores is screen-space UI configuration (pixel
 * positions, radii, insets) picked by the user looking at their own screen —
 * none of it is a game memory value, so none of it needs a build-specific
 * provenance note the way offsets.json does.
 */
data class CalibPoint(val worldX: Float, val worldY: Float, val screenX: Float, val screenY: Float)

class CoordinateMapper(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isCalibrated(): Boolean = prefs.getBoolean(KEY_CALIBRATED, false)

    /**
     * Fits scale/offset from two calibration points. Fails (returns false,
     * nothing saved) if the two points don't differ on both axes in world
     * space, since a single-axis pair can't determine that axis's scale.
     */
    fun saveCalibration(p1: CalibPoint, p2: CalibPoint): Boolean {
        val dwx = p2.worldX - p1.worldX
        val dwy = p2.worldY - p1.worldY
        if (kotlin.math.abs(dwx) < 1e-4f || kotlin.math.abs(dwy) < 1e-4f) return false

        val scaleX = (p2.screenX - p1.screenX) / dwx
        val scaleY = (p2.screenY - p1.screenY) / dwy
        val offsetX = p1.screenX - p1.worldX * scaleX
        val offsetY = p1.screenY - p1.worldY * scaleY

        prefs.edit()
            .putFloat(KEY_SCALE_X, scaleX)
            .putFloat(KEY_OFFSET_X, offsetX)
            .putFloat(KEY_SCALE_Y, scaleY)
            .putFloat(KEY_OFFSET_Y, offsetY)
            .putBoolean(KEY_CALIBRATED, true)
            .apply()
        return true
    }

    fun clearCalibration() {
        prefs.edit().putBoolean(KEY_CALIBRATED, false).apply()
    }

    fun worldToScreen(wx: Float, wy: Float): PointF? {
        if (!isCalibrated()) return null
        val sx = wx * prefs.getFloat(KEY_SCALE_X, 1f) + prefs.getFloat(KEY_OFFSET_X, 0f)
        val sy = wy * prefs.getFloat(KEY_SCALE_Y, 1f) + prefs.getFloat(KEY_OFFSET_Y, 0f)
        return PointF(sx, sy)
    }

    // ---- screen-space radii (for trace() collision math), user-set -------
    // Defaults are placeholders only: open the game, compare the drawn
    // circle to the real striker/coin on screen, and adjust until they
    // match before trusting the predicted bounce line.

    var strikerRadiusPx: Float
        get() = prefs.getFloat(KEY_STRIKER_R, 42f)
        set(v) = prefs.edit().putFloat(KEY_STRIKER_R, v).apply()

    var coinRadiusPx: Float
        get() = prefs.getFloat(KEY_COIN_R, 36f)
        set(v) = prefs.edit().putFloat(KEY_COIN_R, v).apply()

    // ---- board rect, as insets (fractions of screen size) ----------------
    // Defaults assume the board fills most of the screen with a small
    // margin; adjust per device/game layout rather than trusting this blind.

    fun boardRect(screenWidth: Int, screenHeight: Int): Board {
        val l = prefs.getFloat(KEY_INSET_L, 0.04f) * screenWidth
        val t = prefs.getFloat(KEY_INSET_T, 0.15f) * screenHeight
        val r = screenWidth - prefs.getFloat(KEY_INSET_R, 0.04f) * screenWidth
        val b = screenHeight - prefs.getFloat(KEY_INSET_B, 0.10f) * screenHeight
        return Board(l.toDouble(), t.toDouble(), r.toDouble(), b.toDouble())
    }

    fun setBoardInsets(leftFrac: Float, topFrac: Float, rightFrac: Float, bottomFrac: Float) {
        prefs.edit()
            .putFloat(KEY_INSET_L, leftFrac)
            .putFloat(KEY_INSET_T, topFrac)
            .putFloat(KEY_INSET_R, rightFrac)
            .putFloat(KEY_INSET_B, bottomFrac)
            .apply()
    }

    companion object {
        private const val PREFS = "jahidaim_calib"
        private const val KEY_CALIBRATED = "calibrated"
        private const val KEY_SCALE_X = "scale_x"
        private const val KEY_OFFSET_X = "offset_x"
        private const val KEY_SCALE_Y = "scale_y"
        private const val KEY_OFFSET_Y = "offset_y"
        private const val KEY_STRIKER_R = "striker_r"
        private const val KEY_COIN_R = "coin_r"
        private const val KEY_INSET_L = "inset_l"
        private const val KEY_INSET_T = "inset_t"
        private const val KEY_INSET_R = "inset_r"
        private const val KEY_INSET_B = "inset_b"
    }
}
