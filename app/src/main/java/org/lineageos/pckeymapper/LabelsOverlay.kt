package org.lineageos.pckeymapper

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.view.View
import android.view.WindowManager
import org.lineageos.pckeymapper.core.Profile
import org.lineageos.pckeymapper.core.WindowSize

/**
 * The keys of the mapping, drawn over the game while it is played, each on its control. It never takes a
 * touch (FLAG_NOT_TOUCHABLE): the touches the engine injects must reach the game, not this window.
 */
class LabelsOverlay(private val context: Context, private val labels: BindingLabels) {
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private var view: LabelsView? = null

    fun show(window: GameWindow, profile: Profile, opacity: Int) {
        val current = view ?: LabelsView(context).also {
            view = it
            windowManager.addView(it, buildParams())
        }
        current.update(window, profile, opacity)
    }

    fun hide() {
        val current = view ?: return
        view = null
        runCatching { windowManager.removeView(current) }
    }

    private fun buildParams() = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply {
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        setTitle(context.getString(R.string.app_name))
    }

    private inner class LabelsView(ctx: Context) : View(ctx) {
        private val density = ctx.resources.displayMetrics.density
        private val cap = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(1).toFloat() }
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = dp(TEXT_DP).toFloat()
            textAlign = Paint.Align.CENTER
        }
        private var window: GameWindow? = null
        private var profile: Profile? = null
        private var opacity = 0

        init {
            isClickable = false
            isFocusable = false
        }

        fun update(newWindow: GameWindow, newProfile: Profile, newOpacity: Int) {
            val isSame = window == newWindow && profile == newProfile && opacity == newOpacity
            window = newWindow
            profile = newProfile
            opacity = newOpacity
            if (!isSame) invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val game = window ?: return
            val shown = profile ?: return
            val size = WindowSize(game.bounds.width().toFloat(), game.bounds.height().toFloat())
            cap.color = OverlayColors.withOpacity(OverlayColors.LABEL_CAP, opacity)
            edge.color = OverlayColors.withOpacity(OverlayColors.LABEL_EDGE, opacity)
            text.color = OverlayColors.withOpacity(OverlayColors.TEXT, opacity)
            shown.controls.forEach { control ->
                val pixels = control.findBounds(size)
                val bounds = RectF(
                    game.bounds.left + pixels.left, game.bounds.top + pixels.top,
                    game.bounds.left + pixels.right, game.bounds.top + pixels.bottom,
                )
                ControlLabels.layout(control, LabelSpace(bounds, labels, context, game::place)).forEach { drawCap(canvas, it) }
            }
        }

        private fun drawCap(canvas: Canvas, label: LabelAt) {
            val name = label.cap ?: return
            val padding = dp(PAD_DP).toFloat()
            val metrics = text.fontMetrics
            val half = maxOf(text.measureText(name) / 2f + padding, (metrics.descent - metrics.ascent) / 2f + padding)
            val plate = RectF(
                label.x - half, label.y + metrics.ascent - padding,
                label.x + half, label.y + metrics.descent + padding,
            )
            canvas.drawRoundRect(plate, dp(RADIUS_DP).toFloat(), dp(RADIUS_DP).toFloat(), cap)
            canvas.drawRoundRect(plate, dp(RADIUS_DP).toFloat(), dp(RADIUS_DP).toFloat(), edge)
            canvas.drawText(name, label.x, label.y, text)
        }

        private fun dp(value: Int) = (value * density).toInt()
    }

    private companion object {
        const val TEXT_DP = 13
        const val PAD_DP = 5
        const val RADIUS_DP = 8
    }
}
