package org.lineageos.pckeymapper.core

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

enum class TouchAction { DOWN, MOVE, UP }

/** A finger, as a fraction of the game window. */
data class TouchPoint(val id: Int, val x: Float, val y: Float)

/**
 * One step of the touch stream. [pointers] is every finger down at that moment, the one that goes up
 * included (the way Android's POINTER_UP lists it), in pointer id order.
 */
data class TouchFrame(val action: TouchAction, val pointerId: Int, val pointers: List<TouchPoint>)

/** The fingers that are down. Ids stay the same from down to up. */
class TouchSurface(private val onFrame: (TouchFrame) -> Unit) {
    private val points = sortedMapOf<Int, TouchPoint>()

    fun isDown(id: Int): Boolean = points.containsKey(id)

    val isEmpty: Boolean get() = points.isEmpty()

    fun down(id: Int, x: Float, y: Float) {
        if (isDown(id)) return
        points[id] = TouchPoint(id, x, y)
        onFrame(TouchFrame(TouchAction.DOWN, id, points.values.toList()))
    }

    fun move(id: Int, x: Float, y: Float) {
        if (!isDown(id)) return
        points[id] = TouchPoint(id, x, y)
        onFrame(TouchFrame(TouchAction.MOVE, id, points.values.toList()))
    }

    fun up(id: Int) {
        if (!isDown(id)) return
        val snapshot = points.values.toList()
        points.remove(id)
        onFrame(TouchFrame(TouchAction.UP, id, snapshot))
    }

    fun releaseAll() = points.keys.toList().forEach(::up)
}

/** Hands out the lowest free finger id, so a control keeps its id while it is held. */
class PointerPool(private val size: Int = MAX_FINGERS) {
    private val used = BooleanArray(size)

    fun acquire(): Int? {
        val free = used.indexOfFirst { !it }
        if (free < 0) return null
        used[free] = true
        return free
    }

    fun release(id: Int) {
        if (id in 0 until size) used[id] = false
    }

    companion object {
        const val MAX_FINGERS = 10
    }
}

class EngineEnv(
    val surface: TouchSurface,
    val pool: PointerPool,
    val window: () -> WindowSize,
    val isAimActive: () -> Boolean,
    val sensitivity: Float,
    val clock: () -> Long,
    /** A control started or stopped looking (free look): the engine reroutes the mouse and the aim state. */
    val onLookChanged: () -> Unit = {},
)

interface ControlHandler {
    val bindings: List<Binding>
    fun onBinding(binding: Binding, isDown: Boolean) {}
    fun onMouseMove(dx: Float, dy: Float) {}
    fun onTick(now: Long) {}

    /** True when this control takes the mouse wheel. */
    val takesWheel: Boolean get() = false

    /** The wheel turned: [vertical] and [horizontal] are the scroll axes of the event (positive is up and right). */
    fun onWheel(vertical: Float, horizontal: Float) {}

    /** The mouse started or stopped aiming: whatever depends on the mouse lets go. */
    fun onAimChanged() {}

    /** True while this control holds the mouse for itself (free look). */
    val isLooking: Boolean get() = false

    /** True when [isLooking] needs the mouse captured. A look held from a gamepad does not. */
    val needsMouseForLook: Boolean get() = true

    /** The analog axes this control reads. */
    val axes: List<Int> get() = emptyList()

    /** True while this control follows the mouse pointer (a skill cast held). */
    val wantsPointer: Boolean get() = false

    /** The pointer is at ([x], [y]), as fractions of the window (outside 0..1 when it is off the window). */
    fun onPointer(x: Float, y: Float) {}

    /** An analog axis moved: [value] is -1 to 1 (0 to 1 for a trigger). */
    fun onAxis(axis: Int, value: Float) {}

    /** Some control started or stopped looking: the normal aim lets its finger go while another one looks. */
    fun onLookChanged(isOtherLooking: Boolean) {}

    /** True while this control still needs the tick: a key held for autofire, a gesture running, a finger down. */
    val isActive: Boolean get() = false

    fun releaseAll()
}

/** A finger that one control holds: takes an id on down and gives it back on up. */
class HeldFinger(private val env: EngineEnv) {
    var id: Int? = null
        private set

    val isDown: Boolean get() = id != null

    fun press(x: Float, y: Float): Boolean {
        if (isDown) return true
        val acquired = env.pool.acquire() ?: return false
        id = acquired
        env.surface.down(acquired, x, y)
        return true
    }

    fun moveTo(x: Float, y: Float) {
        val current = id ?: return
        env.surface.move(current, x, y)
    }

    fun lift() {
        val current = id ?: return
        env.surface.up(current)
        env.pool.release(current)
        id = null
    }
}

/**
 * A held key or button puts a finger on the point and keeps it there, still, until it is let go. While aiming the
 * mouse keeps moving the aim's finger meanwhile, so a tap on the fire button fires the way the aim's own fire does.
 */
class TapHandler(private val control: TapControl, private val env: EngineEnv) : ControlHandler {
    private val finger = HeldFinger(env)
    private var isHeld = false
    private var lastEdgeAt = 0L
    override val bindings = listOfNotNull(control.binding)

    val isRepeating: Boolean get() = control.repeatMs > 0
    override val isActive: Boolean get() = isHeld && isRepeating

    override fun onBinding(binding: Binding, isDown: Boolean) {
        isHeld = isDown && !isBlockedByAim(binding)
        if (!isHeld) return finger.lift()
        lastEdgeAt = env.clock()
        finger.press(control.x, control.y)
    }

    /** Autofire: each half of the interval the finger changes sides, so a full down and up takes repeatMs. */
    override fun onTick(now: Long) {
        if (!isHeld || !isRepeating || now - lastEdgeAt < control.repeatMs / 2) return
        lastEdgeAt = now
        if (finger.isDown) finger.lift() else finger.press(control.x, control.y)
    }

    /** A mouse button only fires while the mouse is captured for aiming. */
    private fun isBlockedByAim(binding: Binding) = binding is Binding.Mouse && !env.isAimActive()

    override fun onAimChanged() {
        if (control.binding !is Binding.Mouse) return
        isHeld = false
        finger.lift()
    }

    override fun releaseAll() {
        isHeld = false
        finger.lift()
    }
}

/** The two axes of an analog stick, with a dead zone: the deflection is 0 inside it and grows to 1 at the edge. */
class StickInput(private val stick: Binding.Stick?) {
    private var rawX = 0f
    private var rawY = 0f

    val axes: List<Int> = listOfNotNull(stick?.x, stick?.y)

    fun set(axis: Int, value: Float) {
        if (axis == stick?.x) rawX = value
        if (axis == stick?.y) rawY = value
    }

    val isDeflected: Boolean get() = hypot(rawX, rawY) > DEAD_ZONE

    /** How far the stick is pushed, 0 to 1, with the dead zone taken out. */
    val magnitude: Float
        get() {
            val length = min(hypot(rawX, rawY), 1f)
            return if (length <= DEAD_ZONE) 0f else (length - DEAD_ZONE) / (1f - DEAD_ZONE)
        }

    /** The direction the stick points, as a unit vector (0, 0 when it is not pushed). */
    val direction: Pair<Float, Float>
        get() {
            val length = hypot(rawX, rawY)
            return if (length <= DEAD_ZONE) 0f to 0f else rawX / length to rawY / length
        }

    fun reset() {
        rawX = 0f
        rawY = 0f
    }

    companion object {
        const val DEAD_ZONE = 0.15f
    }
}

/** A stick that turns a camera finger: the deflection is a speed, applied on each tick. */
class StickLook(private val env: EngineEnv, stick: Binding.Stick?) {
    private val input = StickInput(stick)
    private var lastAt = 0L

    val axes: List<Int> get() = input.axes
    val isDeflected: Boolean get() = input.isDeflected

    fun onAxis(axis: Int, value: Float) {
        val wasDeflected = input.isDeflected
        input.set(axis, value)
        if (!wasDeflected && input.isDeflected) lastAt = env.clock()
    }

    fun drive(now: Long, look: LookFinger) {
        if (!input.isDeflected) return
        val seconds = (now - lastAt).coerceIn(0L, MAX_STEP_MS) / 1000f
        lastAt = now
        val (dx, dy) = input.direction
        val speed = input.magnitude * SPEED_PX_PER_S * seconds
        look.move(dx * speed, dy * speed)
    }

    fun reset() = input.reset()

    companion object {
        /** Pixels of mouse movement a fully pushed stick stands for, per second. */
        const val SPEED_PX_PER_S = 1400f
        const val MAX_STEP_MS = 50L
    }
}

class JoystickHandler(private val control: JoystickControl, private val env: EngineEnv) : ControlHandler {
    private val finger = HeldFinger(env)
    private val held = mutableSetOf<Binding>()
    private val stick = StickInput(control.stick)
    override val bindings = listOfNotNull(control.up, control.left, control.down, control.right)
    override val axes: List<Int> get() = stick.axes

    override fun onBinding(binding: Binding, isDown: Boolean) {
        if (isDown) held.add(binding) else held.remove(binding)
        refresh()
    }

    override fun onAxis(axis: Int, value: Float) {
        stick.set(axis, value)
        refresh()
    }

    /** The analog stick wins while it is pushed (the distance follows the deflection); the keys always reach the edge. */
    private fun refresh() {
        val (dx, dy) = if (stick.isDeflected) stick.direction else keyDirection()
        if (dx == 0f && dy == 0f) return release()
        val window = env.window()
        if (window.isEmpty) return
        val length = hypot(dx, dy)
        val reach = control.radius * window.shortSide * (if (stick.isDeflected) stick.magnitude else 1f)
        if (!finger.isDown) {
            if (!finger.press(control.x, control.y)) return
        }
        finger.moveTo(
            Geometry.clampUnit(control.x + dx / length * reach / window.width),
            Geometry.clampUnit(control.y + dy / length * reach / window.height),
        )
    }

    private fun keyDirection() = axisOf(control.right, control.left) to axisOf(control.down, control.up)

    private fun axisOf(positive: Binding?, negative: Binding?): Float =
        (if (positive in held) 1f else 0f) - (if (negative in held) 1f else 0f)

    private fun release() {
        finger.moveTo(control.x, control.y)
        finger.lift()
    }

    override fun releaseAll() {
        held.clear()
        stick.reset()
        finger.lift()
    }
}

/** A skill cast: the key puts a finger on the skill button, the pointer drags it, letting go lifts (casts). */
class SkillHandler(private val control: SkillControl, private val env: EngineEnv) : ControlHandler {
    private val finger = HeldFinger(env)
    private var isHeld = false
    override val bindings = listOfNotNull(control.binding, control.cancelKey)
    override val wantsPointer: Boolean get() = isHeld

    override fun onBinding(binding: Binding, isDown: Boolean) {
        if (binding == control.binding) return if (isDown) start() else end()
        if (isDown) cancel()
    }

    private fun start() {
        if (isHeld || !finger.press(control.x, control.y)) return
        isHeld = true
    }

    private fun end() {
        isHeld = false
        finger.lift()
    }

    /** The cancel key: the finger goes to the cancel button (or back to the skill button) and lifts there. */
    private fun cancel() {
        if (!isHeld) return
        val (x, y) = findCancelPoint() ?: (control.x to control.y)
        finger.moveTo(x, y)
        end()
    }

    override fun onPointer(x: Float, y: Float) {
        if (!isHeld) return
        val window = env.window()
        if (window.isEmpty) return
        val (targetX, targetY) = findTarget(x, y, window)
        finger.moveTo(targetX, targetY)
    }

    private fun findCancelPoint(): Pair<Float, Float>? {
        val x = control.cancelX ?: return null
        val y = control.cancelY ?: return null
        return x to y
    }

    private fun findTarget(x: Float, y: Float, window: WindowSize): Pair<Float, Float> {
        val cancel = findCancelPoint()
        val zone = SkillControl.CANCEL_ZONE * window.shortSide
        val isInZone = cancel != null &&
            hypot((x - cancel.first) * window.width, (y - cancel.second) * window.height) <= zone
        if (isInZone) return cancel!!
        val dx = (x - control.centerX) * window.width
        val dy = (y - control.centerY) * window.height
        val distance = hypot(dx, dy)
        if (distance == 0f) return control.x to control.y
        val reach = control.reach * window.shortSide * min(distance / (control.range * window.shortSide), 1f)
        return Geometry.clampUnit(control.x + dx / distance * reach / window.width) to
            Geometry.clampUnit(control.y + dy / distance * reach / window.height)
    }

    override fun releaseAll() = end()
}

/**
 * The camera finger of aim and free look, held the way BlueStacks holds it. It goes down once, on the first move, a touch
 * slop behind the middle of its region, and stays down until the aim ends: every mouse event moves it at once, by the
 * whole step, with no rounding and no wall. It may leave the region, the window and the screen (negative or past the
 * size): Android keeps sending the moves of a touch to the window it went down in, and the game turns by the distance,
 * so the camera never stalls at an edge and never loses a step to a new touch. Lifting is for the owner (aim off, look
 * handed over, layout or game changed, service stopped), and for the rare drift past [DRIFT_LIMIT_PX].
 */
class LookFinger(
    private val env: EngineEnv,
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    private val sensitivityX: Float,
    private val sensitivityY: Float,
) {
    private val finger = HeldFinger(env)
    private val centerX = (left + right) / 2f
    private val centerY = (top + bottom) / 2f
    // Doubles: thousands of small steps add up far from the middle without float rounding piling up.
    private var x = 0.0
    private var y = 0.0

    val isDown: Boolean get() = finger.isDown

    fun move(dx: Float, dy: Float) {
        val window = env.window()
        if (window.isEmpty) return
        val stepX = dx * sensitivityX * env.sensitivity / window.width
        val stepY = dy * sensitivityY * env.sensitivity / window.height
        if (!finger.isDown) return pressAtCenter(stepX, stepY, window)
        x += stepX
        y += stepY
        if (!isTooFar(window)) return finger.moveTo(x.toFloat(), y.toFloat())
        finger.lift()
        pressAtCenter(stepX, stepY, window)
    }

    /**
     * A new touch for a step: it goes down a touch slop behind the middle (against the step) and the step's move
     * crosses the slop right away, so the game turns the camera on the first move instead of eating it.
     */
    private fun pressAtCenter(stepX: Float, stepY: Float, window: WindowSize) {
        val (backX, backY) = findSlopBehind(stepX, stepY, window)
        if (!finger.press(Geometry.clampUnit(centerX - backX), Geometry.clampUnit(centerY - backY))) return
        x = (centerX + stepX).toDouble()
        y = (centerY + stepY).toDouble()
        finger.moveTo(x.toFloat(), y.toFloat())
    }

    /** The touch slop as a step of the same direction as ([stepX], [stepY]), in fractions of the window. */
    private fun findSlopBehind(stepX: Float, stepY: Float, window: WindowSize): Pair<Float, Float> {
        val length = hypot(stepX * window.width, stepY * window.height)
        if (length == 0f) return 0f to 0f
        val scale = TOUCH_SLOP_PX / length
        return stepX * scale to stepY * scale
    }

    private fun isTooFar(window: WindowSize) =
        abs(x * window.width) > DRIFT_LIMIT_PX || abs(y * window.height) > DRIFT_LIMIT_PX

    fun lift() = finger.lift()

    companion object {
        /** A little more than the usual touch slop (8 dp at 160 dpi, Unity's 10 px drag threshold). */
        const val TOUCH_SLOP_PX = 12f

        /**
         * How far from the window's corner, in pixels, the held finger may drift before it lifts and goes down again in
         * the middle. Several full turns in one direction for usual sensitivities, so it is rare. It keeps the screen
         * coordinates inside 16 bits (±32767) even with the window a 4K screen's width away from the screen's corner,
         * for games that keep touches in 16-bit integers, and the float a MotionEvent carries is still exact to about
         * 1/500 px there.
         */
        const val DRIFT_LIMIT_PX = 28_000f
    }
}

/**
 * The aim, the way BlueStacks' "Aim, Pan and Shoot" plays it. The camera finger follows the mouse (and the stick). The
 * fire binding puts a second finger down at the fire point and holds it there, still, until it is let go; the camera
 * finger is never stopped or lifted for it, so the player turns and pulls against the recoil while firing. Neither
 * finger knows the other: the camera finger's rare re-anchor (past [LookFinger.DRIFT_LIMIT_PX]) lifts only itself.
 */
class AimHandler(private val control: AimControl, private val env: EngineEnv) : ControlHandler {
    private val look = LookFinger(
        env, control.left, control.top, control.right, control.bottom, control.sensitivity, control.sensitivityY,
    )
    private val pad = StickLook(env, control.stick)
    private val trigger = HeldFinger(env)
    private var isOtherLooking = false

    /** The fire binding, only while there is a fire point to press. */
    override val bindings = listOfNotNull(control.fire?.takeIf { control.firePoint != null })
    override val axes: List<Int> get() = pad.axes
    override val isActive: Boolean get() = pad.isDeflected

    /** A mouse button fires only while aiming (it only reaches the engine then); a key or a pad button always does. */
    override fun onBinding(binding: Binding, isDown: Boolean) {
        val point = control.firePoint
        val isFiring = isDown && point != null && (binding !is Binding.Mouse || env.isAimActive())
        if (!isFiring) return trigger.lift()
        trigger.press(point!!.first, point.second)
    }

    override fun onMouseMove(dx: Float, dy: Float) = look.move(dx, dy)

    override fun onAxis(axis: Int, value: Float) = pad.onAxis(axis, value)

    override fun onTick(now: Long) {
        if (!isOtherLooking) pad.drive(now, look)
    }

    /** Aim off or the mouse freed: both fingers go up, and a mouse fire held stops. */
    override fun onAimChanged() {
        look.lift()
        if (control.fire is Binding.Mouse) trigger.lift()
    }

    override fun onLookChanged(isOtherLooking: Boolean) {
        this.isOtherLooking = isOtherLooking
        if (isOtherLooking) look.lift()
    }

    override fun releaseAll() {
        pad.reset()
        look.lift()
        trigger.lift()
    }
}

/** Free look: the key held turns the mouse into its own camera finger. The engine switches aim on for it and back. */
class FreeLookHandler(private val control: FreeLookControl, private val env: EngineEnv) : ControlHandler {
    private val look = LookFinger(
        env, control.left, control.top, control.right, control.bottom, control.sensitivity, control.sensitivityY,
    )
    private val pad = StickLook(env, control.stick)
    private var isHeld = false
    override val bindings = listOfNotNull(control.binding)
    override val isLooking: Boolean get() = isHeld
    override val needsMouseForLook: Boolean get() = control.binding is Binding.Key
    override val axes: List<Int> get() = pad.axes
    override val isActive: Boolean get() = isHeld && pad.isDeflected

    override fun onBinding(binding: Binding, isDown: Boolean) {
        if (isHeld == isDown) return
        isHeld = isDown
        if (!isDown) look.lift()
        env.onLookChanged()
    }

    override fun onMouseMove(dx: Float, dy: Float) = look.move(dx, dy)

    override fun onAxis(axis: Int, value: Float) = pad.onAxis(axis, value)

    override fun onTick(now: Long) {
        if (isHeld) pad.drive(now, look)
    }

    /** The mouse was given back while the key was held (the aim key): the look ends. */
    override fun onAimChanged() {
        if (env.isAimActive() || !isHeld || !needsMouseForLook) return
        releaseAll()
    }

    override fun releaseAll() {
        pad.reset()
        look.lift()
        if (!isHeld) return
        isHeld = false
        env.onLookChanged()
    }
}

/** Turns keys, mouse buttons and mouse movement into the touch stream of one profile. */
class KeyMapEngine(
    private val profile: Profile,
    clock: () -> Long,
    onFrame: (TouchFrame) -> Unit,
    /** The layout in use changed (the layout key): the host shows which one. */
    private val onSchemeChanged: (Int) -> Unit = {},
) {
    private val surface = TouchSurface(onFrame)
    private var window = WindowSize(0f, 0f)
    private var aimActive = false
    private val env = EngineEnv(surface, PointerPool(), { window }, { aimActive }, profile.sensitivity, clock, ::onLookChanged)
    private var controls: List<Control> = profile.controls
    private var handlers: List<ControlHandler> = buildHandlers()
    private var byBinding: Map<Binding, List<ControlHandler>> = buildRoutes()
    private val held = mutableSetOf<Binding>()
    private var isLookActive = false
    private var isAimForcedByLook = false
    private var aimSuspended = false

    // The release key last pressed, so its key up is taken even if the layout changed while it was held.
    private var heldReleaseKey = KeyCodes.NONE

    val isAimActive: Boolean get() = aimActive
    val hasAim: Boolean get() = controls.any { it is AimControl }

    /** True while the release key freed the mouse: the same key aims again. */
    val isAimSuspended: Boolean get() = aimSuspended

    /** The release key of the layout's aim, KeyCodes.NONE when it has none. */
    val releaseKey: Int get() = controls.firstNotNullOfOrNull { (it as? AimControl)?.releaseKey }?.keyCode ?: KeyCodes.NONE

    /** The layout in use now. */
    var schemeIndex: Int = profile.activeIndex
        private set

    /** Autofire and gestures need the fast tick while they run. */
    val needsFastTick: Boolean get() = controls.any { it.isTimed }

    /** True while some handler needs the tick. When it is false the host can stop its timer until the next input. */
    val isBusy: Boolean get() = handlers.any { it.isActive }

    /** True while a control follows the pointer, so the host has to forward the mouse position. */
    val wantsPointer: Boolean get() = handlers.any { it.wantsPointer }

    /** The pointer moved to ([x], [y]) in fractions of the window. */
    fun onPointer(x: Float, y: Float) = handlers.forEach { it.onPointer(x, y) }

    /** True when a control takes the wheel: it then goes to that control instead of anywhere else. */
    val hasWheel: Boolean get() = handlers.any { it.takesWheel }

    private fun buildHandlers(): List<ControlHandler> = controls.map { it.createHandler(env) }

    private fun buildRoutes(): Map<Binding, List<ControlHandler>> =
        handlers.flatMap { handler -> handler.bindings.map { it to handler } }.groupBy({ it.first }, { it.second })

    fun setWindow(size: WindowSize) {
        window = size
    }

    private val hasSchemes: Boolean get() = profile.schemes.size > 1

    private fun isSchemeKey(keyCode: Int) = hasSchemes && keyCode != KeyCodes.NONE && keyCode == profile.schemeKey

    fun isConsumingKey(keyCode: Int): Boolean =
        isAimKey(keyCode) || isSchemeKey(keyCode) || isReleaseKey(keyCode) || byBinding.containsKey(Binding.Key(keyCode))

    /**
     * The aim key works while the layout has an aim, and also while the aim is on in a layout without one (the
     * layout key was pressed while aiming), so the mouse can always be given back. Its release follows its press.
     */
    private fun isAimKey(keyCode: Int) = keyCode == profile.aimToggleKey && (hasAim || aimActive || AIM_KEY in held)

    /**
     * The release key frees the mouse only while aiming, and aims again while freed; otherwise it is an ordinary key.
     * A key that another control of the layout uses stays that control's. Its release follows its press.
     */
    private fun isReleaseKey(keyCode: Int): Boolean {
        if (RELEASE_KEY in held) return keyCode == heldReleaseKey
        val isMapped = byBinding.containsKey(Binding.Key(keyCode))
        return keyCode != KeyCodes.NONE && keyCode == releaseKey && !isMapped && (aimActive || aimSuspended)
    }

    /** True when the key belongs to the mapping and must not reach the game. */
    fun onKey(keyCode: Int, isDown: Boolean): Boolean {
        if (isSchemeKey(keyCode)) return onSchemeKey(isDown)
        if (isAimKey(keyCode)) return onAimKey(isDown)
        if (isReleaseKey(keyCode)) return onReleaseKey(keyCode, isDown)
        return dispatchBinding(Binding.Key(keyCode), isDown)
    }

    /**
     * Frees the mouse (both aim fingers up, pointer back, clicks as usual outside aim) or aims again. Nothing reaches
     * the game: the key is taken and no finger goes down for it.
     */
    private fun onReleaseKey(keyCode: Int, isDown: Boolean): Boolean {
        val isRepeat = isDown && !held.add(RELEASE_KEY)
        if (!isDown) held.remove(RELEASE_KEY)
        if (!isDown || isRepeat) return true
        heldReleaseKey = keyCode
        isAimForcedByLook = false
        val isFreeing = aimActive
        setAimActive(!isFreeing)
        aimSuspended = isFreeing
        return true
    }

    private fun onSchemeKey(isDown: Boolean): Boolean {
        val isRepeat = isDown && !held.add(SCHEME_KEY)
        if (!isDown) held.remove(SCHEME_KEY)
        if (isDown && !isRepeat) cycleScheme()
        return true
    }

    /** Lets go of everything the old layout held, then plays the next one. The aim stays as it was. */
    fun cycleScheme() = switchScheme((schemeIndex + 1) % profile.schemes.size)

    private fun switchScheme(index: Int) {
        if (index == schemeIndex) return
        handlers.forEach { it.releaseAll() }
        schemeIndex = index
        controls = profile.schemes[index].controls
        handlers = buildHandlers()
        byBinding = buildRoutes()
        isLookActive = false
        isAimForcedByLook = false
        // A layout without an aim has no release key to aim again with: the mouse is simply free there.
        if (!hasAim) aimSuspended = false
        onSchemeChanged(index)
    }

    private fun onAimKey(isDown: Boolean): Boolean {
        val isRepeat = isDown && !held.add(AIM_KEY)
        if (!isDown) held.remove(AIM_KEY)
        if (isDown && !isRepeat) {
            isAimForcedByLook = false
            aimSuspended = false
            setAimActive(!aimActive)
        }
        return true
    }

    /** True when the button belongs to the mapping. Only mapped while the mouse is aiming. */
    fun onMouseButton(button: Int, isDown: Boolean): Boolean {
        if (!aimActive) return false
        return dispatchBinding(Binding.Mouse(button), isDown)
    }

    /** A gamepad button went down or up. True when the mapping takes it. */
    fun onPadButton(keyCode: Int, isDown: Boolean): Boolean = dispatchBinding(Binding.Pad(keyCode), isDown)

    /** True when some control of the layout reads a gamepad axis, so the host has to forward them. */
    val usesPadAxes: Boolean get() = handlers.any { it.axes.isNotEmpty() } || byBinding.keys.any { it is Binding.Axis }

    /**
     * A gamepad axis moved. Analog controls read the value; a binding on one direction of the axis is down while
     * the axis is pushed past ON_AT and up again below OFF_AT, so a worn stick or a trigger does not flutter.
     */
    fun onPadAxis(axis: Int, value: Float) {
        handlers.filter { axis in it.axes }.forEach { it.onAxis(axis, value) }
        AXIS_SIGNS.forEach { sign -> updateAxisButton(Binding.Axis(axis, sign), value * sign) }
    }

    private fun updateAxisButton(binding: Binding.Axis, pushed: Float) {
        if (!byBinding.containsKey(binding)) return
        val isDown = binding in held
        if (!isDown && pushed >= AXIS_ON_AT) dispatchBinding(binding, true)
        if (isDown && pushed <= AXIS_OFF_AT) dispatchBinding(binding, false)
    }

    private fun dispatchBinding(binding: Binding, isDown: Boolean): Boolean {
        val targets = byBinding[binding] ?: return false
        val isRepeat = isDown && !held.add(binding)
        if (!isDown) held.remove(binding)
        if (!isRepeat) targets.forEach { it.onBinding(binding, isDown) }
        return true
    }

    /** The wheel goes to the first control that takes it, and only to that one. */
    fun onWheel(vertical: Float, horizontal: Float) {
        handlers.firstOrNull { it.takesWheel }?.onWheel(vertical, horizontal)
    }

    /**
     * A free look held takes the mouse; otherwise every control does (the aim's camera finger). Fingers held on
     * buttons, the fire included, never move with it.
     */
    fun onMouseMove(dx: Float, dy: Float) {
        if (!aimActive) return
        handlers.filter { it.isLooking }.ifEmpty { handlers }.forEach { it.onMouseMove(dx, dy) }
    }

    /**
     * The first free look held turns the aim on when it was off (and remembers to turn it off again); the
     * last one released puts the mouse back the way it was. The normal aim lets its finger go meanwhile.
     */
    private fun onLookChanged() {
        val isLooking = handlers.any { it.isLooking }
        if (isLooking == isLookActive) return
        isLookActive = isLooking
        if (isLooking && !aimActive && handlers.any { it.isLooking && it.needsMouseForLook }) {
            isAimForcedByLook = true
            setAimActive(true)
        }
        handlers.forEach { it.onLookChanged(isLooking) }
        if (isLooking || !isAimForcedByLook) return
        isAimForcedByLook = false
        setAimActive(false)
    }

    /** The mouse as one finger (outside aim): x and y are fractions of the window. Ignored while aiming. */
    fun mouseTouchDown(x: Float, y: Float) {
        if (aimActive) return
        surface.down(MOUSE_TOUCH_ID, x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
    }

    fun mouseTouchMove(x: Float, y: Float) = surface.move(MOUSE_TOUCH_ID, x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))

    fun mouseTouchUp() = surface.up(MOUSE_TOUCH_ID)

    val isMouseTouching: Boolean get() = surface.isDown(MOUSE_TOUCH_ID)

    /** True while any finger is down: a mapped control's or the mouse's. */
    val hasFingersDown: Boolean get() = !surface.isEmpty

    fun onTick(now: Long) = handlers.forEach { it.onTick(now) }

    fun setAimActive(active: Boolean) {
        if (aimActive == active) return
        aimActive = active
        if (active) mouseTouchUp()
        held.removeAll { it is Binding.Mouse }
        handlers.forEach { it.onAimChanged() }
    }

    fun releaseAll() {
        handlers.forEach { it.releaseAll() }
        mouseTouchUp()
        held.clear()
        aimActive = false
        aimSuspended = false
        isLookActive = false
        isAimForcedByLook = false
    }

    companion object {
        /** Beyond the ids of the pool, so the mouse finger never takes one of a mapped key. */
        const val MOUSE_TOUCH_ID = 20

        // Stands for the aim toggle key in the held set (key code 0 is never a real key).
        const val AXIS_ON_AT = 0.6f
        const val AXIS_OFF_AT = 0.4f
        private val AXIS_SIGNS = listOf(-1, 1)
        private val AIM_KEY = Binding.Key(KeyCodes.NONE)
        private val SCHEME_KEY = Binding.Key(-1)
        private val RELEASE_KEY = Binding.Key(-2)
    }
}
