package org.lineageos.pckeymapper

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.PointF
import android.hardware.input.InputManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.MotionEvent
import java.lang.reflect.InvocationTargetException
import org.lineageos.pckeymapper.core.TouchAction
import org.lineageos.pckeymapper.core.TouchFrame
import org.lineageos.pckeymapper.core.TouchPoint

/**
 * Turns the touch frames of the engine into real multi-pointer MotionEvents (touchscreen source) and
 * injects them through InputManager when privileged (INJECT_EVENTS), falling back to continuous
 * multi-stroke AccessibilityService.dispatchGesture on standard unprivileged Android devices.
 */
class TouchInjector(
    private val inputManager: InputManager,
    private val service: AccessibilityService? = null,
) {
    private var downTime = 0L
    private var canUseInputManager = injectInputEventMethod != null
    private val fallback = service?.let { FallbackTouchDispatcher(it) }

    /** The fingers still down after the last frame, and the window they went down in. Read by the crash guard. */
    @Volatile
    private var open: OpenStream? = null

    private class OpenStream(val pointers: List<TouchPoint>, val window: GameWindow)

    /** [window] is the game window now; the frame's points are fractions of it. */
    fun inject(frame: TouchFrame, window: GameWindow) {
        val now = SystemClock.uptimeMillis()
        if (frame.action == TouchAction.DOWN && frame.pointers.size == 1) downTime = now
        if (canUseInputManager) {
            val event = buildEvent(frame, window, now)
            val injected = tryInjectEvent(event)
            event.recycle()
            if (injected) {
                open = findOpen(frame, window)
                return
            }
        }
        fallback?.inject(frame, window)
    }

    private fun tryInjectEvent(event: InputEvent): Boolean {
        val method = injectInputEventMethod ?: return false
        return try {
            method.invoke(inputManager, event, INJECT_INPUT_EVENT_MODE_ASYNC)
            true
        } catch (e: InvocationTargetException) {
            if (e.cause is SecurityException) {
                canUseInputManager = false
            }
            false
        } catch (_: Throwable) {
            canUseInputManager = false
            false
        }
    }

    private fun findOpen(frame: TouchFrame, window: GameWindow): OpenStream? {
        val down = frame.pointers.filterNot { frame.action == TouchAction.UP && it.id == frame.pointerId }
        return down.takeIf { it.isNotEmpty() }?.let { OpenStream(it, window) }
    }

    /**
     * The process is dying with fingers down (a held fire button and the aim's finger): the stream is cancelled.
     */
    fun cancelOpen() {
        fallback?.cancelAll()
        val stream = open ?: return
        open = null
        if (!canUseInputManager) return
        val frame = TouchFrame(TouchAction.MOVE, stream.pointers.first().id, stream.pointers)
        val event = buildEvent(frame, stream.window, SystemClock.uptimeMillis())
        event.action = MotionEvent.ACTION_CANCEL
        tryInjectEvent(event)
        event.recycle()
    }

    /**
     * A mouse event the service took, handed on to the game as it was.
     */
    fun forward(event: MotionEvent) {
        if (!canUseInputManager) return
        tryInjectEvent(event)
    }

    /**
     * Emulates multi-touch hold, move, and release using chained [GestureDescription.StrokeDescription]
     * continuations (`willContinue = true` -> `continueStroke`).
     */
    private class FallbackTouchDispatcher(private val service: AccessibilityService) {
        private val handler = Handler(Looper.getMainLooper())
        private val maxStrokes = GestureDescription.getMaxStrokeCount().coerceAtLeast(1)

        /** Current desired positions of pointers that should remain down. */
        private val targetPointers = LinkedHashMap<Int, PointF>()

        /** Strokes currently held open in Android's MotionEventInjector. */
        private val activeStrokes = LinkedHashMap<Int, ActiveStroke>()

        /** Quick DOWN->UP taps that completed while a dispatch frame was still in-flight. */
        private val pendingTaps = LinkedHashMap<Int, Pair<PointF, PointF>>()

        /** Per-pointer screen offset used when an infinite-pan finger (aim/look) hits window edges. */
        private val pointerOffsets = mutableMapOf<Int, PointF>()
        private val reanchorIds = mutableSetOf<Int>()

        private var isDispatching = false
        private var needsFlush = false
        private var consecutiveCancels = 0

        private class ActiveStroke(
            val stroke: GestureDescription.StrokeDescription,
            val endX: Float,
            val endY: Float,
        )

        fun inject(frame: TouchFrame, window: GameWindow) {
            if (window.bounds.width() <= 0 || window.bounds.height() <= 0) return
            when (frame.action) {
                TouchAction.DOWN -> {
                    pointerOffsets[frame.pointerId] = PointF(0f, 0f)
                    reanchorIds.remove(frame.pointerId)
                    val pt = frame.pointers.firstOrNull { it.id == frame.pointerId } ?: return
                    val screen = toSafeScreen(frame.pointerId, pt, window, allowReanchor = false)
                    targetPointers[frame.pointerId] = screen
                    pendingTaps.remove(frame.pointerId)
                }
                TouchAction.MOVE -> {
                    frame.pointers.forEach { pt ->
                        if (pt.id in targetPointers) {
                            val screen = toSafeScreen(pt.id, pt, window, allowReanchor = true)
                            targetPointers[pt.id] = screen
                        }
                    }
                }
                TouchAction.UP -> {
                    val downPt = targetPointers.remove(frame.pointerId)
                    val framePt = frame.pointers.firstOrNull { it.id == frame.pointerId }
                    val upScreen = if (framePt != null) {
                        toSafeScreen(frame.pointerId, framePt, window, allowReanchor = false)
                    } else {
                        downPt
                    }
                    pointerOffsets.remove(frame.pointerId)
                    reanchorIds.remove(frame.pointerId)
                    if (frame.pointerId !in activeStrokes && downPt != null && upScreen != null) {
                        pendingTaps[frame.pointerId] = downPt to upScreen
                    }
                }
            }
            flush()
        }

        fun cancelAll() {
            targetPointers.clear()
            pendingTaps.clear()
            pointerOffsets.clear()
            reanchorIds.clear()
            if (activeStrokes.isEmpty()) return
            if (isDispatching) {
                needsFlush = true
            } else {
                flush()
            }
        }

        private fun toSafeScreen(
            id: Int,
            point: TouchPoint,
            window: GameWindow,
            allowReanchor: Boolean,
        ): PointF {
            val bounds = window.bounds
            val inset = minOf(EDGE_INSET_PX, bounds.width() / 4f, bounds.height() / 4f).coerceAtLeast(1f)
            val minX = (bounds.left + inset).coerceAtLeast(1f)
            val maxX = (bounds.right - inset).coerceAtLeast(minX)
            val minY = (bounds.top + inset).coerceAtLeast(1f)
            val maxY = (bounds.bottom - inset).coerceAtLeast(minY)

            val rawX = bounds.left + point.x * bounds.width()
            val rawY = bounds.top + point.y * bounds.height()
            val safeRawX = if (rawX.isFinite()) rawX else bounds.centerX().toFloat()
            val safeRawY = if (rawY.isFinite()) rawY else bounds.centerY().toFloat()

            val offset = pointerOffsets.getOrPut(id) { PointF(0f, 0f) }
            var sx = safeRawX + offset.x
            var sy = safeRawY + offset.y

            if (allowReanchor && (sx < minX || sx > maxX || sy < minY || sy > maxY)) {
                val centerX = bounds.centerX().toFloat().coerceIn(minX, maxX)
                val centerY = bounds.centerY().toFloat().coerceIn(minY, maxY)
                offset.x = centerX - safeRawX
                offset.y = centerY - safeRawY
                sx = centerX
                sy = centerY
                if (id in activeStrokes) {
                    reanchorIds.add(id)
                }
            }

            return PointF(sx.coerceIn(minX, maxX), sy.coerceIn(minY, maxY))
        }

        private fun flush() {
            if (isDispatching) {
                needsFlush = true
                return
            }
            if (!hasPendingWork()) return

            val builder = GestureDescription.Builder()
            val nextActive = LinkedHashMap<Int, ActiveStroke>()
            var strokeCount = 0

            // 1. Continue existing open strokes (keep held, move, or lift cleanly)
            for ((id, active) in activeStrokes) {
                if (strokeCount >= maxStrokes) break
                val target = targetPointers[id]
                val shouldLiftForReanchor = reanchorIds.remove(id)
                if (target != null && !shouldLiftForReanchor) {
                    val path = buildPath(active.endX, active.endY, target.x, target.y)
                    val continued = active.stroke.continueStroke(path, 0L, STEP_MS, true)
                    builder.addStroke(continued)
                    nextActive[id] = ActiveStroke(continued, target.x, target.y)
                } else {
                    val path = buildPath(active.endX, active.endY, active.endX, active.endY)
                    val ended = active.stroke.continueStroke(path, 0L, UP_MS, false)
                    builder.addStroke(ended)
                    if (shouldLiftForReanchor && target != null) {
                        needsFlush = true
                    }
                }
                strokeCount++
            }

            // 2. Start new held strokes (ACTION_DOWN / ACTION_POINTER_DOWN)
            for ((id, pos) in targetPointers) {
                if (strokeCount >= maxStrokes) break
                if (id in activeStrokes) continue
                val path = buildPath(pos.x, pos.y, pos.x, pos.y)
                val started = GestureDescription.StrokeDescription(path, 0L, STEP_MS, true)
                builder.addStroke(started)
                nextActive[id] = ActiveStroke(started, pos.x, pos.y)
                strokeCount++
            }

            // 3. Dispatch any quick taps that both pressed and released while previous gesture was in-flight
            if (pendingTaps.isNotEmpty() && strokeCount < maxStrokes) {
                val iter = pendingTaps.entries.iterator()
                while (iter.hasNext() && strokeCount < maxStrokes) {
                    val (_, span) = iter.next()
                    val path = buildPath(span.first.x, span.first.y, span.second.x, span.second.y)
                    builder.addStroke(GestureDescription.StrokeDescription(path, 0L, TAP_MS, false))
                    iter.remove()
                    strokeCount++
                }
            }

            if (strokeCount == 0) return

            isDispatching = true
            needsFlush = needsFlush || pendingTaps.isNotEmpty()

            val dispatched = runCatching {
                service.dispatchGesture(
                    builder.build(),
                    object : AccessibilityService.GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            isDispatching = false
                            consecutiveCancels = 0
                            activeStrokes.clear()
                            activeStrokes.putAll(nextActive)
                            if (needsFlush) {
                                needsFlush = false
                                flush()
                            }
                        }

                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            isDispatching = false
                            activeStrokes.clear()
                            consecutiveCancels++
                            if (needsFlush && consecutiveCancels <= MAX_CANCEL_RETRIES) {
                                needsFlush = false
                                flush()
                            } else {
                                needsFlush = false
                            }
                        }
                    },
                    handler,
                )
            }.getOrDefault(false)

            if (!dispatched) {
                isDispatching = false
                needsFlush = false
                activeStrokes.clear()
            }
        }

        private fun hasPendingWork(): Boolean {
            if (pendingTaps.isNotEmpty() || reanchorIds.isNotEmpty()) return true
            if (activeStrokes.size != targetPointers.size) return true
            for ((id, active) in activeStrokes) {
                val target = targetPointers[id] ?: return true
                val dx = target.x - active.endX
                val dy = target.y - active.endY
                if (dx * dx + dy * dy >= MOVE_EPSILON_SQ) return true
            }
            return false
        }

        private fun buildPath(fromX: Float, fromY: Float, toX: Float, toY: Float): Path =
            Path().apply {
                val sx = fromX.coerceAtLeast(0f)
                val sy = fromY.coerceAtLeast(0f)
                val ex = toX.coerceAtLeast(0f)
                val ey = toY.coerceAtLeast(0f)
                moveTo(sx, sy)
                if (sx != ex || sy != ey) {
                    lineTo(ex, ey)
                }
            }

        private companion object {
            const val STEP_MS = 12L
            const val UP_MS = 8L
            const val TAP_MS = 24L
            const val EDGE_INSET_PX = 4f
            const val MOVE_EPSILON_SQ = 0.25f
            const val MAX_CANCEL_RETRIES = 2
        }
    }

    private fun buildEvent(frame: TouchFrame, window: GameWindow, now: Long): MotionEvent {
        val count = frame.pointers.size
        val properties = Array(count) { MotionEvent.PointerProperties() }
        val coords = Array(count) { MotionEvent.PointerCoords() }
        frame.pointers.forEachIndexed { index, point ->
            properties[index].id = point.id
            properties[index].toolType = MotionEvent.TOOL_TYPE_FINGER
            coords[index].x = window.bounds.left + point.x * window.bounds.width()
            coords[index].y = window.bounds.top + point.y * window.bounds.height()
            coords[index].pressure = 1f
            coords[index].size = 1f
        }
        val index = frame.pointers.indexOfFirst { it.id == frame.pointerId }.coerceAtLeast(0)
        val event = MotionEvent.obtain(
            downTime, now, encodeAction(frame.action, index, count), count, properties, coords,
            0, 0, 1f, 1f, DEVICE_ID, 0, InputDevice.SOURCE_TOUCHSCREEN, 0,
        )
        runCatching { setDisplayIdMethod?.invoke(event, window.displayId) }
        return event
    }

    /** The first finger down and the last finger up are plain DOWN and UP, the others carry their index. */
    private fun encodeAction(action: TouchAction, index: Int, count: Int): Int {
        val shifted = index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
        val isOnly = count == 1
        return when (action) {
            TouchAction.MOVE -> MotionEvent.ACTION_MOVE
            TouchAction.DOWN -> if (isOnly) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_POINTER_DOWN or shifted
            TouchAction.UP -> if (isOnly) MotionEvent.ACTION_UP else MotionEvent.ACTION_POINTER_UP or shifted
        }
    }

    private companion object {
        const val DEVICE_ID = 0
        const val INJECT_INPUT_EVENT_MODE_ASYNC = 0

        val injectInputEventMethod = runCatching {
            InputManager::class.java.getMethod(
                "injectInputEvent",
                InputEvent::class.java,
                Int::class.javaPrimitiveType,
            )
        }.getOrNull()

        val setDisplayIdMethod = runCatching {
            MotionEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType)
        }.getOrNull()
    }
}
