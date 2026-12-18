package org.lineageos.pckeymapper

import android.content.Context
import android.graphics.Color

/**
 * Colors of the overlays drawn over a game. They do not follow the app's theme: the backdrop is the game, so
 * every piece of text sits on its own dark scrim (or carries a dark outline) and reads the same in both themes.
 */
object OverlayColors {
    val SCRIM: Int = Color.argb(210, 20, 20, 20)
    val HINT_SCRIM: Int = Color.argb(200, 20, 20, 20)
    val TEXT: Int = Color.WHITE
    val TEXT_OUTLINE: Int = Color.argb(230, 0, 0, 0)
    const val TEXT_OUTLINE_RADIUS_DP = 3

    val LABEL_CAP: Int = Color.argb(200, 20, 20, 20)
    val LABEL_EDGE: Int = Color.argb(110, 255, 255, 255)

    fun withOpacity(color: Int, percent: Int): Int =
        Color.argb(Color.alpha(color) * percent.coerceIn(0, 100) / 100, Color.red(color), Color.green(color), Color.blue(color))

    val OUTLINE: Int = Color.argb(48, 255, 255, 255)
    val BUTTON: Int = Color.argb(34, 255, 255, 255)
    val RIPPLE: Int = Color.argb(70, 255, 255, 255)

    fun accent(context: Context): Int = context.getColor(android.R.color.system_accent1_200)

    fun onAccent(context: Context): Int = context.getColor(android.R.color.system_accent1_900)
}
