package org.lineageos.pckeymapper.core

/** Android key codes the core needs by name (the values of android.view.KeyEvent). */
object KeyCodes {
    const val DPAD_UP = 19
    const val DPAD_DOWN = 20
    const val DPAD_LEFT = 21
    const val DPAD_RIGHT = 22
    const val A = 29
    const val D = 32
    const val E = 33
    const val K = 39
    const val M = 41
    const val Q = 45
    const val S = 47
    const val W = 51
    const val X = 52
    const val F1 = 131
    const val F2 = 132
    const val ALT_LEFT = 57
    const val NONE = 0
}

/** Meta state bits (android.view.KeyEvent.META_*_ON) that make up a hotkey chord. */
object MetaMasks {
    const val SHIFT = 0x1
    const val ALT = 0x2
    const val CTRL = 0x1000
    const val META = 0x10000
    const val CHORD = SHIFT or ALT or CTRL or META
}

/** Mouse buttons (android.view.MotionEvent.BUTTON_*). */
object MouseButtons {
    const val PRIMARY = 1
    const val SECONDARY = 2
    const val TERTIARY = 4
    const val BACK = 8
    const val FORWARD = 16
    val ALL = listOf(PRIMARY, SECONDARY, TERTIARY, BACK, FORWARD)
}

/** A key (with the modifiers held) that triggers an action of the app itself. */
data class Hotkey(val meta: Int, val keyCode: Int) {
    fun isMatching(pressedKeyCode: Int, pressedMeta: Int): Boolean =
        pressedKeyCode == keyCode && (pressedMeta and MetaMasks.CHORD) == meta

    fun encode(): String = "$meta+$keyCode"

    companion object {
        fun parse(text: String?): Hotkey? {
            val parts = text?.split("+") ?: return null
            if (parts.size != 2) return null
            val meta = parts[0].toIntOrNull() ?: return null
            val key = parts[1].toIntOrNull() ?: return null
            return Hotkey(meta, key)
        }
    }
}

/** Gamepad axes the core names (the values of android.view.MotionEvent.AXIS_*). */
object PadAxes {
    const val X = 0
    const val Y = 1
    const val Z = 11
    const val RX = 12
    const val RY = 13
    const val RZ = 14
    const val HAT_X = 15
    const val HAT_Y = 16
    const val LTRIGGER = 17
    const val RTRIGGER = 18
    const val GAS = 22
    const val BRAKE = 23

    /** The two axes of each stick (and of the hat), by either one of them. Moving a stick picks its pair. */
    private val PAIRS: Map<Int, Pair<Int, Int>> = listOf(
        X to Y, Z to RZ, RX to RY, HAT_X to HAT_Y,
    ).flatMap { pair -> listOf(pair.first to pair, pair.second to pair) }.toMap()

    fun findStickOf(axis: Int): Binding.Stick? = PAIRS[axis]?.let { Binding.Stick(it.first, it.second) }

    /** Every axis a profile can ask the pad for, so the host knows which ones to forward. */
    val ALL: Set<Int> = setOf(X, Y, Z, RX, RY, RZ, HAT_X, HAT_Y, LTRIGGER, RTRIGGER, GAS, BRAKE)
}

/** What a control listens to: a keyboard key, a mouse button, a gamepad button or axis, or an analog stick. */
sealed interface Binding {
    fun encode(): String

    /** A binding that is either down or up: a key, a gamepad button, or one direction of a gamepad axis. */
    sealed interface Digital : Binding

    data class Key(val keyCode: Int) : Digital {
        override fun encode() = "key:$keyCode"
    }

    data class Mouse(val button: Int) : Binding {
        override fun encode() = "mouse:$button"
    }

    /** A gamepad button (KEYCODE_BUTTON_*, or the pad's own d-pad keys). */
    data class Pad(val keyCode: Int) : Digital {
        override fun encode() = "pad:$keyCode"
    }

    /** One direction of a gamepad axis, down while it is pushed past half way: a trigger, the hat, a stick as keys. */
    data class Axis(val axis: Int, val sign: Int) : Digital {
        override fun encode() = "axis:$axis:$sign"
    }

    /** Both axes of one analog stick: the deflection is the value, not just on or off. */
    data class Stick(val x: Int, val y: Int) : Binding {
        override fun encode() = "stick:$x:$y"

        companion object {
            const val SLOT = "stick"
        }
    }

    companion object {
        private val PARSERS: Map<String, (List<Int>) -> Binding?> = mapOf(
            "key" to { v -> v.singleOrNull()?.let(::Key) },
            "mouse" to { v -> v.singleOrNull()?.let(::Mouse) },
            "pad" to { v -> v.singleOrNull()?.let(::Pad) },
            "axis" to { v -> v.takeIf { it.size == 2 && it[1] in listOf(-1, 1) }?.let { Axis(it[0], it[1]) } },
            "stick" to { v -> v.takeIf { it.size == 2 }?.let { Stick(it[0], it[1]) } },
        )

        fun parse(text: String?): Binding? {
            val parts = text?.split(":") ?: return null
            val numbers = parts.drop(1).map { it.toIntOrNull() ?: return null }
            return PARSERS[parts.first()]?.invoke(numbers)
        }
    }
}
