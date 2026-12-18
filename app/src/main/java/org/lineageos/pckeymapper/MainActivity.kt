package org.lineageos.pckeymapper

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleResumeEffect
import org.lineageos.pckeymapper.core.Profile
import org.lineageos.pckeymapper.ui.GameChoice
import org.lineageos.pckeymapper.ui.KeyMapperScreen
import org.lineageos.pckeymapper.ui.KeyMapperTheme

class MainActivity : ComponentActivity() {
    private val store by lazy { KeyMapperStore.get(this) }
    private var exportPackage: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            KeyMapperTheme {
                KeyMapperRoot()
            }
        }
    }

    @Composable
    private fun KeyMapperRoot() {
        var isServiceOn by remember { mutableStateOf(ServiceEnabler.isEnabled(this)) }
        LifecycleResumeEffect(Unit) {
            isServiceOn = ServiceEnabler.isEnabled(this@MainActivity)
            onPauseOrDispose {}
        }
        val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
            it?.let(::writeExport)
        }
        val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
            it?.let(::readImport)
        }
        KeyMapperScreen(
            store = store,
            labels = BindingLabels(this),
            isServiceOn = isServiceOn,
            findGames = ::findLaunchableGames,
            onServiceChange = { on ->
                if (on) ServiceEnabler.enable(this) else ServiceEnabler.disable(this)
                isServiceOn = ServiceEnabler.isEnabled(this)
            },
            onEdit = ::openEditorOver,
            onExport = { packageName ->
                exportPackage = packageName
                exporter.launch("$packageName.keymap.json")
            },
            onImport = { importer.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) },
        )
    }

    @Suppress("DEPRECATION")
    private fun findLaunchableGames(): List<GameChoice> {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val known = store.profiles.value.keys + packageName
        val activities = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.queryIntentActivities(launcher, PackageManager.ResolveInfoFlags.of(0))
        } else {
            packageManager.queryIntentActivities(launcher, 0)
        }
        return activities
            .map { GameChoice(it.activityInfo.packageName, it.loadLabel(packageManager).toString()) }
            .filter { it.packageName !in known }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }

    /** Brings the game to the front; the editor opens over it as soon as it has the focus. */
    private fun openEditorOver(profile: Profile) {
        val isReady = ServiceEnabler.enable(this)
        store.saveProfile(profile)
        val running = KeyMapperService.instance
        if (running != null) running.requestEditor(profile.packageName) else KeyMapperService.requestEditorOnStart(profile.packageName)
        if (!isReady) return
        val launch = packageManager.getLaunchIntentForPackage(profile.packageName)
        if (launch == null) return Toast.makeText(this, R.string.toast_cannot_open_game, Toast.LENGTH_SHORT).show()
        startActivity(launch)
    }

    private fun writeExport(uri: Uri) {
        val text = exportPackage?.let(store::exportProfile) ?: return
        val isWritten = runCatching {
            contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
        }.isSuccess
        showToast(if (isWritten) R.string.toast_exported else R.string.toast_export_failed)
    }

    private fun readImport(uri: Uri) {
        val text = runCatching { contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() } }.getOrNull()
        val profile = text?.let(store::importProfile)
        showToast(if (profile != null) R.string.toast_imported else R.string.toast_import_failed)
    }

    private fun showToast(message: Int) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}
