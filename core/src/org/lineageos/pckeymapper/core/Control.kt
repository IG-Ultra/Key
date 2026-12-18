package org.lineageos.pckeymapper.core

import kotlin.math.hypot

/**
 * One mapped control. Its place is a fraction of the game window, so it follows the window when it is
 * moved or resized. Each kind knows its own bounds, how to be moved and resized, which keys it takes
 * and how to be played (its handler), so nothing outside switches on the kind.
 */
sealed interface Control {
    val id: String
    val kind: String

    /** Names of the bindings the editor asks for, in order. */
    val slots: List<String>

    /** True when the control moves fingers over time (autofire, gestures), so the engine needs a fast tick. */
    val isTimed: Boolean get() = false

    /** True when an analog stick can be assigned to it (apart from the slots): the joystick, the aim, the free look. */
    val hasStick: Boolean get() = false

    /** Points the editor sets by a click on the game (apart from the slots), like the center of a skill cast. */
    val pointSlots: List<String> get() = emptyList()

    /** The slots that also take a mouse button (the editor takes a click for them). */
    val mouseSlots: List<String> get() = emptyList()

    fun withPoint(slot: String, x: Float?, y: Float?): Control = this

    fun createHandler(env: EngineEnv): ControlHandler
    fun findBounds(window: WindowSize): PxRect

    /** The grip the editor draws and drags to resize: the bottom right corner unless the control says otherwise. */
    fun findHandle(window: WindowSize): PxPoint = findBounds(window).let { PxPoint(it.right, it.bottom) }

    /** Whether a pixel of the window picks this control in the editor. */
    fun isHit(px: Float, py: Float, window: WindowSize): Boolean = findBounds(window).isContaining(px, py)
    fun moved(dx: Float, dy: Float): Control
    fun resizedTo(px: Float, py: Float, window: WindowSize): Control
    fun findBinding(slot: String): Binding?
    fun withBinding(slot: String, binding: Binding?): Control
}

data class TapControl(
    override val id: String,
    val x: Float,
    val y: Float,
    val radius: Float = DEFAULT_RADIUS,
    val binding: Binding? = null,
    /** While the key is held, the finger goes down and up at this interval. 0 is a single tap. */
    val repeatMs: Int = 0,
) : Control {
    override val kind = KIND
    override val slots = listOf(SLOT_KEY)
    override val mouseSlots = listOf(SLOT_KEY)
    override val isTimed: Boolean get() = repeatMs > 0

    override fun createHandler(env: EngineEnv): ControlHandler = TapHandler(this, env)

    override fun findBounds(window: WindowSize) = Geometry.buildCircle(x, y, radius, window)

    override fun moved(dx: Float, dy: Float) =
        copy(x = Geometry.clampUnit(x + dx), y = Geometry.clampUnit(y + dy))

    override fun resizedTo(px: Float, py: Float, window: WindowSize) =
        copy(radius = Geometry.findRadiusTo(x, y, px, py, window))

    override fun findBinding(slot: String) = binding

    override fun withBinding(slot: String, binding: Binding?) = copy(binding = binding)

    companion object {
        const val KIND = "tap"
        const val SLOT_KEY = "key"
        const val DEFAULT_RADIUS = 0.05f
        const val MAX_REPEAT_MS = 1000
        val REPEAT_STEPS_MS = listOf(0, 50, 100, 200)
    }
}

data class JoystickControl(
    override val id: String,
    val x: Float,
    val y: Float,
    val radius: Float = DEFAULT_RADIUS,
    val up: Binding.Digital? = null,
    val left: Binding.Digital? = null,
    val down: Binding.Digital? = null,
    val right: Binding.Digital? = null,
    /** An analog stick: the deflection sets how far from the center the finger goes. */
    val stick: Binding.Stick? = null,
) : Control {
    override val kind = KIND
    override val slots = listOf(SLOT_UP, SLOT_LEFT, SLOT_DOWN, SLOT_RIGHT)
    override val hasStick: Boolean get() = true

    override fun createHandler(env: EngineEnv): ControlHandler = JoystickHandler(this, env)

    override fun findBounds(window: WindowSize) = Geometry.buildCircle(x, y, radius, window)

    override fun moved(dx: Float, dy: Float) =
        copy(x = Geometry.clampUnit(x + dx), y = Geometry.clampUnit(y + dy))

    override fun resizedTo(px: Float, py: Float, window: WindowSize) =
        copy(radius = Geometry.findRadiusTo(x, y, px, py, window))

    override fun findBinding(slot: String): Binding? =
        if (slot == Binding.Stick.SLOT) stick else BINDINGS[slot]?.invoke(this)

    override fun withBinding(slot: String, binding: Binding?): Control {
        if (slot == Binding.Stick.SLOT) return copy(stick = binding as? Binding.Stick)
        val assign = ASSIGNERS[slot] ?: return this
        return assign(this, binding as? Binding.Digital)
    }

    companion object {
        const val KIND = "joystick"
        const val SLOT_UP = "up"
        const val SLOT_LEFT = "left"
        const val SLOT_DOWN = "down"
        const val SLOT_RIGHT = "right"
        const val DEFAULT_RADIUS = 0.12f

        private val BINDINGS: Map<String, (JoystickControl) -> Binding?> = mapOf(
            SLOT_UP to { c -> c.up },
            SLOT_LEFT to { c -> c.left },
            SLOT_DOWN to { c -> c.down },
            SLOT_RIGHT to { c -> c.right },
        )
        private val ASSIGNERS: Map<String, (JoystickControl, Binding.Digital?) -> JoystickControl> = mapOf(
            SLOT_UP to { c, k -> c.copy(up = k) },
            SLOT_LEFT to { c, k -> c.copy(left = k) },
            SLOT_DOWN to { c, k -> c.copy(down = k) },
            SLOT_RIGHT to { c, k -> c.copy(right = k) },
        )
    }
}

/** A control the mouse drives with a sensitivity per axis (the aim and the free look). */
interface Sensitive {
    val sensitivity: Float
    val sensitivityY: Float
    fun withSensitivity(x: Float, y: Float): Control
}

/**
 * The camera: mouse movement drags a finger inside this region. Like BlueStacks' "Aim, Pan and Shoot", the same
 * control fires: [fire] (left click by default) puts a second finger down at the fire point ([fireX], [fireY]) and
 * keeps it there, still, while held, and the camera finger keeps following the mouse. [releaseKey] (X by default)
 * frees the mouse for a moment and brings the aim back.
 */
data class AimControl(
    override val id: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    override val sensitivity: Float = 1f,
    override val sensitivityY: Float = sensitivity,
    /** An analog stick that turns the camera: the deflection is the speed. */
    val stick: Binding.Stick? = null,
    /** The game's fire button, or null when this aim does not fire. */
    val fireX: Float? = null,
    val fireY: Float? = null,
    val fire: Binding? = DEFAULT_FIRE,
    /** Frees the mouse while aiming, and aims again. A keyboard key: the engine reads it next to the aim key. */
    val releaseKey: Binding.Key? = DEFAULT_RELEASE_KEY,
) : Control, Sensitive {
    override val kind = KIND
    override val slots = listOf(SLOT_FIRE, SLOT_RELEASE)
    override val mouseSlots = listOf(SLOT_FIRE)
    override val pointSlots = listOf(POINT_FIRE)
    override val hasStick: Boolean get() = true
    override val isTimed: Boolean get() = stick != null

    /** The fire point as a pair, when it is set. */
    val firePoint: Pair<Float, Float>? get() = if (fireX != null && fireY != null) fireX to fireY else null

    override fun createHandler(env: EngineEnv): ControlHandler = AimHandler(this, env)

    override fun withSensitivity(x: Float, y: Float) = copy(sensitivity = x, sensitivityY = y)

    override fun findBounds(window: WindowSize) =
        PxRect(left * window.width, top * window.height, right * window.width, bottom * window.height)

    /** The region moves alone: the fire point stays on the game's fire button. */
    override fun moved(dx: Float, dy: Float): Control {
        val shiftX = Geometry.clampRange(dx, -left, 1f - right)
        val shiftY = Geometry.clampRange(dy, -top, 1f - bottom)
        return copy(left = left + shiftX, right = right + shiftX, top = top + shiftY, bottom = bottom + shiftY)
    }

    override fun resizedTo(px: Float, py: Float, window: WindowSize) = copy(
        right = Geometry.clampRange(px / window.width, left + MIN_SIDE, 1f),
        bottom = Geometry.clampRange(py / window.height, top + MIN_SIDE, 1f),
    )

    override fun findBinding(slot: String): Binding? = BINDINGS[slot]?.invoke(this)

    override fun withBinding(slot: String, binding: Binding?): Control = ASSIGNERS[slot]?.invoke(this, binding) ?: this

    /** The fire point: a place sets it, null takes it away (the aim then does not fire). */
    override fun withPoint(slot: String, x: Float?, y: Float?): Control {
        if (slot != POINT_FIRE) return this
        if (x == null || y == null) return copy(fireX = null, fireY = null)
        return copy(fireX = Geometry.clampUnit(x), fireY = Geometry.clampUnit(y))
    }

    companion object {
        const val KIND = "aim"
        const val SLOT_FIRE = "fire"
        const val SLOT_RELEASE = "release"
        const val POINT_FIRE = "firePoint"
        const val MIN_SIDE = 0.1f
        const val MIN_SENSITIVITY = 0.1f
        const val MAX_SENSITIVITY = 5f
        val DEFAULT_FIRE: Binding = Binding.Mouse(MouseButtons.PRIMARY)
        val DEFAULT_RELEASE_KEY = Binding.Key(KeyCodes.X)

        private val BINDINGS: Map<String, (AimControl) -> Binding?> = mapOf(
            SLOT_FIRE to { c -> c.fire },
            SLOT_RELEASE to { c -> c.releaseKey },
            Binding.Stick.SLOT to { c -> c.stick },
        )

        /** A binding of the wrong type for the slot leaves the control as it was. */
        private val ASSIGNERS: Map<String, (AimControl, Binding?) -> AimControl> = mapOf(
            SLOT_FIRE to { c, b -> b?.takeUnless { it is Binding.Stick }?.let { c.copy(fire = it) } ?: c },
            SLOT_RELEASE to { c, b -> (b as? Binding.Key)?.let { c.copy(releaseKey = it) } ?: c },
            Binding.Stick.SLOT to { c, b -> c.copy(stick = b as? Binding.Stick) },
        )
    }
}

/**
 * A scroll at a point: a short drag of one finger, centered on the point, along one axis. Two keys and/or
 * the mouse wheel start it; a key held keeps scrolling. [step] is the length of one scroll, as a fraction of
 * the short side of the window.
 */
data class ScrollControl(
    override val id: String,
    val x: Float,
    val y: Float,
    val step: Float = DEFAULT_STEP,
    val isHorizontal: Boolean = false,
    /** Turns both keys and the wheel around: the first key scrolls down (or right). */
    val isReversed: Boolean = false,
    /** Scrolls up, or left when [isHorizontal]. */
    val first: Binding.Digital? = null,
    /** Scrolls down, or right when [isHorizontal]. */
    val second: Binding.Digital? = null,
    val usesWheel: Boolean = true,
) : Control {
    override val kind = KIND
    override val slots = listOf(SLOT_FIRST, SLOT_SECOND)
    override val isTimed: Boolean get() = true

    override fun createHandler(env: EngineEnv): ControlHandler = ScrollHandler(this, env)

    override fun findBounds(window: WindowSize): PxRect {
        val cx = x * window.width
        val cy = y * window.height
        val pad = PAD * window.shortSide
        val half = maxOf(step * window.shortSide / 2f, pad)
        if (isHorizontal) return PxRect(cx - half, cy - pad, cx + half, cy + pad)
        return PxRect(cx - pad, cy - half, cx + pad, cy + half)
    }

    override fun moved(dx: Float, dy: Float) =
        copy(x = Geometry.clampUnit(x + dx), y = Geometry.clampUnit(y + dy))

    /** The corner handle sits at half a step from the point along the axis. */
    override fun resizedTo(px: Float, py: Float, window: WindowSize): Control {
        val reach = if (isHorizontal) px - x * window.width else py - y * window.height
        return copy(step = roundStep(2f * Math.abs(reach) / window.shortSide))
    }

    override fun findBinding(slot: String): Binding? = if (slot == SLOT_FIRST) first else second

    override fun withBinding(slot: String, binding: Binding?): Control {
        val key = binding as? Binding.Digital
        return if (slot == SLOT_FIRST) copy(first = key) else copy(second = key)
    }

    fun steppedBy(delta: Float) = copy(step = roundStep(step + delta))

    /** Cycles vertical, vertical reversed, horizontal, horizontal reversed. */
    fun withNextDirection(): ScrollControl {
        val next = DIRECTIONS[(DIRECTIONS.indexOf(isHorizontal to isReversed) + 1) % DIRECTIONS.size]
        return copy(isHorizontal = next.first, isReversed = next.second)
    }

    fun withWheelToggled() = copy(usesWheel = !usesWheel)

    companion object {
        const val KIND = "scroll"
        const val SLOT_FIRST = "first"
        const val SLOT_SECOND = "second"
        const val DEFAULT_STEP = 0.2f
        const val MIN_STEP = 0.06f
        const val MAX_STEP = 0.6f
        const val STEP_DELTA = 0.02f
        private const val PAD = 0.035f
        private val DIRECTIONS = listOf(false to false, false to true, true to false, true to true)

        fun roundStep(value: Float): Float = Math.round(Geometry.clampRange(value, MIN_STEP, MAX_STEP) * 100f) / 100f
    }
}

/** A key drags a finger from point A to point B in a set time, once per press. */
data class SwipeControl(
    override val id: String,
    val x: Float,
    val y: Float,
    val toX: Float,
    val toY: Float,
    val durationMs: Int = DEFAULT_DURATION_MS,
    val binding: Binding.Digital? = null,
) : Control {
    override val kind = KIND
    override val slots = listOf(SLOT_KEY)
    override val isTimed: Boolean get() = true

    override fun createHandler(env: EngineEnv): ControlHandler = SwipeHandler(this, env)

    override fun findBounds(window: WindowSize): PxRect {
        val pad = PAD * window.shortSide
        return PxRect(
            minOf(x, toX) * window.width - pad, minOf(y, toY) * window.height - pad,
            maxOf(x, toX) * window.width + pad, maxOf(y, toY) * window.height + pad,
        )
    }

    /** B is the grip: dragging it moves the end of the swipe. */
    override fun findHandle(window: WindowSize) = PxPoint(toX * window.width, toY * window.height)

    /** The line between A and B, as thick as the two ends, picks the control: a long diagonal does not cover its corner. */
    override fun isHit(px: Float, py: Float, window: WindowSize): Boolean {
        val ax = x * window.width
        val ay = y * window.height
        val dx = toX * window.width - ax
        val dy = toY * window.height - ay
        val lengthSquared = dx * dx + dy * dy
        val along = if (lengthSquared == 0f) 0f else (((px - ax) * dx + (py - ay) * dy) / lengthSquared).coerceIn(0f, 1f)
        return hypot(px - (ax + along * dx), py - (ay + along * dy)) <= PAD * window.shortSide
    }

    override fun moved(dx: Float, dy: Float): Control {
        val shiftX = Geometry.clampRange(dx, -minOf(x, toX), 1f - maxOf(x, toX))
        val shiftY = Geometry.clampRange(dy, -minOf(y, toY), 1f - maxOf(y, toY))
        return copy(x = x + shiftX, y = y + shiftY, toX = toX + shiftX, toY = toY + shiftY)
    }

    override fun resizedTo(px: Float, py: Float, window: WindowSize) =
        copy(toX = Geometry.clampUnit(px / window.width), toY = Geometry.clampUnit(py / window.height))

    override fun findBinding(slot: String): Binding? = binding

    override fun withBinding(slot: String, binding: Binding?) = copy(binding = binding as? Binding.Digital)

    /** Cycles through the steps; a value from an edited file that is not a step starts the cycle over. */
    fun withNextDuration(): SwipeControl =
        copy(durationMs = DURATION_STEPS_MS[(DURATION_STEPS_MS.indexOf(durationMs) + 1) % DURATION_STEPS_MS.size])

    companion object {
        const val KIND = "swipe"
        const val SLOT_KEY = "swipe"
        const val DEFAULT_DURATION_MS = 200
        const val MIN_DURATION_MS = 50
        const val MAX_DURATION_MS = 2000
        val DURATION_STEPS_MS = listOf(100, 200, 400, 800)
        const val PAD = 0.03f
    }
}

/**
 * A pinch zoom: two fingers on a line through a point, moving apart (zoom in) or together (zoom out). They
 * reach out to [radius]; each one travels [step] of the way from the center to there. Two keys and/or the
 * wheel start it; the fingers lift when it ends.
 */
data class PinchControl(
    override val id: String,
    val x: Float,
    val y: Float,
    val radius: Float = DEFAULT_RADIUS,
    /** How much of the radius each finger travels, from 0.1 to 0.9. */
    val step: Float = DEFAULT_STEP,
    val zoomIn: Binding.Digital? = null,
    val zoomOut: Binding.Digital? = null,
    val usesWheel: Boolean = false,
) : Control {
    override val kind = KIND
    override val slots = listOf(SLOT_IN, SLOT_OUT)
    override val isTimed: Boolean get() = true

    override fun createHandler(env: EngineEnv): ControlHandler = PinchHandler(this, env)

    override fun findBounds(window: WindowSize) = Geometry.buildCircle(x, y, radius, window)

    override fun moved(dx: Float, dy: Float) =
        copy(x = Geometry.clampUnit(x + dx), y = Geometry.clampUnit(y + dy))

    override fun resizedTo(px: Float, py: Float, window: WindowSize) =
        copy(radius = Geometry.findRadiusTo(x, y, px, py, window))

    override fun findBinding(slot: String): Binding? = if (slot == SLOT_IN) zoomIn else zoomOut

    override fun withBinding(slot: String, binding: Binding?): Control {
        val key = binding as? Binding.Digital
        return if (slot == SLOT_IN) copy(zoomIn = key) else copy(zoomOut = key)
    }

    fun steppedBy(delta: Float) = copy(step = roundStep(step + delta))

    fun withWheelToggled() = copy(usesWheel = !usesWheel)

    companion object {
        const val KIND = "pinch"
        const val SLOT_IN = "in"
        const val SLOT_OUT = "out"
        const val DEFAULT_RADIUS = 0.15f
        const val DEFAULT_STEP = 0.6f
        const val MIN_STEP = 0.1f
        const val MAX_STEP = 0.9f
        const val STEP_DELTA = 0.1f

        fun roundStep(value: Float): Float = Math.round(Geometry.clampRange(value, MIN_STEP, MAX_STEP) * 10f) / 10f
    }
}

/**
 * Free look: while the key is held the mouse turns into a second camera on its own region. A finger goes
 * down in the middle of the region and the mouse drags it with this control's own sensitivity; letting go of
 * the key lifts it. The normal aim stays quiet meanwhile and picks up again afterwards.
 */
data class FreeLookControl(
    override val id: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    override val sensitivity: Float = 1f,
    override val sensitivityY: Float = sensitivity,
    val binding: Binding.Digital? = null,
    /** An analog stick that moves the look finger while the key is held. */
    val stick: Binding.Stick? = null,
) : Control, Sensitive {
    override val kind = KIND
    override val slots = listOf(SLOT_KEY)
    override val hasStick: Boolean get() = true
    override val isTimed: Boolean get() = stick != null

    override fun createHandler(env: EngineEnv): ControlHandler = FreeLookHandler(this, env)

    override fun findBounds(window: WindowSize) =
        PxRect(left * window.width, top * window.height, right * window.width, bottom * window.height)

    override fun moved(dx: Float, dy: Float): Control {
        val shiftX = Geometry.clampRange(dx, -left, 1f - right)
        val shiftY = Geometry.clampRange(dy, -top, 1f - bottom)
        return copy(left = left + shiftX, right = right + shiftX, top = top + shiftY, bottom = bottom + shiftY)
    }

    override fun resizedTo(px: Float, py: Float, window: WindowSize) = copy(
        right = Geometry.clampRange(px / window.width, left + AimControl.MIN_SIDE, 1f),
        bottom = Geometry.clampRange(py / window.height, top + AimControl.MIN_SIDE, 1f),
    )

    override fun findBinding(slot: String): Binding? = if (slot == Binding.Stick.SLOT) stick else binding

    override fun withBinding(slot: String, binding: Binding?): Control =
        if (slot == Binding.Stick.SLOT) copy(stick = binding as? Binding.Stick) else copy(binding = binding as? Binding.Digital)

    override fun withSensitivity(x: Float, y: Float) = copy(sensitivity = x, sensitivityY = y)

    companion object {
        const val KIND = "look"
        const val SLOT_KEY = "look"
    }
}

/**
 * A MOBA style skill cast. Holding the key puts a finger on the skill button; the mouse pointer, seen from the
 * center point (usually the character), drags it: the farther the pointer from the center, the farther the finger
 * from the button, up to [reach] when the pointer is [range] away. Letting go of the key lifts the finger, which
 * casts. With a cancel point (the game's cancel button), the pointer over that spot, or the cancel key, puts the
 * finger there instead, so the cast is dropped.
 */
data class SkillControl(
    override val id: String,
    /** The skill button of the game. */
    val x: Float,
    val y: Float,
    /** How far the finger can go from the button, as a fraction of the short side of the window. */
    val reach: Float = DEFAULT_REACH,
    /** Where the pointer distance is measured from: usually the character. */
    val centerX: Float = 0.5f,
    val centerY: Float = 0.5f,
    /** The pointer distance from the center that stands for the full [reach], as a fraction of the short side. */
    val range: Float = DEFAULT_RANGE,
    val binding: Binding.Digital? = null,
    val cancelKey: Binding.Digital? = null,
    /** The cancel button of the game, or null when the skill has none. */
    val cancelX: Float? = null,
    val cancelY: Float? = null,
) : Control {
    override val kind = KIND
    override val slots = listOf(SLOT_KEY, SLOT_CANCEL)
    override val pointSlots = listOf(POINT_CENTER, POINT_CANCEL)

    override fun createHandler(env: EngineEnv): ControlHandler = SkillHandler(this, env)

    override fun findBounds(window: WindowSize) = Geometry.buildCircle(x, y, reach, window)

    /** The button circle, the center point and the cancel point each pick the control. */
    override fun isHit(px: Float, py: Float, window: WindowSize): Boolean {
        val pad = POINT_PAD * window.shortSide
        val isNear = { fx: Float, fy: Float -> hypot(px - fx * window.width, py - fy * window.height) <= pad }
        val isOnCancel = cancelX != null && cancelY != null && isNear(cancelX, cancelY)
        return findBounds(window).isContaining(px, py) || isNear(centerX, centerY) || isOnCancel
    }

    /** Everything moves together: the button, the center and the cancel point. */
    override fun moved(dx: Float, dy: Float): Control {
        val xs = listOfNotNull(x, centerX, cancelX)
        val ys = listOfNotNull(y, centerY, cancelY)
        val shiftX = Geometry.clampRange(dx, -xs.min(), 1f - xs.max())
        val shiftY = Geometry.clampRange(dy, -ys.min(), 1f - ys.max())
        return copy(
            x = x + shiftX, y = y + shiftY, centerX = centerX + shiftX, centerY = centerY + shiftY,
            cancelX = cancelX?.plus(shiftX), cancelY = cancelY?.plus(shiftY),
        )
    }

    override fun resizedTo(px: Float, py: Float, window: WindowSize) =
        copy(reach = Geometry.clampRange(Geometry.findRadiusTo(x, y, px, py, window), Geometry.MIN_RADIUS, Geometry.MAX_RADIUS))

    override fun findBinding(slot: String): Binding? = if (slot == SLOT_KEY) binding else cancelKey

    override fun withBinding(slot: String, binding: Binding?): Control {
        val key = binding as? Binding.Digital
        return if (slot == SLOT_KEY) copy(binding = key) else copy(cancelKey = key)
    }

    override fun withPoint(slot: String, x: Float?, y: Float?): Control = when (slot) {
        POINT_CENTER -> if (x == null || y == null) this else copy(centerX = Geometry.clampUnit(x), centerY = Geometry.clampUnit(y))
        POINT_CANCEL -> copy(cancelX = x?.let(Geometry::clampUnit), cancelY = y?.let(Geometry::clampUnit))
        else -> this
    }

    fun steppedBy(delta: Float) = copy(range = roundRange(range + delta))

    companion object {
        const val KIND = "skill"
        const val SLOT_KEY = "skill"
        const val SLOT_CANCEL = "cancel"
        const val POINT_CENTER = "center"
        const val POINT_CANCEL = "cancelPoint"
        const val DEFAULT_REACH = 0.08f
        const val DEFAULT_RANGE = 0.3f
        const val MIN_RANGE = 0.1f
        const val MAX_RANGE = 0.8f
        const val RANGE_DELTA = 0.05f

        /** How close the pointer must be to the cancel point to drop the cast, as a fraction of the short side. */
        const val CANCEL_ZONE = 0.05f
        const val POINT_PAD = 0.03f

        fun roundRange(value: Float): Float = Math.round(Geometry.clampRange(value, MIN_RANGE, MAX_RANGE) * 100f) / 100f
    }
}
