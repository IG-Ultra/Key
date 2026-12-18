package org.lineageos.pckeymapper

import android.accessibilityservice.AccessibilityService
import android.hardware.input.InputManager
import android.os.Build
import android.view.Display
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityEvent

/**
 * The way keys and the mouse reach the app while the game keeps the focus. The system hands every key to
 * [onKeyEvent] first (true keeps it from the game), and, while the aim is on, every mouse event to
 * [onMotionEvent] instead of the game (the sources asked for are not sent on). Gamepad buttons are key events
 * (source gamepad) and come through [onKeyEvent] like the keyboard; the gamepad sticks, triggers and hat are
 * generic motion events of SOURCE_JOYSTICK and come through [onMotionEvent] while they are asked for.
 */
class KeyMapperService : AccessibilityService() {
    private var session: SessionController? = null

    override fun onServiceConnected() {
        instance = this
        installCrashGuard()
        session = SessionController(this).also { it.start() }
        pendingEditorPackage?.let { requestEditor(it) }
        pendingEditorPackage = null
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        session?.onAccessibilityEvent(event)
    }

    // A failure here must never hold back the keyboard: the key then goes to the game as usual.
    override fun onKeyEvent(event: KeyEvent): Boolean =
        runCatching { session?.onKeyEvent(event) }.getOrNull() ?: false

    override fun onMotionEvent(event: MotionEvent) {
        runCatching { session?.onMotionEvent(event) }
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        stopSession()
        return super.onUnbind(intent)
    }

    // The system does not always unbind before it destroys the service.
    override fun onDestroy() {
        stopSession()
        super.onDestroy()
    }

    private fun stopSession() {
        session?.stop()
        session = null
        instance = null
    }

    /**
     * The hidden cursor and the raw mouse belong to the display and outlive the app. If the app dies while aiming,
     * they are set back before it goes, so the mouse never stays hidden until the next start of the service. The
     * fingers still down (a held fire button, the aim's finger) are cancelled first, so the game does not keep firing.
     */
    private fun installCrashGuard() {
        if (isCrashGuardInstalled) return
        isCrashGuardInstalled = true
        val pointer = PointerControl(getSystemService(InputManager::class.java))
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { instance?.session?.cancelTouches() }
            runCatching { pointer.reset(Display.DEFAULT_DISPLAY) }
            previous?.uncaughtException(thread, error)
        }
    }

    /**
     * Asks the system to keep the mouse and/or the gamepad sticks from the game (and send them here), or to give
     * them back. [sources] is a mask of InputDevice.SOURCE_MOUSE, SOURCE_MOUSE_RELATIVE and SOURCE_JOYSTICK, 0 for
     * none. False when the service is not connected (nothing was changed).
     */
    fun setMotionSources(sources: Int): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return false
        val info = serviceInfo ?: return false
        info.motionEventSources = sources
        serviceInfo = info
        return true
    }

    fun requestEditor(packageName: String) {
        session?.requestEditor(packageName)
    }

    companion object {
        @Volatile
        var instance: KeyMapperService? = null
            private set

        // An editor asked for before the service was running opens when it connects.
        @Volatile
        private var pendingEditorPackage: String? = null

        // Once per process: the service can connect again without the process restarting.
        private var isCrashGuardInstalled = false

        fun requestEditorOnStart(packageName: String) {
            pendingEditorPackage = packageName
        }
    }
}
