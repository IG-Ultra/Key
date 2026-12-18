package org.lineageos.pckeymapper

import android.os.Handler
import android.view.MotionEvent
import org.lineageos.pckeymapper.core.KeyMapEngine

/**
 * The mouse outside aim while the service takes it (the hidden mouse, or "Mouse clicks as touch"): the left
 * button is one finger at the pointer, down, drag and up, and the rest of the mouse goes to [rest].
 */
class MouseTouchRouter(
    private val engine: KeyMapEngine,
    private val rest: MouseRest,
    private val outside: MouseRest,
    private val isOverGame: (MotionEvent) -> Boolean,
    private val placeOf: (MotionEvent) -> Pair<Float, Float>,
) {
    private var gesture: (MotionEvent) -> Unit = ::routeLoose

    fun route(event: MotionEvent) {
        gesture(event)
        if (event.actionMasked in GESTURE_ENDS) gesture = ::routeLoose
    }

    fun release() {
        engine.mouseTouchUp()
        rest.release()
        outside.release()
        gesture = ::routeLoose
    }

    private fun routeLoose(event: MotionEvent) {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) return startGesture(event)
        if (action !in LOOSE_ACTIONS) return
        if (!isOverGame(event)) return outside.onLoose(event)
        if (action == MotionEvent.ACTION_SCROLL && engine.hasWheel) return engine.onWheel(wheelOf(event), event.getAxisValue(MotionEvent.AXIS_HSCROLL))
        rest.onLoose(event)
    }

    private fun startGesture(event: MotionEvent) {
        gesture = findGesture(event)
        gesture(event)
    }

    private fun findGesture(event: MotionEvent): (MotionEvent) -> Unit {
        if (!isOverGame(event)) return outside::onGesture
        return if (event.isButtonPressed(MotionEvent.BUTTON_PRIMARY)) ::routeTouch else rest::onGesture
    }

    private fun routeTouch(event: MotionEvent) {
        TOUCH_STEPS[event.actionMasked]?.invoke(this, event)
    }

    private fun press(event: MotionEvent) {
        if (!event.isButtonPressed(MotionEvent.BUTTON_PRIMARY)) return
        val (x, y) = placeOf(event)
        engine.mouseTouchDown(x, y)
    }

    private fun move(event: MotionEvent) {
        val (x, y) = placeOf(event)
        engine.mouseTouchMove(x, y)
    }

    private fun lift(event: MotionEvent) {
        if (event.isButtonPressed(MotionEvent.BUTTON_PRIMARY)) return
        engine.mouseTouchUp()
    }

    private companion object {
        val GESTURE_ENDS = setOf(MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL)
        val LOOSE_ACTIONS = setOf(
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_HOVER_EXIT, MotionEvent.ACTION_SCROLL,
        )

        val TOUCH_STEPS: Map<Int, (MouseTouchRouter, MotionEvent) -> Unit> = mapOf(
            MotionEvent.ACTION_DOWN to { r, e -> r.press(e) },
            MotionEvent.ACTION_BUTTON_PRESS to { r, e -> r.press(e) },
            MotionEvent.ACTION_MOVE to { r, e -> r.move(e) },
            MotionEvent.ACTION_BUTTON_RELEASE to { r, e -> r.lift(e) },
            MotionEvent.ACTION_UP to { r, _ -> r.engine.mouseTouchUp() },
            MotionEvent.ACTION_CANCEL to { r, _ -> r.engine.mouseTouchUp() },
        )
    }
}

internal fun wheelOf(event: MotionEvent) = event.getAxisValue(MotionEvent.AXIS_VSCROLL)

interface MouseRest {
    fun onLoose(event: MotionEvent)
    fun onGesture(event: MotionEvent)
    fun release() {}
}

class ForwardedMouse(private val engine: KeyMapEngine, private val injector: TouchInjector) : MouseRest {
    private var open: MotionEvent? = null
    private var isDropping = false

    override fun onLoose(event: MotionEvent) {
        if (engine.hasFingersDown) return
        injector.forward(event)
    }

    override fun onGesture(event: MotionEvent) {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) isDropping = engine.hasFingersDown
        if (isDropping) return
        injector.forward(event)
        keep(event)
    }

    private fun keep(event: MotionEvent) {
        open?.recycle()
        open = null
        if (event.actionMasked in ENDS) return
        open = MotionEvent.obtain(event)
    }

    override fun release() {
        isDropping = false
        val last = open ?: return
        open = null
        last.action = MotionEvent.ACTION_CANCEL
        injector.forward(last)
        last.recycle()
    }

    private companion object {
        val ENDS = setOf(MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL)
    }
}

class HiddenMouse(
    private val engine: KeyMapEngine,
    private val handler: Handler,
    private val placeOf: (MotionEvent) -> Pair<Float, Float>,
) : MouseRest {
    override fun onLoose(event: MotionEvent) {
        val axis = wheelOf(event)
        if (event.actionMasked != MotionEvent.ACTION_SCROLL || axis == 0f || engine.isMouseTouching) return
        val (x, y) = placeOf(event)
        val target = (y + Math.signum(axis) * SCROLL_STEP).coerceIn(0f, 1f)
        engine.mouseTouchDown(x, y)
        engine.mouseTouchMove(x, target)
        handler.postDelayed({ engine.mouseTouchUp() }, SCROLL_MS)
    }

    override fun onGesture(event: MotionEvent) = Unit

    private companion object {
        const val SCROLL_STEP = 0.08f
        const val SCROLL_MS = 40L
    }
}
