package com.guy.carromaid

import android.content.Context

/** Unset stays null; it is never replaced by a default value. */
object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("carrom", Context.MODE_PRIVATE)

    fun ownColorName(c: Context): String? = sp(c).getString("own", null)

    fun ownColor(c: Context): CoinColor? = when (ownColorName(c)) {
        "white" -> CoinColor.WHITE
        "black" -> CoinColor.BLACK
        else -> null
    }

    fun setOwnColor(c: Context, name: String) = sp(c).edit().putString("own", name).apply()

    fun pullPx(c: Context): Float? = if (sp(c).contains("pull")) sp(c).getFloat("pull", 0f) else null

    fun setPullPx(c: Context, v: Float) = sp(c).edit().putFloat("pull", v).apply()

    fun labPull(c: Context): Float? = if (sp(c).contains("labpull")) sp(c).getFloat("labpull", 0f) else null

    fun setLabPull(c: Context, v: Float) = sp(c).edit().putFloat("labpull", v).apply()
}
