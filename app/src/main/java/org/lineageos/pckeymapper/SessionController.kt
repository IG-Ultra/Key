package org.lineageos.pckeymapper

import android.content.pm.PackageManager
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import org.lineageos.pckeymapper.core.Hotkey
import org.lineageos.pckeymapper.core.KeyCodes
import org.lineageos.pckeymapper.core.KeyMapEngine
import org.lineageos.pckeymapper.core.KeymapperSettings
import org.lineageos.pckeymapper.core.MouseButtons
import org.lineageos.pckeymapper.core.PadAxes
import org.lineageos.pckeymapper.core.Profile
import org.lineageos.pckeymapper.core.WindowSize

/**
 * Decides what the app is doing now. The game in front with an enabled profile starts the mapping; the
 * editor hotkey opens the editor over it; leaving the game stops everything. Keys and the mouse come in
 * from the accessibility service and go down a short list of routes, the first that takes the event wins.
 */
class SessionController(private val service: KeyMapperService) {
    private val store = KeyMapperStore.get(service)
    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val tracker = GameWindowTracker(service.packageName, service)
    private val windowStack = WindowStack(service)
    private val inputManager = service.getSystemService(InputManager::class.java)
    private val injector = TouchInjector(inputManager, service)
    private val pointer = PointerControl(inputManager)
    private val inputHider = InputHider(service)
    private val hint = HintOverlay(service)
    private val labels = BindingLabels(service)
    private val labelsOverlay = LabelsOverlay(service, labels)
    private val schemeToast = SchemeToast(service)

    private var game: ActiveGame? = null
    private var editor: EditorOverlay? = null
    private var editorPackage: String? = null
    private var pendingEditor: PendingEditor? = null
    private var isTicking = false
    private var consumedSources = 0
    private var aimButtonsMask = 0
    private var lastAimMouseX: Float? = null
    private var lastAimMouseY: Float? = null
    private val swallowedKeys = mutableSetOf<Int>()
    private val dismissedHints = mutableSetOf<String>()

    private val pollRunnable = object : Runnable {
        override fun run() {
            refresh()
            if (isPollNeeded()) handler.postDelayed(this, POLL_MS)
        }
    }
    private val tickRunnable = object : Runnable {
        override fun run() {
            game?.engine?.onTick(SystemClock.uptimeMillis())
            isTicking = isTicking && isTickNeeded()
            if (isTicking) handler.postDelayed(this, findTickMs())
        }
    }
    private val keyRoutes: List<(KeyEvent) -> Boolean> = listOf(::routeHotkey, ::routeEditor, ::routeGame)

    private inner class ActiveGame(var window: GameWindow, val profile: Profile) {
        var isPaused = false
        val engine = KeyMapEngine(profile, SystemClock::uptimeMillis, { frame -> injector.inject(frame, window) }) { index ->
            onSchemeChanged(this, index)
        }
        private val forwarded = ForwardedMouse(engine, injector)
        val mouse = MouseTouchRouter(
            engine, buildMouseRest(), forwarded,
            isOverGame = { event -> isGameUnder(this, event) },
            placeOf = { event -> fractionOf(this, event) },
        )

        /** The hidden mouse or "Mouse clicks as touch": outside aim the left button is a finger at the pointer. */
        val isMouseTouch: Boolean get() = profile.isInputHidden || profile.isMouseTouch

        /** Hidden, the game sees no mouse; otherwise everything but the left button goes on to it. */
        private fun buildMouseRest(): MouseRest =
            if (profile.isInputHidden) HiddenMouse(engine, handler) { event -> fractionOf(this, event) } else forwarded

        init {
            engine.setWindow(findSize(window))
        }

        fun updateWindow(newWindow: GameWindow) {
            window = newWindow
            engine.setWindow(findSize(newWindow))
        }
    }

    /** The layout key was pressed: the labels follow the new layout and a short note says which one it is. */
    private fun onSchemeChanged(active: ActiveGame, index: Int) {
        syncLabels()
        val name = active.profile.schemes[index].name.ifBlank { service.getString(R.string.scheme_default_name, index + 1) }
        schemeToast.show(active.window, name)
    }

    private class PendingEditor(val packageName: String, val expiresAt: Long)

    /** A run of the app that died while aiming left the pointer hidden and the mouse taken: both go back first. */
    fun start() {
        releaseInput()
        scope.launch {
            combine(store.profiles, store.settings) { _, _ -> Unit }.collect { refresh() }
        }
        refresh()
    }

    fun stop() {
        handler.removeCallbacksAndMessages(null)
        closeEditorWindow()
        stopGame()
        labelsOverlay.hide()
        schemeToast.hide()
        releaseInput()
        scope.cancel()
    }

    /** The mouse, the cursor, the mouse speed and the keyboard back to the system and the game, unconditionally. */
    fun releaseInput() {
        pointer.reset(DISPLAY_ID)
        consumedSources = -1
        applyMotionSources(0)
        inputHider.show()
    }

    /** The process is about to die: the fingers still down are cancelled, so none stays pressed in the game. */
    fun cancelTouches() = injector.cancelOpen()

    /** The settings page asks for the editor of a game it is about to bring to the front. */
    fun requestEditor(packageName: String) {
        pendingEditor = PendingEditor(packageName, SystemClock.uptimeMillis() + PENDING_MS)
        refresh()
    }

    fun onAccessibilityEvent(event: AccessibilityEvent) {
        tracker.onAccessibilityEvent(event)
        onWindowEvent()
    }

    fun onWindowEvent() {
        windowStack.invalidate()
        handler.removeCallbacks(refreshRunnable)
        handler.postDelayed(refreshRunnable, EVENT_DEBOUNCE_MS)
    }

    private val refreshRunnable = Runnable { refresh() }

    private fun isPollNeeded() = game != null || editor != null || pendingEditor != null ||
        store.profiles.value.values.any { it.isEnabled }

    private fun refresh() {
        windowStack.invalidate()
        val window = tracker.findFocused()
        openPendingEditor(window)
        syncEditor(window)
        syncGame(window)
        syncInput()
        syncHide()
        syncLabels()
        handler.removeCallbacks(pollRunnable)
        if (isPollNeeded()) handler.postDelayed(pollRunnable, POLL_MS)
    }

    private fun openPendingEditor(window: GameWindow?) {
        val pending = pendingEditor ?: return
        if (SystemClock.uptimeMillis() > pending.expiresAt) {
            pendingEditor = null
            return
        }
        if (window?.packageName != pending.packageName) return
        pendingEditor = null
        openEditor(window)
    }

    private fun syncEditor(window: GameWindow?) {
        val open = editor ?: return
        if (window == null) return
        if (window.packageName != editorPackage) return closeEditor()
        open.updateWindow(window)
    }

    private fun syncGame(window: GameWindow?) {
        val profile = window?.let { store.findProfile(it.packageName) }?.takeIf { it.isEnabled }
        if (window == null || profile == null || editor != null) return stopGame()
        val current = game
        val isSameGame = current != null && current.window.packageName == window.packageName && current.profile == profile
        if (isSameGame) return current!!.updateWindow(window)
        startGame(window, profile)
    }

    private fun startGame(window: GameWindow, profile: Profile) {
        stopGame()
        game = ActiveGame(window, profile)
        updateHint()
    }

    private fun stopGame() {
        val current = game ?: return
        current.mouse.release()
        current.engine.releaseAll()
        aimButtonsMask = 0
        lastAimMouseX = null
        lastAimMouseY = null
        game = null
        syncInput()
        syncHide()
        hint.hide()
        schemeToast.hide()
    }

    private fun togglePause() {
        val current = game ?: return
        current.isPaused = !current.isPaused
        current.mouse.release()
        current.engine.releaseAll()
        syncInput()
        syncHide()
        syncLabels()
        updateHint()
    }

    private fun toggleEditor(window: GameWindow) {
        if (editor != null) return closeEditor()
        openEditor(window)
    }

    private fun openEditor(window: GameWindow) {
        stopGame()
        val profile = store.findProfile(window.packageName) ?: Profile(window.packageName, findLabel(window.packageName))
        editorPackage = window.packageName
        editor = EditorOverlay(service, window, profile, labels, ::saveFromEditor, ::closeEditor).also { it.show() }
        syncInput()
    }

    private fun saveFromEditor(profile: Profile) {
        store.saveProfile(profile.copy(isEnabled = true))
        closeEditor()
    }

    private fun closeEditor() {
        closeEditorWindow()
        refresh()
    }

    private fun closeEditorWindow() {
        editor?.dismiss()
        editor = null
        editorPackage = null
        syncInput()
    }

    @Suppress("DEPRECATION")
    private fun findLabel(packageName: String): String = runCatching {
        val packages = service.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packages.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
        } else {
            packages.getApplicationInfo(packageName, 0)
        }
        packages.getApplicationLabel(info).toString()
    }.getOrDefault(packageName)

    /**
     * Brings the tick, the pointer and the mouse in line with what runs now. Every change of state ends here (keys,
     * pause, editor, game started or stopped, focus gone) and so does the poll, so a missed change mends itself.
     */
    private fun syncInput() {
        syncTick()
        syncCapture()
        syncMouseConsumed()
    }

    /**
     * The pointer is hidden (and the mouse raw) exactly while the aim is on and the mapping runs. The aim takes the
     * mouse first: a click turned into a finger, or a press handed on to the game, lets go when it starts.
     */
    private fun syncCapture() {
        val current = game
        val wantsCapture = current != null && !current.isPaused && current.engine.isAimActive
        if (wantsCapture == pointer.isCaptured) return
        aimButtonsMask = 0
        lastAimMouseX = null
        lastAimMouseY = null
        if (wantsCapture) startCapture(current) else pointer.restore()
        updateHint()
    }

    private fun startCapture(current: ActiveGame?) {
        current?.mouse?.release()
        pointer.capture(DISPLAY_ID)
    }

    /** On demand: only while a handler is active (a held autofire key, a gesture running, a finger of the aim down). */
    private fun isTickNeeded(): Boolean {
        val current = game ?: return false
        return !current.isPaused && current.engine.isBusy
    }

    /** Called after every input: starts the tick when something became active, the tick itself stops when all is idle. */
    private fun syncTick() {
        val wantsTick = isTickNeeded()
        if (wantsTick == isTicking) return
        isTicking = wantsTick
        handler.removeCallbacks(tickRunnable)
        if (wantsTick) handler.postDelayed(tickRunnable, findTickMs())
    }

    private fun findTickMs() = if (game?.engine?.needsFastTick == true) AUTOFIRE_TICK_MS else TICK_MS

    /**
     * The service takes the mouse from the game while aiming, and while its left button is turned into touches.
     * While aiming it also takes the captured mouse (SOURCE_MOUSE_RELATIVE), so the aim keeps working when the game
     * asks for pointer capture itself. It takes the gamepad sticks while the layout reads an axis (and while the
     * editor waits for one).
     */
    private fun syncMouseConsumed() {
        val aim = if (pointer.isCaptured) InputDevice.SOURCE_MOUSE or InputDevice.SOURCE_MOUSE_RELATIVE else 0
        val mouse = if (isTouchingWithMouse() || isFollowingPointer()) InputDevice.SOURCE_MOUSE else 0
        val pad = if (isReadingPadAxes()) InputDevice.SOURCE_JOYSTICK else 0
        applyMotionSources(aim or mouse or pad)
    }

    /** Remembered only once the system took it, so a change that did not reach it is sent again on the next sync. */
    private fun applyMotionSources(sources: Int) {
        if (sources == consumedSources) return
        if (service.setMotionSources(sources)) consumedSources = sources
    }

    /** A skill cast held needs the pointer position, so the mouse comes to the service for as long as the key is down. */
    private fun isFollowingPointer(): Boolean {
        val current = game ?: return false
        return !current.isPaused && current.engine.wantsPointer
    }

    private fun isReadingPadAxes(): Boolean {
        if (editor != null) return true
        val current = game ?: return false
        return !current.isPaused && current.engine.usesPadAxes
    }

    private fun isTouchingWithMouse(): Boolean {
        val current = game ?: return false
        return !current.isPaused && current.isMouseTouch
    }

    private fun isHidingInput(): Boolean {
        val current = game ?: return false
        return !current.isPaused && current.profile.isInputHidden
    }

    /**
     * The game does not see the keyboard and mouse exactly while its mapping runs (not paused, not in the
     * editor) and the profile asks for it. Written again on every refresh: the system also clears it by
     * itself when the focus leaves the game, and this puts it back when the game returns.
     */
    private fun syncHide() {
        syncMouseConsumed()
        val current = game
        if (!isHidingInput() || current == null) return inputHider.show()
        inputHider.hide(current.window.packageName)
    }

    /** The key labels show exactly while the mapping runs (not paused, not in the editor) and are not turned off. */
    private fun syncLabels() {
        val current = game?.takeUnless { it.isPaused }
        val opacity = store.settings.value.labelOpacity
        if (current == null || opacity <= 0) return labelsOverlay.hide()
        labelsOverlay.show(current.window, current.profile.withActiveScheme(current.engine.schemeIndex), opacity)
    }

    private fun updateHint() {
        val current = game ?: return
        val settings = store.settings.value
        val isHidden = !settings.isHintShown || current.window.packageName in dismissedHints
        if (isHidden) return hint.hide()
        val text = buildHintText(current, settings)
        hint.show(current.window, text, isTouchable = !pointer.isCaptured) { dismissedHints.add(current.window.packageName) }
    }

    private fun buildHintText(current: ActiveGame, settings: KeymapperSettings): String {
        val editorKeys = labels.ofHotkey(settings.editorHotkey)
        val aimKey = labels.ofKey(current.profile.aimToggleKey)
        val releaseKey = current.engine.releaseKey.takeIf { it != KeyCodes.NONE }?.let(labels::ofKey)
        return when {
            current.isPaused -> service.getString(R.string.hint_paused, labels.ofHotkey(settings.pauseHotkey))
            pointer.isCaptured && releaseKey != null -> service.getString(R.string.hint_aim_release, aimKey, releaseKey)
            pointer.isCaptured -> service.getString(R.string.hint_aim, aimKey)
            current.engine.isAimSuspended && releaseKey != null -> service.getString(R.string.hint_aim_suspended, releaseKey)
            else -> service.getString(R.string.hint_on, editorKeys)
        }
    }

    // Keys

    fun onKeyEvent(event: KeyEvent): Boolean {
        val isConsumed = keyRoutes.any { it(event) }
        syncInput()
        return isConsumed
    }

    private fun routeHotkey(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (event.action == KeyEvent.ACTION_UP) return swallowedKeys.remove(code)
        if (code in swallowedKeys) return true
        val action = HOTKEY_ACTIONS.firstOrNull { (select, _) ->
            select(store.settings.value).isMatching(code, event.metaState)
        }?.second ?: return false
        val window = tracker.findFocused() ?: return false
        swallowedKeys.add(code)
        action(this, window)
        return true
    }

    private fun routeEditor(event: KeyEvent): Boolean {
        val open = editor ?: return false
        open.onKey(event)
        return true
    }

    private fun routeGame(event: KeyEvent): Boolean {
        val current = game?.takeUnless { it.isPaused } ?: return false
        val isDown = event.action == KeyEvent.ACTION_DOWN
        if (event.isFromSource(InputDevice.SOURCE_GAMEPAD)) return current.engine.onPadButton(event.keyCode, isDown)
        return current.engine.onKey(event.keyCode, isDown)
    }

    // Mouse (only arrives while the service consumes it: aiming, a skill held, the hidden mouse, or clicks as touch)

    fun onMotionEvent(event: MotionEvent) {
        try {
            if (event.isFromSource(InputDevice.SOURCE_JOYSTICK)) routePad(event) else routeMouse(event)
        } finally {
            syncInput()
        }
    }

    /** Sticks, triggers and the hat: every axis the profile can read goes to the engine, or to the editor that waits for one. */
    private fun routePad(event: MotionEvent) {
        val open = editor
        if (open != null) return PadAxes.ALL.forEach { open.onPadAxis(it, event.getAxisValue(it)) }
        val current = game?.takeUnless { it.isPaused } ?: return
        PadAxes.ALL.forEach { current.engine.onPadAxis(it, event.getAxisValue(it)) }
    }

    private fun routeMouse(event: MotionEvent) {
        val current = game?.takeUnless { it.isPaused } ?: return
        val isCapturedByGame = event.isFromSource(InputDevice.SOURCE_MOUSE_RELATIVE)
        if (current.engine.wantsPointer && !isCapturedByGame) trackPointer(current, event)
        if (current.engine.isAimActive) return routeAimMouse(current.engine, event, isCapturedByGame)
        if (isCapturedByGame || !current.isMouseTouch) return
        current.mouse.route(event)
    }

    private fun routeAimMouse(engine: KeyMapEngine, event: MotionEvent, isCapturedByGame: Boolean) {
        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER -> {
                lastAimMouseX = event.x
                lastAimMouseY = event.y
            }
            MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_MOVE -> {
                var dx = event.getAxisValue(MotionEvent.AXIS_RELATIVE_X)
                var dy = event.getAxisValue(MotionEvent.AXIS_RELATIVE_Y)
                if (dx == 0f && dy == 0f && !isCapturedByGame) {
                    val prevX = lastAimMouseX
                    val prevY = lastAimMouseY
                    if (prevX != null && prevY != null) {
                        dx = event.x - prevX
                        dy = event.y - prevY
                    }
                    lastAimMouseX = event.x
                    lastAimMouseY = event.y
                }
                if (dx != 0f || dy != 0f) engine.onMouseMove(dx, dy)
            }
            MotionEvent.ACTION_SCROLL -> {
                engine.onWheel(wheelOf(event), event.getAxisValue(MotionEvent.AXIS_HSCROLL))
            }
        }
        syncAimButtons(engine, event)
    }

    private fun syncAimButtons(engine: KeyMapEngine, event: MotionEvent) {
        val action = event.actionMasked
        val newMask = when (action) {
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> 0
            MotionEvent.ACTION_BUTTON_PRESS -> event.buttonState or event.actionButton
            MotionEvent.ACTION_BUTTON_RELEASE -> event.buttonState and event.actionButton.inv()
            else -> event.buttonState
        }
        if (newMask == aimButtonsMask) return
        val changed = aimButtonsMask xor newMask
        MouseButtons.ALL.forEach { button ->
            if (changed and button != 0) {
                engine.onMouseButton(button, newMask and button != 0)
            }
        }
        aimButtonsMask = newMask
    }

    /** A skill held follows the pointer: its place in the window goes to the engine on every move. */
    private fun trackPointer(game: ActiveGame, event: MotionEvent) {
        if (event.actionMasked !in POINTER_ACTIONS) return
        val (x, y) = fractionOf(game, event)
        game.engine.onPointer(x, y)
    }

    /** A click there reaches the game: inside its window and under no other window (taskbar, Start menu, a panel). */
    private fun isGameUnder(game: ActiveGame, event: MotionEvent) = windowStack.isGameAt(game.window, event.x, event.y)

    private fun fractionOf(game: ActiveGame, event: MotionEvent): Pair<Float, Float> {
        val bounds = game.window.bounds
        return ((event.x - bounds.left) / bounds.width()) to ((event.y - bounds.top) / bounds.height())
    }

    private companion object {
        const val DISPLAY_ID = 0
        const val POLL_MS = 1000L
        const val TICK_MS = 30L
        const val AUTOFIRE_TICK_MS = 15L
        val POINTER_ACTIONS = setOf(MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_MOVE)
        const val EVENT_DEBOUNCE_MS = 120L
        const val PENDING_MS = 60_000L

        fun findSize(window: GameWindow) =
            WindowSize(window.bounds.width().toFloat(), window.bounds.height().toFloat())

        val HOTKEY_ACTIONS: List<Pair<(KeymapperSettings) -> Hotkey, (SessionController, GameWindow) -> Unit>> = listOf(
            { s: KeymapperSettings -> s.editorHotkey } to { c: SessionController, w: GameWindow -> c.toggleEditor(w) },
            { s: KeymapperSettings -> s.pauseHotkey } to { c: SessionController, _: GameWindow -> c.togglePause() },
        )
    }
}
