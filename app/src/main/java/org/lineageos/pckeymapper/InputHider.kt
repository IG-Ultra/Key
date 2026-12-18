package org.lineageos.pckeymapper

import android.content.Context
import android.provider.Settings

/**
 * Hides the physical keyboard and mouse from one game. The system watches a secure setting with the uid of
 * the game: while it is set, apps are told there is no keyboard or mouse, and the keyboard and mouse events
 * stop reaching that game's windows.
 */
class InputHider(private val context: Context) {
    fun hide(packageName: String) {
        val uid = runCatching { context.packageManager.getPackageUid(packageName, 0) }.getOrNull() ?: return
        write(uid)
    }

    fun show() = write(0)

    private fun write(uid: Int) {
        runCatching {
            val resolver = context.contentResolver
            if (Settings.Secure.getInt(resolver, SETTING, 0) == uid) return
            Settings.Secure.putInt(resolver, SETTING, uid)
        }
    }

    private companion object {
        const val SETTING = "pc_keymapper_hide_uid"
    }
}
