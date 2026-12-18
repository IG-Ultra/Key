package org.lineageos.pckeymapper

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.hypot
import org.lineageos.pckeymapper.core.AimControl
import org.lineageos.pckeymapper.core.Binding
import org.lineageos.pckeymapper.core.Control
import org.lineageos.pckeymapper.core.ControlFactory
import org.lineageos.pckeymapper.core.FreeLookControl
import org.lineageos.pckeymapper.core.JoystickControl
import org.lineageos.pckeymapper.core.KeyCodes
import org.lineageos.pckeymapper.core.MouseButtons
import org.lineageos.pckeymapper.core.PadAxes
import org.lineageos.pckeymapper.core.PinchControl
import org.lineageos.pckeymapper.core.Profile
import org.lineageos.pckeymapper.core.PxPoint
import org.lineageos.pckeymapper.core.PxRect
import org.lineageos.pckeymapper.core.ScrollControl
import org.lineageos.pckeymapper.core.Sensitive
import org.lineageos.pckeymapper.core.SkillControl
import org.lineageos.pckeymapper.core.SwipeControl
import org.lineageos.pckeymapper.core.TapControl
import org.lineageos.pckeymapper.core.WindowSize

/**
 * The editor on top of the running game. Controls are drawn over the game's own buttons, dragged to move,
 * dragged by their corner to resize, and given keys by pressing them. Nothing is saved until Save.
 * Keys reach it through the service (the game keeps the focus); touch and mouse reach its window.
 */
class EditorOverlay(
    private val context: Context,
    private var gameWindow: GameWindow,
    initial: Profile,
    private val labels: BindingLabels,
    private val onSave: (Profile) -> Unit,
    private val onClose: () -> Unit,
) {
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val themed = ContextThemeWrapper(context, android.R.style.Theme_DeviceDefault)
    private val density = context.resources.displayMetrics.density
    private var profile = initial
    private var selectedId: String? = null
    private var pendingSlots: List<String> = emptyList()
    private var isAssigningAimKey = false
    private var isAssigningSchemeKey = false
    private var renameText: String? = null
    private var pendingPoint: String? = null
    private var toolbarView: LinearLayout? = null
    private var root: FrameLayout? = null
    private lateinit var status: TextView
    private val buttons = mutableMapOf<String, TextView>()
    private var axis: AimAxis = AIM_AXES.first()

    private val isAssigning: Boolean get() = pendingSlots.isNotEmpty() || isAssigningAimKey || isAssigningSchemeKey
    private val isRenaming: Boolean get() = renameText != null
    private val selected: Control? get() = selectedId?.let(profile::findControl)

    fun show() {
        val canvas = EditorCanvas(themed)
        status = TextView(themed).apply { setTextColor(OverlayColors.TEXT); textSize = 13f }
        val toolbar = buildToolbar().also { toolbarView = it }
        val frame = FrameLayout(themed).apply {
            addView(canvas, FrameLayout.LayoutParams(-1, -1))
            addView(toolbar, buildToolbarParams())
        }
        root = frame
        windowManager.addView(frame, buildWindowParams())
        refreshStatus()
    }

    fun dismiss() {
        val view = root ?: return
        root = null
        toolbarView = null
        runCatching { windowManager.removeView(view) }
    }

    fun updateWindow(newWindow: GameWindow) {
        gameWindow = newWindow
        root?.invalidate()
        root?.getChildAt(0)?.invalidate()
    }

    fun onKey(event: KeyEvent) {
        if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount > 0) return
        if (isRenaming) return typeName(event)
        val action = KEY_ACTIONS[event.keyCode]?.takeUnless { isAssigning }
        if (action != null) return action(this)
        if (event.keyCode == KeyEvent.KEYCODE_ESCAPE) return onEscape()
        if (isAssigning) return assignKey(event)
        quickAssignSelected(event)
    }

    private fun quickAssignSelected(event: KeyEvent) {
        if (KeyEvent.isModifierKey(event.keyCode) || event.metaState and MODIFIER_MASK != 0) return
        val control = selected ?: return
        if (control !is TapControl && control !is SwipeControl) return
        val slot = control.slots.firstOrNull() ?: return
        val isPad = event.isFromSource(InputDevice.SOURCE_GAMEPAD)
        val binding: Binding = if (isPad) Binding.Pad(event.keyCode) else Binding.Key(event.keyCode)
        profile = profile.replacedControl(control.withBinding(slot, binding))
        refreshAll()
    }

    fun onPadAxis(axis: Int, value: Float) {
        if (pendingSlots.isEmpty() || Math.abs(value) < PAD_PUSH) return
        val binding = when (pendingSlots.first()) {
            Binding.Stick.SLOT -> PadAxes.findStickOf(axis)
            else -> Binding.Axis(axis, if (value > 0f) 1 else -1)
        } ?: return
        assignBinding(binding, 0)
    }

    private fun typeName(event: KeyEvent) {
        val current = renameText ?: return
        val action = NAME_KEYS[event.keyCode]
        if (action != null) return action(this, current)
        val char = event.unicodeChar
        if (char < ' '.code || current.length >= Profile.MAX_SCHEME_NAME) return
        renameText = current + char.toChar()
        refreshAll()
    }

    private fun commitName(text: String) {
        profile = profile.withRenamedScheme(text)
        renameText = null
        refreshAll()
    }

    private fun cancelName() {
        renameText = null
        refreshAll()
    }

    private fun onEscape() {
        if (pendingPoint != null) {
            pendingPoint = null
            return refreshAll()
        }
        if (isAssigning) return cancelAssigning()
        onClose()
    }

    private fun assignKey(event: KeyEvent) {
        val keyCode = event.keyCode
        val isPad = event.isFromSource(InputDevice.SOURCE_GAMEPAD)
        val isKeyOnly = isAssigningAimKey || isAssigningSchemeKey || pendingSlots.firstOrNull() == AimControl.SLOT_RELEASE
        if (isPad && isKeyOnly) return
        assignBinding(if (isPad) Binding.Pad(keyCode) else Binding.Key(keyCode), keyCode)
    }

    private fun assignBinding(binding: Binding, keyCode: Int) {
        if (isAssigningAimKey) return finishAimKey(keyCode)
        if (isAssigningSchemeKey) return finishSchemeKey(keyCode)
        val control = selected ?: return cancelAssigning()
        val slot = pendingSlots.first()
        if ((binding is Binding.Stick) != (slot == Binding.Stick.SLOT)) return
        profile = profile.replacedControl(control.withBinding(slot, binding))
        pendingSlots = pendingSlots.drop(1)
        refreshAll()
    }

    private fun finishAimKey(keyCode: Int) {
        profile = profile.copy(aimToggleKey = keyCode)
        isAssigningAimKey = false
        refreshAll()
    }

    private fun finishSchemeKey(keyCode: Int) {
        profile = profile.copy(schemeKey = keyCode)
        isAssigningSchemeKey = false
        refreshAll()
    }

    private fun cancelAssigning() {
        pendingSlots = emptyList()
        isAssigningAimKey = false
        isAssigningSchemeKey = false
        refreshAll()
    }

    private fun startAssigning() {
        val control = selected ?: return refreshStatus()
        pendingSlots = control.slots
        refreshAll()
    }

    private fun startStick() {
        selected?.takeIf { it.hasStick } ?: return refreshStatus()
        pendingSlots = listOf(Binding.Stick.SLOT)
        isAssigningAimKey = false
        isAssigningSchemeKey = false
        refreshAll()
    }

    private fun startPoint(slot: String) {
        selected?.takeIf { slot in it.pointSlots } ?: return refreshStatus()
        pendingPoint = slot
        pendingSlots = emptyList()
        refreshAll()
    }

    private fun clearPoint(slot: String) {
        val control = selected?.takeIf { slot in it.pointSlots } ?: return refreshStatus()
        profile = profile.replacedControl(control.withPoint(slot, null, null))
        refreshAll()
    }

    private fun applyPoint(slot: String, event: MotionEvent) {
        val control = selected ?: return
        val size = findWindowSize()
        val x = (event.x - gameWindow.bounds.left) / size.width
        val y = (event.y - gameWindow.bounds.top) / size.height
        profile = profile.replacedControl(control.withPoint(slot, x, y))
        pendingPoint = null
        refreshAll()
    }

    private fun startAimKey() {
        isAssigningAimKey = true
        pendingSlots = emptyList()
        refreshAll()
    }

    private fun startSchemeKey() {
        isAssigningSchemeKey = true
        isAssigningAimKey = false
        pendingSlots = emptyList()
        refreshAll()
    }

    private fun startRename() {
        cancelAssigning()
        renameText = profile.schemes[profile.activeIndex].name
        refreshAll()
    }

    private fun showScheme(next: Profile) {
        profile = next
        selectedId = null
        pendingSlots = emptyList()
        renameText = null
        refreshAll()
    }

    private fun cycleScheme() = showScheme(profile.withNextScheme())

    private fun addScheme() {
        if (profile.schemes.size >= Profile.MAX_SCHEMES) return refreshStatus()
        val added = profile.withAddedScheme()
        showScheme(if (added.schemeKey == KeyCodes.NONE) added.copy(schemeKey = KeyCodes.F2) else added)
    }

    private fun deleteScheme() = showScheme(profile.withoutActiveScheme())

    private fun buildSchemeText(): String {
        val index = profile.activeIndex
        return context.getString(R.string.editor_scheme_button, index + 1, profile.schemes.size, buildSchemeName(index))
    }

    private fun buildSchemeKeyText(): String {
        val key = profile.schemeKey.takeIf { it != KeyCodes.NONE }?.let(labels::ofKey) ?: context.getString(R.string.binding_none)
        return context.getString(R.string.editor_scheme_key_value, key)
    }

    private fun buildSchemeName(index: Int): String =
        profile.schemes[index].name.ifBlank { context.getString(R.string.scheme_default_name, index + 1) }

    private fun addControl(kind: String) {
        val control = ControlFactory.build(profile, kind) ?: return
        profile = profile.withControl(control)
        selectedId = control.id
        pendingSlots = emptyList()
        refreshAll()
    }

    private fun deleteSelected() {
        val id = selectedId ?: return
        profile = profile.withoutControl(id)
        selectedId = null
        pendingSlots = emptyList()
        refreshAll()
    }

    private fun changeSensitivity(step: Float) {
        val aim = selected as? Sensitive ?: return refreshStatus()
        profile = profile.replacedControl(
            aim.withSensitivity(
                if (axis.isX) stepSensitivity(aim.sensitivity, step) else aim.sensitivity,
                if (axis.isY) stepSensitivity(aim.sensitivityY, step) else aim.sensitivityY,
            ),
        )
        refreshAll()
    }

    private fun stepSensitivity(current: Float, step: Float): Float {
        val value = (current + step).coerceIn(AimControl.MIN_SENSITIVITY, AimControl.MAX_SENSITIVITY)
        return Math.round(value * 10f) / 10f
    }

    private fun cycleAxis() {
        axis = AIM_AXES[(AIM_AXES.indexOf(axis) + 1) % AIM_AXES.size]
        refreshAll()
    }

    private fun cycleRepeat() {
        val tap = selected as? TapControl ?: return refreshStatus()
        val steps = TapControl.REPEAT_STEPS_MS
        val next = steps[(steps.indexOf(tap.repeatMs) + 1) % steps.size]
        profile = profile.replacedControl(tap.copy(repeatMs = next))
        refreshAll()
    }

    private fun changeStep(sign: Float) {
        val control = selected ?: return refreshStatus()
        val stepper = STEPPERS[control.kind] ?: return refreshStatus()
        profile = profile.replacedControl(stepper(control, sign))
        refreshAll()
    }

    private fun cycleDirection() {
        val control = selected ?: return refreshStatus()
        val cycler = DIRECTION_CYCLERS[control.kind] ?: return refreshStatus()
        profile = profile.replacedControl(cycler(control))
        refreshAll()
    }

    private fun cycleTime() {
        val control = selected ?: return refreshStatus()
        val cycler = TIME_CYCLERS[control.kind] ?: return refreshStatus()
        profile = profile.replacedControl(cycler(control))
        refreshAll()
    }

    private fun buildTimeText(): String {
        val swipe = selected as? SwipeControl ?: SwipeControl("", 0f, 0f, 0f, 0f)
        return context.getString(R.string.editor_time_ms, swipe.durationMs)
    }

    private fun toggleWheel() {
        val control = selected ?: return refreshStatus()
        val toggler = WHEEL_TOGGLERS[control.kind] ?: return refreshStatus()
        profile = profile.replacedControl(toggler(control))
        refreshAll()
    }

    private fun buildDirectionText(): String {
        val scroll = selected as? ScrollControl ?: ScrollControl("", 0f, 0f)
        return context.getString(DIRECTION_NAMES.getValue(scroll.isHorizontal to scroll.isReversed))
    }

    private fun buildWheelText(): String {
        val usesWheel = selected?.let { WHEEL_STATES[it.kind]?.invoke(it) } ?: true
        return context.getString(if (usesWheel) R.string.editor_wheel_on else R.string.editor_wheel_off)
    }

    private fun buildRepeatText(): String {
        val repeat = (selected as? TapControl)?.repeatMs ?: 0
        if (repeat == 0) return context.getString(R.string.editor_repeat_off)
        return context.getString(R.string.editor_repeat_ms, repeat)
    }

    private fun refreshAll() {
        refreshStatus()
        root?.getChildAt(0)?.invalidate()
    }

    private fun refreshStatus() {
        status.text = buildStatusText()
        buttons.forEach { (key, view) -> BUTTON_TEXTS[key]?.let { view.text = it(this) } }
    }

    private fun buildStatusText(): String {
        val aimControl = selected as? AimControl
        val aim = selected as? Sensitive
        val kindStatus = selected?.let { STATUS_TEXTS[it.kind]?.invoke(it, context) }
        return when {
            pendingSlots.firstOrNull() == Binding.Stick.SLOT -> context.getString(R.string.editor_move_stick)
            pendingPoint != null -> context.getString(R.string.editor_click_point)
            isRenaming -> context.getString(R.string.editor_scheme_rename, renameText)
            isAssigningSchemeKey -> context.getString(R.string.editor_press_scheme_key)
            isAssigningAimKey -> context.getString(R.string.editor_press_aim_key)
            pendingSlots.isNotEmpty() -> context.getString(R.string.editor_press_key, slotName(pendingSlots.first()))
            aimControl != null -> buildAimStatus(aimControl)
            aim != null -> context.getString(R.string.editor_aim_sensitivity, aim.sensitivity, aim.sensitivityY)
            kindStatus != null -> kindStatus
            else -> context.getString(R.string.editor_idle, labels.ofKey(profile.aimToggleKey))
        }
    }

    private fun buildAimStatus(aim: AimControl): String {
        val fire = if (aim.firePoint == null) context.getString(R.string.editor_aim_fire_unset) else labels.of(aim.fire)
        return context.getString(R.string.editor_aim_status, aim.sensitivity, aim.sensitivityY, fire, labels.of(aim.releaseKey))
    }

    private fun slotName(slot: String): String = context.getString(SLOT_NAMES.getValue(slot))

    private fun buildToolbar(): LinearLayout {
        val rows = listOf(
            listOf(
                ToolAction(R.string.editor_add_tap, ToolStyle.PLAIN) { addControl(TapControl.KIND) },
                ToolAction(R.string.editor_add_joystick, ToolStyle.PLAIN) { addControl(JoystickControl.KIND) },
                ToolAction(R.string.editor_add_aim, ToolStyle.PLAIN) { addControl(AimControl.KIND) },
                ToolAction(R.string.editor_add_scroll, ToolStyle.PLAIN) { addControl(ScrollControl.KIND) },
                ToolAction(R.string.editor_add_swipe, ToolStyle.PLAIN) { addControl(SwipeControl.KIND) },
                ToolAction(R.string.editor_add_pinch, ToolStyle.PLAIN) { addControl(PinchControl.KIND) },
                ToolAction(R.string.editor_add_look, ToolStyle.PLAIN) { addControl(FreeLookControl.KIND) },
                ToolAction(R.string.editor_add_skill, ToolStyle.PLAIN) { addControl(SkillControl.KIND) },
            ),
            listOf(
                ToolAction(R.string.editor_assign, ToolStyle.PLAIN, onClick = ::startAssigning),
                ToolAction(R.string.editor_delete, ToolStyle.PLAIN, onClick = ::deleteSelected),
                ToolAction(R.string.editor_aim_key, ToolStyle.PLAIN, onClick = ::startAimKey),
                ToolAction(R.string.editor_save, ToolStyle.ACCENT) { onSave(profile) },
                ToolAction(R.string.editor_close, ToolStyle.PLAIN) { onClose() },
            ),
            listOf(
                ToolAction(R.string.editor_sensitivity_down, ToolStyle.PLAIN) { changeSensitivity(-SENSITIVITY_STEP) },
                ToolAction(R.string.editor_sensitivity_up, ToolStyle.PLAIN) { changeSensitivity(SENSITIVITY_STEP) },
                ToolAction(axis.label, ToolStyle.PLAIN, KEY_AXIS, ::cycleAxis),
                ToolAction(R.string.editor_repeat_off, ToolStyle.PLAIN, KEY_REPEAT, ::cycleRepeat),
                ToolAction(R.string.editor_time_ms, ToolStyle.PLAIN, KEY_TIME, ::cycleTime),
            ),
            listOf(
                ToolAction(R.string.editor_scheme_button, ToolStyle.PLAIN, KEY_SCHEME, ::cycleScheme),
                ToolAction(R.string.editor_scheme_add, ToolStyle.PLAIN, onClick = ::addScheme),
                ToolAction(R.string.editor_scheme_rename_button, ToolStyle.PLAIN, onClick = ::startRename),
                ToolAction(R.string.editor_scheme_delete, ToolStyle.PLAIN, onClick = ::deleteScheme),
                ToolAction(R.string.editor_scheme_key, ToolStyle.PLAIN, KEY_SCHEME_KEY, ::startSchemeKey),
            ),
            listOf(
                ToolAction(R.string.editor_step_down, ToolStyle.PLAIN) { changeStep(-1f) },
                ToolAction(R.string.editor_step_up, ToolStyle.PLAIN) { changeStep(1f) },
                ToolAction(R.string.editor_direction_vertical, ToolStyle.PLAIN, KEY_DIRECTION, ::cycleDirection),
                ToolAction(R.string.editor_wheel_on, ToolStyle.PLAIN, KEY_WHEEL, ::toggleWheel),
                ToolAction(R.string.editor_stick, ToolStyle.PLAIN, onClick = ::startStick),
            ),
            listOf(
                ToolAction(R.string.editor_skill_center, ToolStyle.PLAIN) { startPoint(SkillControl.POINT_CENTER) },
                ToolAction(R.string.editor_skill_cancel, ToolStyle.PLAIN) { startPoint(SkillControl.POINT_CANCEL) },
                ToolAction(R.string.editor_skill_no_cancel, ToolStyle.PLAIN) { clearPoint(SkillControl.POINT_CANCEL) },
                ToolAction(R.string.editor_fire_point, ToolStyle.PLAIN) { startPoint(AimControl.POINT_FIRE) },
                ToolAction(R.string.editor_no_fire_point, ToolStyle.PLAIN) { clearPoint(AimControl.POINT_FIRE) },
            ),
        )
        val rowsContainer = LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            rows.forEach { addView(buildRow(it), LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(6) }) }
        }
        val scroller = HorizontalScrollView(themed).apply {
            isHorizontalScrollBarEnabled = false
            addView(rowsContainer, FrameLayout.LayoutParams(-2, -2))
        }
        return LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(OverlayColors.SCRIM)
                cornerRadius = dp(TOOLBAR_RADIUS_DP).toFloat()
                setStroke(dp(1), OverlayColors.OUTLINE)
            }
            elevation = dp(6).toFloat()
            setPadding(dp(10), dp(10), dp(10), dp(10))
            addView(scroller, LinearLayout.LayoutParams(-2, -2))
            status.setPadding(dp(6), dp(2), dp(6), 0)
            attachToolbarDrag(status)
            attachToolbarDrag(this)
            addView(status)
        }
    }

    private fun attachToolbarDrag(handle: View) {
        var downRawX = 0f
        var downRawY = 0f
        var startLeft = 0
        var startTop = 0
        handle.setOnTouchListener { _, event ->
            val toolbar = toolbarView ?: return@setOnTouchListener false
            val params = toolbar.layoutParams as? FrameLayout.LayoutParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startLeft = params.leftMargin
                    startTop = params.topMargin
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val maxLeft = (gameWindow.bounds.right - toolbar.width).coerceAtLeast(gameWindow.bounds.left)
                    val maxTop = (gameWindow.bounds.bottom - toolbar.height).coerceAtLeast(gameWindow.bounds.top)
                    params.rightMargin = 0
                    params.leftMargin = (startLeft + (event.rawX - downRawX).toInt()).coerceIn(gameWindow.bounds.left, maxLeft)
                    params.topMargin = (startTop + (event.rawY - downRawY).toInt()).coerceIn(gameWindow.bounds.top, maxTop)
                    toolbar.layoutParams = params
                    true
                }
                else -> false
            }
        }
    }

    private fun buildRow(actions: List<ToolAction>): LinearLayout =
        LinearLayout(themed).apply {
            orientation = LinearLayout.HORIZONTAL
            actions.forEach { action ->
                addView(buildButton(action), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
            }
        }

    private fun buildButton(action: ToolAction): TextView {
        val colors = BUTTON_COLORS.getValue(action.style)(context)
        val shape = GradientDrawable().apply {
            setColor(colors.first)
            cornerRadius = dp(PILL_RADIUS_DP).toFloat()
        }
        return TextView(themed).apply {
            setText(action.label)
            setTextColor(colors.second)
            textSize = 13f
            typeface = Typeface.create(Typeface.DEFAULT, MEDIUM_WEIGHT, false)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = RippleDrawable(ColorStateList.valueOf(OverlayColors.RIPPLE), shape, null)
            setOnClickListener { action.onClick() }
        }.also { view -> action.key?.let { buttons[it] = view } }
    }

    private fun buildToolbarParams() = FrameLayout.LayoutParams(-2, -2).apply {
        gravity = Gravity.TOP or Gravity.START
        leftMargin = gameWindow.bounds.left + dp(8)
        topMargin = gameWindow.bounds.top + dp(8)
        rightMargin = dp(8)
    }

    private fun buildWindowParams() = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply {
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        setTitle(context.getString(R.string.app_name))
    }

    private fun dp(value: Int) = (value * density).toInt()

    private fun findWindowSize() = WindowSize(gameWindow.bounds.width().toFloat(), gameWindow.bounds.height().toFloat())

    private inner class EditorCanvas(ctx: Context) : View(ctx) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(2).toFloat() }
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = OverlayColors.TEXT
            setShadowLayer(dp(OverlayColors.TEXT_OUTLINE_RADIUS_DP).toFloat(), 0f, 0f, OverlayColors.TEXT_OUTLINE)
            textSize = dp(14).toFloat()
            textAlign = Paint.Align.CENTER
        }
        private var drag: Drag = Drag.None
        private var lastX = 0f
        private var lastY = 0f

        override fun onDraw(canvas: Canvas) {
            val size = findWindowSize()
            fill.color = Color.argb(60, 0, 0, 0)
            canvas.drawRect(frameRect(), fill)
            val ordered = profile.controls.sortedBy { if (it is AimControl || it is FreeLookControl) 0 else 1 }
            ordered.forEach { drawControl(canvas, it, size) }
        }

        private fun frameRect() = RectF(gameWindow.bounds)

        private fun drawControl(canvas: Canvas, control: Control, size: WindowSize) {
            val bounds = toScreen(control.findBounds(size))
            val isSelected = control.id == selectedId
            val accent = OverlayColors.accent(context)
            fill.color = Color.argb(if (isSelected) 130 else 80, Color.red(accent), Color.green(accent), Color.blue(accent))
            stroke.color = if (isSelected) accent else OverlayColors.TEXT
            val shape = SHAPES.getValue(control.kind)
            shape(ShapeDraw(control, canvas, bounds, fill, gameWindow::place, density))
            shape(ShapeDraw(control, canvas, bounds, stroke, gameWindow::place, density))
            drawLabels(canvas, control, bounds)
            if (!isSelected) return
            val handle = toScreen(control.findHandle(size))
            canvas.drawCircle(handle.x, handle.y, dp(HANDLE_DP).toFloat(), fill.also { it.color = OverlayColors.accent(context) })
        }

        private fun drawLabels(canvas: Canvas, control: Control, bounds: RectF) {
            val lines = ControlLabels.layout(control, LabelSpace(bounds, labels, context, gameWindow::place))
            lines.forEach { (label, x, y) -> canvas.drawText(label, x, y, text) }
        }

        private fun toScreen(point: PxPoint) = PointF(gameWindow.bounds.left + point.x, gameWindow.bounds.top + point.y)

        private fun toScreen(rect: PxRect) = RectF(
            gameWindow.bounds.left + rect.left, gameWindow.bounds.top + rect.top,
            gameWindow.bounds.left + rect.right, gameWindow.bounds.top + rect.bottom,
        )

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val handler = TOUCH_HANDLERS[event.actionMasked] ?: return true
            handler(this, event)
            return true
        }

        fun onPointerDown(event: MotionEvent) {
            lastX = event.x
            lastY = event.y
            val point = pendingPoint
            if (point != null) return applyPoint(point, event)
            if (isAssigning) {
                if (tryAssignFromMouse(event)) return
                cancelAssigning()
            }
            drag = pickDrag(event.x, event.y)
            selectedId = (drag as? Drag.OnControl)?.id
            refreshAll()
        }

        private fun tryAssignFromMouse(event: MotionEvent): Boolean {
            val button = MouseButtons.ALL.firstOrNull { event.buttonState and it != 0 } ?: return false
            val slot = pendingSlots.firstOrNull() ?: return false
            if (slot !in (selected?.mouseSlots ?: emptyList())) return false
            assignBinding(Binding.Mouse(button), 0)
            return true
        }

        private fun pickDrag(x: Float, y: Float): Drag {
            val size = findWindowSize()
            val current = selected
            val handleHit = current != null && isOnHandle(toScreen(current.findHandle(size)), x, y)
            if (handleHit) return Drag.OnControl(current!!.id, DragMode.RESIZE)
            val localX = x - gameWindow.bounds.left
            val localY = y - gameWindow.bounds.top
            val smallHit = profile.controls.lastOrNull {
                it !is AimControl && it !is FreeLookControl && it.isHit(localX, localY, size)
            }
            if (smallHit != null) return Drag.OnControl(smallHit.id, DragMode.MOVE)
            val aimSelected = current as? AimControl
            val firePt = aimSelected?.firePoint?.let { (fx, fy) -> gameWindow.place(fx, fy) }
            if (firePt != null && hypot(x - firePt.x, y - firePt.y) <= dp(HANDLE_REACH_DP).toFloat()) {
                return Drag.OnControl(aimSelected.id, DragMode.FIRE_POINT)
            }
            val regionHit = profile.controls.lastOrNull {
                (it is AimControl || it is FreeLookControl) && it.isHit(localX, localY, size)
            }
            return regionHit?.let { Drag.OnControl(it.id, DragMode.MOVE) } ?: Drag.None
        }

        private fun isOnHandle(handle: PointF, x: Float, y: Float): Boolean {
            val reach = dp(HANDLE_REACH_DP).toFloat()
            return Math.abs(x - handle.x) <= reach && Math.abs(y - handle.y) <= reach
        }

        fun onPointerMove(event: MotionEvent) {
            val current = drag as? Drag.OnControl ?: return
            val control = profile.findControl(current.id) ?: return
            val size = findWindowSize()
            val moved = when (current.mode) {
                DragMode.RESIZE -> control.resizedTo(event.x - gameWindow.bounds.left, event.y - gameWindow.bounds.top, size)
                DragMode.FIRE_POINT -> control.withPoint(
                    AimControl.POINT_FIRE,
                    (event.x - gameWindow.bounds.left) / size.width,
                    (event.y - gameWindow.bounds.top) / size.height,
                )
                DragMode.MOVE -> control.moved((event.x - lastX) / size.width, (event.y - lastY) / size.height)
            }
            lastX = event.x
            lastY = event.y
            profile = profile.replacedControl(moved)
            invalidate()
        }

        fun onPointerUp(event: MotionEvent) {
            drag = Drag.None
            refreshAll()
        }
    }

    private enum class DragMode { MOVE, RESIZE, FIRE_POINT }

    private sealed interface Drag {
        object None : Drag
        data class OnControl(val id: String, val mode: DragMode) : Drag
    }

    private enum class ToolStyle { PLAIN, ACCENT }

    private class AimAxis(val label: Int, val isX: Boolean, val isY: Boolean)

    private class ShapeDraw(
        val control: Control,
        val canvas: Canvas,
        val bounds: RectF,
        val paint: Paint,
        val place: (Float, Float) -> PointF,
        val density: Float,
    ) {
        val isOutline: Boolean get() = paint.style == Paint.Style.STROKE

        fun drawPinch(pinch: PinchControl) {
            val outer = bounds.width() / 2f
            val inner = outer * (1f - pinch.step)
            canvas.drawCircle(bounds.centerX(), bounds.centerY(), outer, paint)
            if (!isOutline) return
            canvas.drawCircle(bounds.centerX(), bounds.centerY(), inner, paint)
            val head = minOf(outer - inner, outer / 3f)
            val cx = bounds.centerX()
            val cy = bounds.centerY()
            canvas.drawLine(cx + inner, cy, cx + outer, cy, paint)
            canvas.drawLine(cx - inner, cy, cx - outer, cy, paint)
            drawHead(cx + outer, cy, head, 0f)
            drawHead(cx - outer, cy, -head, 0f)
        }

        fun drawAim(aim: AimControl) {
            canvas.drawRoundRect(bounds, 24f, 24f, paint)
            val (fireX, fireY) = aim.firePoint ?: return
            val fire = place(fireX, fireY)
            val ring = END_DP * density
            canvas.drawCircle(fire.x, fire.y, ring, paint)
            if (isOutline) canvas.drawCircle(fire.x, fire.y, ring / 3f, paint)
        }

        fun drawSkill(skill: SkillControl) {
            canvas.drawCircle(bounds.centerX(), bounds.centerY(), bounds.width() / 2f, paint)
            val center = place(skill.centerX, skill.centerY)
            val arm = END_DP * density / 2f
            canvas.drawCircle(center.x, center.y, arm / 2f, paint)
            if (!isOutline) return
            canvas.drawLine(center.x - arm, center.y, center.x + arm, center.y, paint)
            canvas.drawLine(center.x, center.y - arm, center.x, center.y + arm, paint)
            canvas.drawLine(center.x, center.y, bounds.centerX(), bounds.centerY(), paint)
            val cancelX = skill.cancelX ?: return
            val cancelY = skill.cancelY ?: return
            val cancel = place(cancelX, cancelY)
            canvas.drawCircle(cancel.x, cancel.y, END_DP * density, paint)
            canvas.drawLine(cancel.x - arm, cancel.y - arm, cancel.x + arm, cancel.y + arm, paint)
            canvas.drawLine(cancel.x - arm, cancel.y + arm, cancel.x + arm, cancel.y - arm, paint)
        }

        fun drawSwipe(swipe: SwipeControl) {
            val a = place(swipe.x, swipe.y)
            val b = place(swipe.toX, swipe.toY)
            val ring = END_DP * density
            canvas.drawCircle(a.x, a.y, ring, paint)
            canvas.drawCircle(b.x, b.y, ring, paint)
            if (!isOutline) return
            val length = hypot(b.x - a.x, b.y - a.y)
            if (length <= 2f * ring) return
            val ux = (b.x - a.x) / length
            val uy = (b.y - a.y) / length
            val tipX = b.x - ux * ring
            val tipY = b.y - uy * ring
            canvas.drawLine(a.x + ux * ring, a.y + uy * ring, tipX, tipY, paint)
            drawHead(tipX, tipY, ux * ring, uy * ring)
            canvas.drawCircle(a.x, a.y, ring / 3f, paint)
        }

        fun drawArrowHeads(isHorizontal: Boolean) {
            if (!isOutline) return
            val head = minOf(bounds.width(), bounds.height()) / 3f
            val cx = bounds.centerX()
            val cy = bounds.centerY()
            if (isHorizontal) {
                canvas.drawLine(bounds.left + head, cy, bounds.right - head, cy, paint)
                drawHead(bounds.left + head, cy, -head, 0f)
                drawHead(bounds.right - head, cy, head, 0f)
                return
            }
            canvas.drawLine(cx, bounds.top + head, cx, bounds.bottom - head, paint)
            drawHead(cx, bounds.top + head, 0f, -head)
            drawHead(cx, bounds.bottom - head, 0f, head)
        }

        fun drawHead(x: Float, y: Float, dx: Float, dy: Float) {
            val px = -dy * 0.7f
            val py = dx * 0.7f
            canvas.drawLine(x, y, x - dx + px, y - dy + py, paint)
            canvas.drawLine(x, y, x - dx - px, y - dy - py, paint)
        }
    }

    private class ToolAction(val label: Int, val style: ToolStyle, val key: String? = null, val onClick: () -> Unit)

    private companion object {
        const val HANDLE_DP = 8
        const val HANDLE_REACH_DP = 24
        const val END_DP = 12f
        const val SENSITIVITY_STEP = 0.1f
        const val PAD_PUSH = 0.6f
        const val MODIFIER_MASK = KeyEvent.META_CTRL_MASK or KeyEvent.META_ALT_MASK or KeyEvent.META_META_MASK

        val AIM_AXES = listOf(
            AimAxis(R.string.editor_axis_both, isX = true, isY = true),
            AimAxis(R.string.editor_axis_x, isX = true, isY = false),
            AimAxis(R.string.editor_axis_y, isX = false, isY = true),
        )
        const val TOOLBAR_RADIUS_DP = 20
        const val PILL_RADIUS_DP = 18
        const val MEDIUM_WEIGHT = 500

        val BUTTON_COLORS: Map<ToolStyle, (Context) -> Pair<Int, Int>> = mapOf(
            ToolStyle.PLAIN to { _ -> OverlayColors.BUTTON to OverlayColors.TEXT },
            ToolStyle.ACCENT to { ctx -> OverlayColors.accent(ctx) to OverlayColors.onAccent(ctx) },
        )

        val SLOT_NAMES: Map<String, Int> = mapOf(
            TapControl.SLOT_KEY to R.string.slot_key,
            JoystickControl.SLOT_UP to R.string.slot_up,
            JoystickControl.SLOT_LEFT to R.string.slot_left,
            JoystickControl.SLOT_DOWN to R.string.slot_down,
            JoystickControl.SLOT_RIGHT to R.string.slot_right,
            ScrollControl.SLOT_FIRST to R.string.slot_scroll_first,
            ScrollControl.SLOT_SECOND to R.string.slot_scroll_second,
            SwipeControl.SLOT_KEY to R.string.slot_swipe,
            PinchControl.SLOT_IN to R.string.slot_pinch_in,
            PinchControl.SLOT_OUT to R.string.slot_pinch_out,
            FreeLookControl.SLOT_KEY to R.string.slot_look,
            SkillControl.SLOT_KEY to R.string.slot_skill,
            SkillControl.SLOT_CANCEL to R.string.slot_skill_cancel,
            AimControl.SLOT_FIRE to R.string.slot_fire,
            AimControl.SLOT_RELEASE to R.string.slot_release,
            Binding.Stick.SLOT to R.string.slot_stick,
        )

        val KEY_ACTIONS: Map<Int, (EditorOverlay) -> Unit> = mapOf(
            KeyEvent.KEYCODE_DEL to { editor -> editor.deleteSelected() },
            KeyEvent.KEYCODE_FORWARD_DEL to { editor -> editor.deleteSelected() },
        )

        val SHAPES: Map<String, (ShapeDraw) -> Unit> = mapOf(
            TapControl.KIND to { d -> d.canvas.drawCircle(d.bounds.centerX(), d.bounds.centerY(), d.bounds.width() / 2f, d.paint) },
            JoystickControl.KIND to { d -> d.canvas.drawCircle(d.bounds.centerX(), d.bounds.centerY(), d.bounds.width() / 2f, d.paint) },
            AimControl.KIND to { d -> d.drawAim(d.control as AimControl) },
            FreeLookControl.KIND to { d -> d.canvas.drawRoundRect(d.bounds, 24f, 24f, d.paint) },
            SkillControl.KIND to { d -> d.drawSkill(d.control as SkillControl) },
            SwipeControl.KIND to { d -> d.drawSwipe(d.control as SwipeControl) },
            PinchControl.KIND to { d -> d.drawPinch(d.control as PinchControl) },
            ScrollControl.KIND to { d ->
                val radius = minOf(d.bounds.width(), d.bounds.height()) / 2f
                d.canvas.drawRoundRect(d.bounds, radius, radius, d.paint)
                d.drawArrowHeads((d.control as ScrollControl).isHorizontal)
            },
        )

        val STEPPERS: Map<String, (Control, Float) -> Control> = mapOf(
            ScrollControl.KIND to { c, sign -> (c as ScrollControl).steppedBy(sign * ScrollControl.STEP_DELTA) },
            PinchControl.KIND to { c, sign -> (c as PinchControl).steppedBy(sign * PinchControl.STEP_DELTA) },
            SkillControl.KIND to { c, sign -> (c as SkillControl).steppedBy(sign * SkillControl.RANGE_DELTA) },
        )

        val DIRECTION_CYCLERS: Map<String, (Control) -> Control> = mapOf(
            ScrollControl.KIND to { c -> (c as ScrollControl).withNextDirection() },
        )

        val WHEEL_TOGGLERS: Map<String, (Control) -> Control> = mapOf(
            ScrollControl.KIND to { c -> (c as ScrollControl).withWheelToggled() },
            PinchControl.KIND to { c -> (c as PinchControl).withWheelToggled() },
        )

        val TIME_CYCLERS: Map<String, (Control) -> Control> = mapOf(
            SwipeControl.KIND to { c -> (c as SwipeControl).withNextDuration() },
        )

        val WHEEL_STATES: Map<String, (Control) -> Boolean> = mapOf(
            ScrollControl.KIND to { c -> (c as ScrollControl).usesWheel },
            PinchControl.KIND to { c -> (c as PinchControl).usesWheel },
        )

        val DIRECTION_NAMES: Map<Pair<Boolean, Boolean>, Int> = mapOf(
            (false to false) to R.string.editor_direction_vertical,
            (false to true) to R.string.editor_direction_vertical_reversed,
            (true to false) to R.string.editor_direction_horizontal,
            (true to true) to R.string.editor_direction_horizontal_reversed,
        )

        val STATUS_TEXTS: Map<String, (Control, Context) -> String> = mapOf(
            ScrollControl.KIND to { c, ctx ->
                ctx.getString(R.string.editor_scroll_status, Math.round((c as ScrollControl).step * 100f))
            },
            SwipeControl.KIND to { _, ctx -> ctx.getString(R.string.editor_swipe_status) },
            PinchControl.KIND to { c, ctx -> ctx.getString(R.string.editor_pinch_status, Math.round((c as PinchControl).step * 100f)) },
            SkillControl.KIND to { c, ctx -> ctx.getString(R.string.editor_skill_status, Math.round((c as SkillControl).range * 100f)) },
        )

        const val KEY_AXIS = "axis"
        const val KEY_REPEAT = "repeat"
        const val KEY_DIRECTION = "direction"
        const val KEY_WHEEL = "wheel"
        const val KEY_TIME = "time"
        const val KEY_SCHEME = "scheme"
        const val KEY_SCHEME_KEY = "schemeKey"

        val NAME_KEYS: Map<Int, (EditorOverlay, String) -> Unit> = mapOf(
            KeyEvent.KEYCODE_ENTER to { editor, text -> editor.commitName(text) },
            KeyEvent.KEYCODE_NUMPAD_ENTER to { editor, text -> editor.commitName(text) },
            KeyEvent.KEYCODE_ESCAPE to { editor, _ -> editor.cancelName() },
            KeyEvent.KEYCODE_DEL to { editor, text ->
                editor.renameText = text.dropLast(1)
                editor.refreshAll()
            },
        )

        val BUTTON_TEXTS: Map<String, (EditorOverlay) -> String> = mapOf(
            KEY_AXIS to { e -> e.context.getString(e.axis.label) },
            KEY_REPEAT to { e -> e.buildRepeatText() },
            KEY_DIRECTION to { e -> e.buildDirectionText() },
            KEY_WHEEL to { e -> e.buildWheelText() },
            KEY_TIME to { e -> e.buildTimeText() },
            KEY_SCHEME to { e -> e.buildSchemeText() },
            KEY_SCHEME_KEY to { e -> e.buildSchemeKeyText() },
        )

        val TOUCH_HANDLERS: Map<Int, (EditorOverlay.EditorCanvas, MotionEvent) -> Unit> = mapOf(
            MotionEvent.ACTION_DOWN to { v, e -> v.onPointerDown(e) },
            MotionEvent.ACTION_MOVE to { v, e -> v.onPointerMove(e) },
            MotionEvent.ACTION_UP to { v, e -> v.onPointerUp(e) },
            MotionEvent.ACTION_CANCEL to { v, e -> v.onPointerUp(e) },
        )
    }
}
