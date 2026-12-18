package org.lineageos.pckeymapper

import android.accessibilityservice.AccessibilityService
import android.app.ActivityManager
import android.content.res.Configuration
import android.graphics.PointF
import android.graphics.Rect
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo

/** The app window that has the focus: who it is and where it is on the screen. */
data class GameWindow(val packageName: String, val taskId: Int, val displayId: Int, val bounds: Rect) {
    /** A place given as fractions of the window, as a point on the screen. */
    fun place(fx: Float, fy: Float) = PointF(bounds.left + fx * bounds.width(), bounds.top + fy * bounds.height())
}

class GameWindowTracker(
    private val ownPackage: String,
    private val service: AccessibilityService? = null,
) {
    private var canUseTaskManager = atmInstanceMethod != null && atmGetTasksMethod != null
    @Volatile
    private var lastEventPackage: String? = null

    fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString()?.takeIf { it.isNotBlank() } ?: return
        if (pkg == ownPackage) {
            val className = event.className?.toString().orEmpty()
            if (className.endsWith("MainActivity")) {
                lastEventPackage = ownPackage
            }
            return
        }
        if (pkg in TRANSIENT_PACKAGES) return
        lastEventPackage = pkg
    }

    /** The focused app window, or null when the focus is on the desktop, the launcher or this app. */
    fun findFocused(): GameWindow? {
        if (canUseTaskManager) {
            val fromTasks = findFromActivityTaskManager()
            if (fromTasks != null) return fromTasks
        }
        return findFromAccessibilityWindows()
    }

    private fun findFromActivityTaskManager(): GameWindow? {
        val tasks = try {
            val atm = atmInstanceMethod?.invoke(null) ?: return null
            @Suppress("UNCHECKED_CAST")
            atmGetTasksMethod?.invoke(atm, MAX_TASKS) as? List<ActivityManager.RunningTaskInfo>
        } catch (t: Throwable) {
            if (t.cause is SecurityException || t is SecurityException) {
                canUseTaskManager = false
            }
            return null
        } ?: return null

        return tasks.firstOrNull(::isCandidateTask)?.let(::buildTaskWindow)
    }

    private fun isCandidateTask(task: ActivityManager.RunningTaskInfo): Boolean {
        val packageName = task.topActivity?.packageName ?: return false
        val isFocused = runCatching { isFocusedField?.getBoolean(task) }.getOrNull() ?: true
        val isVisible = runCatching { isVisibleField?.getBoolean(task) }.getOrNull() ?: true
        val displayId = runCatching { displayIdField?.getInt(task) }.getOrNull() ?: Display.DEFAULT_DISPLAY
        val topType = runCatching { topActivityTypeField?.getInt(task) }.getOrNull() ?: ACTIVITY_TYPE_STANDARD
        return isFocused &&
            isVisible &&
            displayId == Display.DEFAULT_DISPLAY &&
            topType == ACTIVITY_TYPE_STANDARD &&
            packageName != ownPackage &&
            packageName !in IGNORED_PACKAGES
    }

    private fun buildTaskWindow(task: ActivityManager.RunningTaskInfo): GameWindow {
        val mainFrame = runCatching { mainWindowFrameField?.get(task) as? Rect }.getOrNull()?.takeUnless { it.isEmpty }
        val configBounds = runCatching {
            val config = configurationField?.get(task) as? Configuration ?: return@runCatching null
            val winConfig = windowConfigField?.get(config) ?: return@runCatching null
            winConfigBoundsMethod?.invoke(winConfig) as? Rect
        }.getOrNull()
        val bounds = mainFrame ?: configBounds ?: Rect()
        val displayId = runCatching { displayIdField?.getInt(task) }.getOrNull() ?: Display.DEFAULT_DISPLAY
        return GameWindow(task.topActivity!!.packageName, task.taskId, displayId, Rect(bounds))
    }

    private fun findFromAccessibilityWindows(): GameWindow? {
        val accessibility = service ?: return null
        val windows = runCatching {
            accessibility.windowsOnAllDisplays.get(Display.DEFAULT_DISPLAY)
        }.getOrNull()?.takeIf { it.isNotEmpty() }
            ?: runCatching { accessibility.windows }.getOrNull().orEmpty()
        val appWindows = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .sortedByDescending { it.layer }

        val target = appWindows.firstOrNull { it.isFocused || it.isActive } ?: appWindows.firstOrNull()
        val rootPkg = target?.root?.packageName?.toString()
            ?: accessibility.rootInActiveWindow?.packageName?.toString()
        val pkg = rootPkg ?: lastEventPackage ?: return null

        if (rootPkg != null && rootPkg != ownPackage && rootPkg !in TRANSIENT_PACKAGES) {
            lastEventPackage = rootPkg
        }

        if (pkg == ownPackage || pkg in IGNORED_PACKAGES) return null
        val bounds = Rect()
        if (target != null) {
            target.getBoundsInScreen(bounds)
        }
        if (bounds.isEmpty) {
            val windowManager = accessibility.getSystemService(WindowManager::class.java)
            bounds.set(windowManager.currentWindowMetrics.bounds)
        }
        return GameWindow(
            packageName = pkg,
            taskId = target?.let(::taskIdOf) ?: -1,
            displayId = target?.displayId ?: Display.DEFAULT_DISPLAY,
            bounds = bounds,
        )
    }

    private fun taskIdOf(window: AccessibilityWindowInfo): Int =
        runCatching { windowTaskIdMethod?.invoke(window) as? Int }.getOrNull() ?: window.id

    private companion object {
        const val MAX_TASKS = 12
        const val ACTIVITY_TYPE_STANDARD = 1
        val IGNORED_PACKAGES = setOf("com.android.systemui", "com.android.settings", "com.android.launcher3")
        val TRANSIENT_PACKAGES = setOf("com.android.systemui")

        val windowTaskIdMethod = runCatching {
            AccessibilityWindowInfo::class.java.getMethod("getTaskId")
        }.getOrNull()

        val atmClass = runCatching { Class.forName("android.app.ActivityTaskManager") }.getOrNull()
        val atmInstanceMethod = runCatching { atmClass?.getMethod("getInstance") }.getOrNull()
        val atmGetTasksMethod = runCatching {
            atmClass?.getMethod("getTasks", Int::class.javaPrimitiveType)
        }.getOrNull()

        val taskClass = ActivityManager.RunningTaskInfo::class.java
        val isFocusedField = runCatching { taskClass.getField("isFocused") }.getOrNull()
        val isVisibleField = runCatching { taskClass.getField("isVisible") }.getOrNull()
        val displayIdField = runCatching { taskClass.getField("displayId") }.getOrNull()
        val topActivityTypeField = runCatching { taskClass.getField("topActivityType") }.getOrNull()
        val mainWindowFrameField = runCatching { taskClass.getField("topActivityMainWindowFrame") }.getOrNull()
        val configurationField = runCatching { taskClass.getField("configuration") }.getOrNull()
        val windowConfigField = runCatching { Configuration::class.java.getField("windowConfiguration") }.getOrNull()
        val winConfigBoundsMethod = runCatching {
            Class.forName("android.app.WindowConfiguration").getMethod("getBounds")
        }.getOrNull()
    }
}
