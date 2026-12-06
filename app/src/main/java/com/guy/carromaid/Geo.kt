package com.guy.carromaid

data class P(val x: Double, val y: Double)

/**
 * All values are screen pixels on a 720x1604 display (from `wm size`), origin top-left, y down.
 * Source: eyeballed from 720x1600 screenshots, NOT measured with a tool; up to ~4 px y-offset possible.
 * The overlay draws the pockets so you can see whether this lines up on your screen.
 */
object Geo {
    const val SCREEN_W = 720
    const val SCREEN_H = 1604

    val POCKETS = listOf(P(52.0, 510.0), P(667.0, 510.0), P(52.0, 1123.0), P(667.0, 1123.0))
    const val ROI_X0 = 10
    const val ROI_Y0 = 470
    const val ROI_X1 = 710
    const val ROI_Y1 = 1165

    const val BASELINE_Y = 1050.0
    const val BASE_X_MIN = 173.0
    const val BASE_X_MAX = 545.0
    const val STRIKER_R = 25.0
    const val COIN_R = 17.0

    // striker slider bar; knob x equals striker x in screenshots 1-4
    const val BAR_Y = 1430.0
    const val BAR_X_MIN = 145.0
    const val BAR_X_MAX = 575.0

    val CENTER = P(359.5, 816.5)

    // Solver tuning (not game data)
    const val MAX_CUT_DEG = 60.0
    const val MARGIN = 2.0

    // Detector tuning: UNTUNED starting values, expect to adjust after looking at real output
    const val EDGE_THR = 120
    const val COIN_MIN_VOTES = 45
    const val STRIKER_MIN_VOTES = 65

    // Opponent coins can be dark with a light emblem; own coins are plain dark. UNTUNED: check "emb=" in dump logs.
    const val EMBLEM_GRAY = 130
    const val EMBLEM_FRAC = 0.10

    // Score-bar coin icons: left = you, right = opponent (from screenshots, eyeballed). Used to learn both coin skins.
    const val HUD_OWN_X = 79
    const val HUD_OPP_X = 640
    const val HUD_Y = 248
    const val HUD_MIN_DIST = 60.0
}
