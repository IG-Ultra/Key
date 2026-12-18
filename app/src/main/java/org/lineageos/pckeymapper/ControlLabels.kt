package org.lineageos.pckeymapper

import android.content.Context
import android.graphics.PointF
import android.graphics.RectF
import org.lineageos.pckeymapper.core.AimControl
import org.lineageos.pckeymapper.core.Binding
import org.lineageos.pckeymapper.core.Control
import org.lineageos.pckeymapper.core.FreeLookControl
import org.lineageos.pckeymapper.core.JoystickControl
import org.lineageos.pckeymapper.core.PinchControl
import org.lineageos.pckeymapper.core.ScrollControl
import org.lineageos.pckeymapper.core.SkillControl
import org.lineageos.pckeymapper.core.SwipeControl
import org.lineageos.pckeymapper.core.TapControl

/**
 * One piece of text of a control. [text] is what the editor draws; [cap] is the short key name drawn over
 * the game while it is played (null when there is nothing to show, like an aim region or a key not set).
 */
data class LabelAt(val text: String, val x: Float, val y: Float, val cap: String? = text)

/** Where a control is on the screen: its bounds, and a way to turn a place of the window into a point. */
class LabelSpace(
    val bounds: RectF,
    val labels: BindingLabels,
    val context: Context,
    val place: (Float, Float) -> PointF,
)

/** Where the text of each kind of control goes. The editor and the play overlay share it. */
object ControlLabels {
    fun layout(control: Control, space: LabelSpace): List<LabelAt> = LAYOUTS.getValue(control.kind)(control, space)

    fun keyAt(labels: BindingLabels, binding: Binding?, x: Float, y: Float) =
        LabelAt(labels.of(binding), x, y, binding?.let(labels::of))

    private val LAYOUTS: Map<String, (Control, LabelSpace) -> List<LabelAt>> = mapOf(
        TapControl.KIND to { control, space -> layoutTap(control as TapControl, space) },
        JoystickControl.KIND to { control, space -> layoutJoystick(control as JoystickControl, space) },
        AimControl.KIND to { control, space -> layoutAim(control as AimControl, space) },
        SkillControl.KIND to { control, space -> layoutSkill(control as SkillControl, space) },
        FreeLookControl.KIND to { control, space -> layoutFreeLook(control as FreeLookControl, space) },
        ScrollControl.KIND to { control, space -> layoutScroll(control as ScrollControl, space) },
        SwipeControl.KIND to { control, space -> layoutSwipe(control as SwipeControl, space) },
        PinchControl.KIND to { control, space -> layoutPinch(control as PinchControl, space) },
    )

    private fun layoutAim(aim: AimControl, space: LabelSpace): List<LabelAt> {
        val r = space.bounds
        val label = space.context.getString(R.string.editor_aim_label, aim.sensitivity, aim.sensitivityY)
        val release = space.context.getString(R.string.label_release, space.labels.of(aim.releaseKey))
        val fireAt = aim.firePoint?.let { (x, y) -> space.place(x, y) }
        val fireName = space.context.getString(R.string.label_fire)
        return listOfNotNull(
            LabelAt(label, r.centerX(), r.centerY(), cap = null),
            LabelAt(release, r.centerX(), r.centerY() + 24f, cap = null).takeIf { aim.releaseKey != null },
            stickAt(space, aim.stick, r.centerX(), r.top + 24f),
            fireAt?.let { keyAt(space.labels, aim.fire, it.x, it.y + 8f).let { l -> l.copy(text = fireName + " " + l.text) } },
        )
    }

    private fun layoutSkill(skill: SkillControl, space: LabelSpace): List<LabelAt> {
        val r = space.bounds
        val center = space.place(skill.centerX, skill.centerY)
        val cancelX = skill.cancelX
        val cancelY = skill.cancelY
        val cancelAt = if (cancelX != null && cancelY != null) space.place(cancelX, cancelY) else null
        val cancelName = space.context.getString(R.string.label_cancel)
        return listOfNotNull(
            keyAt(space.labels, skill.binding, r.centerX(), r.centerY() + 8f),
            skill.cancelKey?.let { keyAt(space.labels, it, r.centerX(), r.bottom + 22f).let { l -> l.copy(text = cancelName + " " + l.text, cap = l.cap?.let { c -> "$cancelName $c" }) } },
            LabelAt(space.context.getString(R.string.label_center), center.x, center.y + 8f, cap = null),
            cancelAt?.let { LabelAt(cancelName, it.x, it.y + 8f, cap = null) },
        )
    }

    private fun layoutFreeLook(look: FreeLookControl, space: LabelSpace): List<LabelAt> {
        val r = space.bounds
        val sensitivity = space.context.getString(R.string.editor_look_label, look.sensitivity, look.sensitivityY)
        return listOfNotNull(
            keyAt(space.labels, look.binding, r.centerX(), r.top + 24f),
            LabelAt(sensitivity, r.centerX(), r.centerY(), cap = null),
            stickAt(space, look.stick, r.centerX(), r.top + 56f),
        )
    }

    private fun layoutTap(tap: TapControl, space: LabelSpace): List<LabelAt> {
        val r = space.bounds
        val repeat = if (tap.repeatMs > 0) " " + space.context.getString(R.string.editor_repeat_tag, tap.repeatMs) else ""
        val key = keyAt(space.labels, tap.binding, r.centerX(), r.centerY() + 8f)
        return listOf(key.copy(text = key.text + repeat))
    }

    private fun layoutJoystick(stick: JoystickControl, space: LabelSpace): List<LabelAt> {
        val r = space.bounds
        val labels = space.labels
        val reach = r.width() / 2f * 0.62f
        return listOfNotNull(
            keyAt(labels, stick.up, r.centerX(), r.centerY() - reach),
            keyAt(labels, stick.left, r.centerX() - reach, r.centerY() + 8f),
            keyAt(labels, stick.down, r.centerX(), r.centerY() + reach + 16f),
            keyAt(labels, stick.right, r.centerX() + reach, r.centerY() + 8f),
            stickAt(space, stick.stick, r.centerX(), r.centerY() + 8f),
        )
    }

    private fun layoutPinch(pinch: PinchControl, space: LabelSpace): List<LabelAt> {
        val r = space.bounds
        val reach = r.width() / 2f * 0.4f
        val wheel = space.context.getString(R.string.label_wheel)
        return listOfNotNull(
            arrowKeyAt(space.labels, "+", pinch.zoomIn, r.centerX() to r.centerY() - reach),
            arrowKeyAt(space.labels, "-", pinch.zoomOut, r.centerX() to r.centerY() + reach + 16f),
            LabelAt(wheel, r.right + 40f, r.centerY() + 8f).takeIf { pinch.usesWheel },
        )
    }

    private fun layoutSwipe(swipe: SwipeControl, space: LabelSpace): List<LabelAt> {
        val start = space.place(swipe.x, swipe.y)
        val key = keyAt(space.labels, swipe.binding, start.x, start.y - SWIPE_LABEL_LIFT)
        val time = space.context.getString(R.string.editor_swipe_tag, swipe.durationMs)
        return listOf(key.copy(text = key.text + " " + time))
    }

    private fun layoutScroll(scroll: ScrollControl, space: LabelSpace): List<LabelAt> {
        val r = space.bounds
        val labels = space.labels
        val arrows = if (scroll.isHorizontal) "←" to "→" else "↑" to "↓"
        val (startKey, endKey) = if (scroll.isReversed) scroll.second to scroll.first else scroll.first to scroll.second
        val (startAt, endAt, wheelAt) = if (scroll.isHorizontal) {
            Triple(r.left - 30f to r.centerY() + 8f, r.right + 30f to r.centerY() + 8f, r.centerX() to r.top - 14f)
        } else {
            Triple(r.centerX() to r.top - 8f, r.centerX() to r.bottom + 22f, r.right + 40f to r.centerY() + 8f)
        }
        val wheel = space.context.getString(R.string.label_wheel)
        return listOfNotNull(
            arrowKeyAt(labels, arrows.first, startKey, startAt),
            arrowKeyAt(labels, arrows.second, endKey, endAt),
            LabelAt(wheel, wheelAt.first, wheelAt.second).takeIf { scroll.usesWheel },
        )
    }

    private fun stickAt(space: LabelSpace, stick: Binding.Stick?, x: Float, y: Float): LabelAt? =
        stick?.let { LabelAt(space.labels.of(it), x, y) }

    private fun arrowKeyAt(labels: BindingLabels, arrow: String, key: Binding.Digital?, at: Pair<Float, Float>): LabelAt {
        val name = arrow + " " + labels.of(key)
        return LabelAt(name, at.first, at.second, name.takeIf { key != null })
    }

    private const val SWIPE_LABEL_LIFT = 26f
}
