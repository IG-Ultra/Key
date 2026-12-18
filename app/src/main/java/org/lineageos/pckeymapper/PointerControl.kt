package org.lineageos.pckeymapper

import android.hardware.input.InputManager

/**
 * What aiming needs from the pointer: raw mouse movement (no acceleration) and no cursor on the screen.
 * The state belongs to the display, not to the app: it stays until set back, even when the app dies. So
 * [restore] runs whenever the aim ends, and [reset] puts the display back when the service starts or stops,
 * whatever this object remembers.
 */
class PointerControl(private val inputManager: InputManager) {
    private var capturedDisplay: Int? = null

    val isCaptured: Boolean get() = capturedDisplay != null

    /** Asking again for the same display changes nothing. */
    fun capture(displayId: Int) {
        if (capturedDisplay == displayId) return
        restore()
        capturedDisplay = displayId
        apply(displayId, isCaptured = true)
    }

    fun restore() {
        val displayId = capturedDisplay ?: return
        capturedDisplay = null
        apply(displayId, isCaptured = false)
    }

    /** The cursor and the normal mouse speed back on [displayId], also when an earlier run of the app left them off. */
    fun reset(displayId: Int) {
        capturedDisplay = null
        apply(displayId, isCaptured = false)
    }

    private fun apply(displayId: Int, isCaptured: Boolean) {
        setMouseScalingEnabled(!isCaptured, displayId)
        setPointerVisible(!isCaptured, displayId)
    }

    private fun setMouseScalingEnabled(isEnabled: Boolean, displayId: Int) {
        runCatching {
            InputManager::class.java
                .getMethod("setMouseScalingEnabled", Boolean::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .invoke(inputManager, isEnabled, displayId)
        }
    }

    // InputManager.setMousePointerVisible comes with the frameworks/base change that goes with the app
    // (branch keymapper). Called by name, so the app also runs on a build without it: the cursor then
    // stays on the screen, and everything else works.
    private fun setPointerVisible(isVisible: Boolean, displayId: Int) {
        runCatching {
            InputManager::class.java
                .getMethod("setMousePointerVisible", Boolean::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .invoke(inputManager, isVisible, displayId)
        }
    }
}
