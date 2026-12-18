package org.lineageos.pckeymapper.core

/** One full set of controls of a game: a layout. A blank [name] shows as its number. */
data class Scheme(val name: String = "", val controls: List<Control> = emptyList())

/**
 * The mapping of one game (one package). It holds one or more layouts ([schemes]); the one at
 * [activeScheme] is what the controls helpers read and change, and what plays. [schemeKey] cycles to the next.
 */
data class Profile(
    val packageName: String,
    val label: String,
    val isEnabled: Boolean = true,
    val sensitivity: Float = 1f,
    val aimToggleKey: Int = KeyCodes.F1,
    /** The game is told there is no physical keyboard or mouse while the mapping runs. */
    val isInputHidden: Boolean = false,
    /** Outside aim, the left mouse button is a finger at the pointer, for games that ignore the mouse. */
    val isMouseTouch: Boolean = false,
    val schemes: List<Scheme> = listOf(Scheme()),
    /** Index of the layout in use. Not saved: a game always starts on its first layout. */
    val activeScheme: Int = 0,
    /** The key that switches to the next layout. KeyCodes.NONE turns it off. */
    val schemeKey: Int = KeyCodes.NONE,
) {
    val activeIndex: Int get() = activeScheme.coerceIn(0, schemes.lastIndex.coerceAtLeast(0))

    val controls: List<Control> get() = schemes.getOrNull(activeIndex)?.controls ?: emptyList()

    fun withControl(control: Control): Profile =
        withControls { list -> list.filter { it.id != control.id } + control }

    fun withoutControl(id: String): Profile = withControls { list -> list.filter { it.id != id } }

    fun replacedControl(control: Control): Profile =
        withControls { list -> list.map { if (it.id == control.id) control else it } }

    fun findControl(id: String): Control? = controls.firstOrNull { it.id == id }

    private fun withControls(transform: (List<Control>) -> List<Control>): Profile = copy(
        schemes = schemes.mapIndexed { i, scheme ->
            if (i == activeIndex) scheme.copy(controls = transform(scheme.controls)) else scheme
        },
    )

    fun withActiveScheme(index: Int): Profile = copy(activeScheme = index.coerceIn(0, schemes.lastIndex))

    fun withNextScheme(): Profile = withActiveScheme((activeIndex + 1) % schemes.size)

    /** A new empty layout, now the active one. */
    fun withAddedScheme(): Profile = copy(schemes = schemes + Scheme(), activeScheme = schemes.size)

    fun withRenamedScheme(name: String): Profile = copy(
        schemes = schemes.mapIndexed { i, scheme -> if (i == activeIndex) scheme.copy(name = name.trim().take(MAX_SCHEME_NAME)) else scheme },
    )

    /** Deletes the active layout. The last one stays: a game always has one. */
    fun withoutActiveScheme(): Profile {
        if (schemes.size < 2) return this
        val rest = schemes.filterIndexed { i, _ -> i != activeIndex }
        return copy(schemes = rest, activeScheme = activeIndex.coerceAtMost(rest.lastIndex))
    }

    companion object {
        const val MIN_SENSITIVITY = 0.1f
        const val MAX_SENSITIVITY = 5f
        const val MAX_SCHEME_NAME = 24
        const val MAX_SCHEMES = 8
    }
}

/** App wide settings, shared by every profile. */
data class KeymapperSettings(
    val editorHotkey: Hotkey = Hotkey(MetaMasks.CTRL or MetaMasks.SHIFT, KeyCodes.K),
    val pauseHotkey: Hotkey = Hotkey(MetaMasks.CTRL or MetaMasks.SHIFT, KeyCodes.M),
    val isHintShown: Boolean = true,
    /** How strong the key labels over the game are, in percent. 0 turns them off. */
    val labelOpacity: Int = KeymapperSettings.DEFAULT_LABEL_OPACITY,
) {
    companion object {
        const val DEFAULT_LABEL_OPACITY = 70
        const val MAX_LABEL_OPACITY = 100
    }
}

object ControlIds {
    /** An id not used yet in the profile, like tap-3. */
    fun buildNext(profile: Profile, kind: String): String {
        val taken = profile.controls.map { it.id }.toSet()
        return generateSequence(1) { it + 1 }.map { "$kind-$it" }.first { it !in taken }
    }
}

object ControlFactory {
    private val BUILDERS: Map<String, (String) -> Control> = mapOf(
        TapControl.KIND to { id -> TapControl(id, 0.5f, 0.5f) },
        JoystickControl.KIND to { id ->
            JoystickControl(
                id, 0.18f, 0.72f,
                up = Binding.Key(KeyCodes.W), left = Binding.Key(KeyCodes.A),
                down = Binding.Key(KeyCodes.S), right = Binding.Key(KeyCodes.D),
            )
        },
        AimControl.KIND to { id -> AimControl(id, 0.5f, 0.1f, 0.95f, 0.9f) },
        ScrollControl.KIND to { id -> ScrollControl(id, 0.5f, 0.5f) },
        SwipeControl.KIND to { id -> SwipeControl(id, 0.5f, 0.6f, 0.5f, 0.3f) },
        PinchControl.KIND to { id -> PinchControl(id, 0.5f, 0.5f) },
        SkillControl.KIND to { id -> SkillControl(id, 0.82f, 0.78f, binding = Binding.Key(KeyCodes.Q)) },
        FreeLookControl.KIND to { id -> FreeLookControl(id, 0.5f, 0.1f, 0.95f, 0.9f, binding = Binding.Key(KeyCodes.ALT_LEFT)) },
    )

    val KINDS: List<String> = BUILDERS.keys.toList()

    fun build(profile: Profile, kind: String): Control? =
        BUILDERS[kind]?.invoke(ControlIds.buildNext(profile, kind))
}
