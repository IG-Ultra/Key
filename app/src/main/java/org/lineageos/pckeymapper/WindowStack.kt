package org.lineageos.pckeymapper

import android.accessibilityservice.AccessibilityService
import android.graphics.Region
import android.view.accessibility.AccessibilityWindowInfo
import kotlin.math.floor

/**
 * The windows that take a click, as the accessibility service reports them (`flagRetrieveInteractiveWindows`):
 * the taskbar, the Start menu, the notification and quick settings panels, other apps, the hint of this app.
 */
class WindowStack(private val service: AccessibilityService) {
    private class Area(val taskId: Int, val layer: Int, val region: Region)

    private class Snapshot(val displayId: Int, val areas: List<Area>)

    private var snapshot: Snapshot? = null

    fun invalidate() {
        snapshot = null
    }

    fun isGameAt(game: GameWindow, x: Float, y: Float): Boolean {
        val px = floor(x).toInt()
        val py = floor(y).toInt()
        if (!game.bounds.contains(px, py)) return false
        val top = findAreas(game.displayId).firstOrNull { it.region.contains(px, py) } ?: return true
        return top.taskId == game.taskId
    }

    private fun findAreas(displayId: Int): List<Area> {
        val current = snapshot?.takeIf { it.displayId == displayId }
        if (current != null) return current.areas
        return readAreas(displayId).also { snapshot = Snapshot(displayId, it) }
    }

    private fun readAreas(displayId: Int): List<Area> {
        val windows = runCatching { service.windowsOnAllDisplays.get(displayId) }.getOrNull().orEmpty()
        return windows.map(::buildArea).sortedByDescending { it.layer }
    }

    private fun buildArea(window: AccessibilityWindowInfo): Area {
        val region = Region()
        window.getRegionInScreen(region)
        val taskId = runCatching { windowTaskIdMethod?.invoke(window) as? Int }.getOrNull() ?: window.id
        return Area(taskId, window.layer, region)
    }

    private companion object {
        val windowTaskIdMethod = runCatching {
            AccessibilityWindowInfo::class.java.getMethod("getTaskId")
        }.getOrNull()
    }
}
