package org.lineageos.pckeymapper

import android.content.Context
import android.view.KeyEvent
import android.view.MotionEvent
import org.lineageos.pckeymapper.core.Binding
import org.lineageos.pckeymapper.core.Hotkey
import org.lineageos.pckeymapper.core.MetaMasks
import org.lineageos.pckeymapper.core.MouseButtons
import org.lineageos.pckeymapper.core.PadAxes

/** Names for keys, mouse buttons and shortcuts, as the person reads them. */
class BindingLabels(private val context: Context) {
    fun of(binding: Binding?): String = when (binding) {
        null -> context.getString(R.string.binding_none)
        is Binding.Key -> ofKey(binding.keyCode)
        is Binding.Mouse -> ofMouse(binding.button)
        is Binding.Pad -> ofPad(binding.keyCode)
        is Binding.Axis -> ofAxis(binding.axis) + if (binding.sign > 0) "+" else "-"
        is Binding.Stick -> ofStick(binding)
    }

    /** "Pad A", "Pad L1", "Pad Start": the key name without KEYCODE_BUTTON_. */
    fun ofPad(keyCode: Int): String =
        "Pad " + KeyEvent.keyCodeToString(keyCode).removePrefix("KEYCODE_").removePrefix("BUTTON_").replace('_', ' ')
            .let { name -> if (name.length <= 3) name else name.lowercase().replaceFirstChar { it.uppercase() } }

    fun ofAxis(axis: Int): String =
        "Pad " + (AXIS_NAMES[axis] ?: MotionEvent.axisToString(axis).removePrefix("AXIS_").replace('_', ' '))

    fun ofStick(stick: Binding.Stick): String = "Pad stick " + (STICK_NAMES[stick.x] ?: ofAxis(stick.x))

    fun ofKey(keyCode: Int): String =
        KeyEvent.keyCodeToString(keyCode).removePrefix("KEYCODE_").replace('_', ' ').lowercase()
            .replaceFirstChar { it.uppercase() }

    fun ofMouse(button: Int): String = context.getString(MOUSE_NAMES[button] ?: R.string.mouse_other)

    fun ofHotkey(hotkey: Hotkey): String =
        (MODIFIER_NAMES.filter { (mask, _) -> hotkey.meta and mask != 0 }.map { it.second } + ofKey(hotkey.keyCode))
            .joinToString(" + ")

    private companion object {
        val AXIS_NAMES: Map<Int, String> = mapOf(
            PadAxes.LTRIGGER to "LT", PadAxes.RTRIGGER to "RT", PadAxes.BRAKE to "LT", PadAxes.GAS to "RT",
            PadAxes.HAT_X to "D-pad X", PadAxes.HAT_Y to "D-pad Y",
        )
        val STICK_NAMES: Map<Int, String> = mapOf(
            PadAxes.X to "left", PadAxes.Z to "right", PadAxes.RX to "right", PadAxes.HAT_X to "D-pad",
        )
        val MOUSE_NAMES: Map<Int, Int> = mapOf(
            MouseButtons.PRIMARY to R.string.mouse_left,
            MouseButtons.SECONDARY to R.string.mouse_right,
            MouseButtons.TERTIARY to R.string.mouse_middle,
            MouseButtons.BACK to R.string.mouse_back,
            MouseButtons.FORWARD to R.string.mouse_forward,
        )
        val MODIFIER_NAMES: List<Pair<Int, String>> = listOf(
            MetaMasks.CTRL to "Ctrl", MetaMasks.ALT to "Alt", MetaMasks.SHIFT to "Shift", MetaMasks.META to "Meta",
        )
    }
}
