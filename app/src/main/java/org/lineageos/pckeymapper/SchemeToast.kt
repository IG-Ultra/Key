package org.lineageos.pckeymapper

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView

/**
 * The brief note that says which layout is on after the layout key. It never takes a touch
 * (FLAG_NOT_TOUCHABLE): the touches the engine injects must reach the game, not this window.
 */
class SchemeToast(private val context: Context) {
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val density = context.resources.displayMetrics.density
    private val hideRunnable = Runnable { hide() }
    private var view: TextView? = null

    fun show(window: GameWindow, text: String) {
        val current = view ?: buildView().also { windowManager.addView(it, buildParams(window)); view = it }
        current.text = text
        windowManager.updateViewLayout(current, buildParams(window))
        handler.removeCallbacks(hideRunnable)
        handler.postDelayed(hideRunnable, VISIBLE_MS)
    }

    fun hide() {
        handler.removeCallbacks(hideRunnable)
        val current = view ?: return
        view = null
        runCatching { windowManager.removeView(current) }
    }

    private fun buildView() = TextView(context).apply {
        setTextColor(OverlayColors.TEXT)
        textSize = 16f
        setPadding(dp(18), dp(10), dp(18), dp(10))
        background = GradientDrawable().apply {
            setColor(OverlayColors.HINT_SCRIM)
            cornerRadius = dp(20).toFloat()
        }
    }

    private fun buildParams(window: GameWindow): WindowManager.LayoutParams {
        val displayWidth = windowManager.currentWindowMetrics.bounds.width()
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = window.bounds.centerX() - displayWidth / 2
            y = window.bounds.top + dp(56)
            setTitle(context.getString(R.string.app_name))
        }
    }

    private fun dp(value: Int) = (value * density).toInt()

    private companion object {
        const val VISIBLE_MS = 1400L
    }
}
