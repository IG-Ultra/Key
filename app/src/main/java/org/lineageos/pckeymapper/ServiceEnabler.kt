package org.lineageos.pckeymapper

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast

/** Switches the app's own accessibility service on and off, falling back to Accessibility Settings when unprivileged. */
object ServiceEnabler {
    fun isEnabled(context: Context): Boolean {
        if (KeyMapperService.instance != null) return true
        val own = componentOf(context)
        return readEntries(context).any { ComponentName.unflattenFromString(it) == own }
    }

    fun enable(context: Context): Boolean {
        if (isEnabled(context)) return true
        val entries = readEntries(context) + componentOf(context).flattenToString()
        val written = runCatching {
            write(context, entries)
            Settings.Secure.putInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
        }.isSuccess
        if (written) return true
        openAccessibilitySettings(context)
        return false
    }

    fun disable(context: Context): Boolean {
        val own = componentOf(context)
        val written = runCatching {
            write(context, readEntries(context).filter { ComponentName.unflattenFromString(it) != own })
        }.isSuccess
        if (written) return true
        val running = KeyMapperService.instance
        if (running != null) {
            running.disableSelf()
            return true
        }
        openAccessibilitySettings(context)
        return false
    }

    private fun openAccessibilitySettings(context: Context) {
        Toast.makeText(context, R.string.toast_enable_accessibility, Toast.LENGTH_LONG).show()
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    private fun write(context: Context, entries: List<String>) {
        Settings.Secure.putString(
            context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, entries.joinToString(":"),
        )
    }

    private fun readEntries(context: Context): List<String> =
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            .orEmpty().split(":").filter { it.isNotBlank() }

    private fun componentOf(context: Context) = ComponentName(context, KeyMapperService::class.java)
}
