package org.lineageos.pckeymapper

import android.content.Context
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.lineageos.pckeymapper.core.KeymapperSettings
import org.lineageos.pckeymapper.core.Profile
import org.lineageos.pckeymapper.core.ProfileCodec

/** Profiles and settings saved on the device, one file each. The service and the settings share it. */
class KeyMapperStore private constructor(context: Context) {
    private val profileDir = File(context.filesDir, "profiles").apply { mkdirs() }
    private val settingsFile = File(context.filesDir, "settings.json")

    private val profilesState = MutableStateFlow(readProfiles())
    private val settingsState = MutableStateFlow(readSettings())

    val profiles: StateFlow<Map<String, Profile>> get() = profilesState
    val settings: StateFlow<KeymapperSettings> get() = settingsState

    fun findProfile(packageName: String): Profile? = profilesState.value[packageName]

    fun saveProfile(profile: Profile) {
        writeAtomically(fileOf(profile.packageName), ProfileCodec.encode(profile))
        profilesState.value = profilesState.value + (profile.packageName to profile)
    }

    fun deleteProfile(packageName: String) {
        fileOf(packageName).delete()
        profilesState.value = profilesState.value - packageName
    }

    fun saveSettings(settings: KeymapperSettings) {
        writeAtomically(settingsFile, ProfileCodec.encodeSettings(settings))
        settingsState.value = settings
    }

    /** Reads a profile file the person picked. Null when it is not a profile. */
    fun importProfile(text: String): Profile? {
        val profile = ProfileCodec.decode(text) ?: return null
        saveProfile(profile)
        return profile
    }

    fun exportProfile(packageName: String): String? = findProfile(packageName)?.let(ProfileCodec::encode)

    private fun fileOf(packageName: String) = File(profileDir, "$packageName.json")

    private fun readProfiles(): Map<String, Profile> =
        profileDir.listFiles { file -> file.extension == "json" }.orEmpty()
            .mapNotNull { ProfileCodec.decode(it.readText()) }
            .associateBy { it.packageName }

    private fun readSettings(): KeymapperSettings =
        if (settingsFile.exists()) ProfileCodec.decodeSettings(settingsFile.readText()) else KeymapperSettings()

    private fun writeAtomically(target: File, text: String) {
        val temp = File(target.parentFile, "${target.name}.tmp")
        temp.writeText(text)
        temp.renameTo(target)
    }

    companion object {
        @Volatile
        private var instance: KeyMapperStore? = null

        fun get(context: Context): KeyMapperStore =
            instance ?: synchronized(this) {
                instance ?: KeyMapperStore(context.applicationContext).also { instance = it }
            }
    }
}
