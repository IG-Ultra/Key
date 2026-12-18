package org.lineageos.pckeymapper.core

/** How one kind of control is written to and read from a profile file. */
interface ControlCodec {
    val kind: String
    fun encode(control: Control): Map<String, Any?>
    fun decode(id: String, fields: Map<String, Any?>): Control?
}

private fun Map<String, Any?>.readFloat(name: String, fallback: Float): Float =
    (this[name] as? Number)?.toFloat() ?: fallback

private fun Map<String, Any?>.readKey(name: String): Binding.Digital? =
    Binding.parse(this[name] as? String) as? Binding.Digital

/** Absent, the binding is [fallback]; written as null (or unreadable), there is none. */
private fun <T : Binding> Map<String, Any?>.readOptional(name: String, fallback: T, parse: (String?) -> T?): T? =
    if (containsKey(name)) parse(this[name] as? String) else fallback

private fun Map<String, Any?>.readStick(): Binding.Stick? =
    Binding.parse(this[Binding.Stick.SLOT] as? String) as? Binding.Stick

object TapCodec : ControlCodec {
    override val kind = TapControl.KIND

    override fun encode(control: Control): Map<String, Any?> {
        val tap = control as TapControl
        return mapOf("x" to tap.x, "y" to tap.y, "radius" to tap.radius, "key" to tap.binding?.encode(),
            "repeatMs" to tap.repeatMs,
        )
    }

    override fun decode(id: String, fields: Map<String, Any?>) = TapControl(
        id = id,
        x = Geometry.clampUnit(fields.readFloat("x", 0.5f)),
        y = Geometry.clampUnit(fields.readFloat("y", 0.5f)),
        radius = Geometry.clampRange(
            fields.readFloat("radius", TapControl.DEFAULT_RADIUS), Geometry.MIN_RADIUS, Geometry.MAX_RADIUS,
        ),
        binding = Binding.parse(fields["key"] as? String),
        // A "dragAim" left by an older build is ignored: the aim's finger always follows the mouse now.
        repeatMs = fields.readFloat("repeatMs", 0f).toInt().coerceIn(0, TapControl.MAX_REPEAT_MS),
    )
}

object JoystickCodec : ControlCodec {
    override val kind = JoystickControl.KIND

    override fun encode(control: Control): Map<String, Any?> {
        val stick = control as JoystickControl
        return mapOf(
            "x" to stick.x, "y" to stick.y, "radius" to stick.radius,
            "up" to stick.up?.encode(), "left" to stick.left?.encode(),
            "down" to stick.down?.encode(), "right" to stick.right?.encode(),
            Binding.Stick.SLOT to stick.stick?.encode(),
        )
    }

    override fun decode(id: String, fields: Map<String, Any?>) = JoystickControl(
        id = id,
        x = Geometry.clampUnit(fields.readFloat("x", 0.2f)),
        y = Geometry.clampUnit(fields.readFloat("y", 0.7f)),
        radius = Geometry.clampRange(
            fields.readFloat("radius", JoystickControl.DEFAULT_RADIUS), Geometry.MIN_RADIUS, Geometry.MAX_RADIUS,
        ),
        up = fields.readKey("up"),
        left = fields.readKey("left"),
        down = fields.readKey("down"),
        right = fields.readKey("right"),
        stick = fields.readStick(),
    )
}

object ScrollCodec : ControlCodec {
    override val kind = ScrollControl.KIND

    override fun encode(control: Control): Map<String, Any?> {
        val scroll = control as ScrollControl
        return mapOf(
            "x" to scroll.x, "y" to scroll.y, "step" to scroll.step,
            "horizontal" to scroll.isHorizontal, "reversed" to scroll.isReversed,
            "first" to scroll.first?.encode(), "second" to scroll.second?.encode(), "wheel" to scroll.usesWheel,
        )
    }

    override fun decode(id: String, fields: Map<String, Any?>) = ScrollControl(
        id = id,
        x = Geometry.clampUnit(fields.readFloat("x", 0.5f)),
        y = Geometry.clampUnit(fields.readFloat("y", 0.5f)),
        step = ScrollControl.roundStep(fields.readFloat("step", ScrollControl.DEFAULT_STEP)),
        isHorizontal = fields["horizontal"] as? Boolean ?: false,
        isReversed = fields["reversed"] as? Boolean ?: false,
        first = fields.readKey("first"),
        second = fields.readKey("second"),
        usesWheel = fields["wheel"] as? Boolean ?: true,
    )
}

object SwipeCodec : ControlCodec {
    override val kind = SwipeControl.KIND

    override fun encode(control: Control): Map<String, Any?> {
        val swipe = control as SwipeControl
        return mapOf(
            "x" to swipe.x, "y" to swipe.y, "toX" to swipe.toX, "toY" to swipe.toY,
            "durationMs" to swipe.durationMs, "key" to swipe.binding?.encode(),
        )
    }

    override fun decode(id: String, fields: Map<String, Any?>) = SwipeControl(
        id = id,
        x = Geometry.clampUnit(fields.readFloat("x", 0.5f)),
        y = Geometry.clampUnit(fields.readFloat("y", 0.5f)),
        toX = Geometry.clampUnit(fields.readFloat("toX", 0.5f)),
        toY = Geometry.clampUnit(fields.readFloat("toY", 0.3f)),
        durationMs = fields.readFloat("durationMs", SwipeControl.DEFAULT_DURATION_MS.toFloat()).toInt()
            .coerceIn(SwipeControl.MIN_DURATION_MS, SwipeControl.MAX_DURATION_MS),
        binding = fields.readKey("key"),
    )
}

object PinchCodec : ControlCodec {
    override val kind = PinchControl.KIND

    override fun encode(control: Control): Map<String, Any?> {
        val pinch = control as PinchControl
        return mapOf(
            "x" to pinch.x, "y" to pinch.y, "radius" to pinch.radius, "step" to pinch.step,
            "in" to pinch.zoomIn?.encode(), "out" to pinch.zoomOut?.encode(), "wheel" to pinch.usesWheel,
        )
    }

    override fun decode(id: String, fields: Map<String, Any?>) = PinchControl(
        id = id,
        x = Geometry.clampUnit(fields.readFloat("x", 0.5f)),
        y = Geometry.clampUnit(fields.readFloat("y", 0.5f)),
        radius = Geometry.clampRange(
            fields.readFloat("radius", PinchControl.DEFAULT_RADIUS), Geometry.MIN_RADIUS, Geometry.MAX_RADIUS,
        ),
        step = PinchControl.roundStep(fields.readFloat("step", PinchControl.DEFAULT_STEP)),
        zoomIn = fields.readKey("in"),
        zoomOut = fields.readKey("out"),
        usesWheel = fields["wheel"] as? Boolean ?: false,
    )
}

private fun readSensitivity(fields: Map<String, Any?>, name: String, fallback: Float): Float =
    Geometry.clampRange(fields.readFloat(name, fallback), AimControl.MIN_SENSITIVITY, AimControl.MAX_SENSITIVITY)

object AimCodec : ControlCodec {
    override val kind = AimControl.KIND

    override fun encode(control: Control): Map<String, Any?> {
        val aim = control as AimControl
        return mapOf(
            "left" to aim.left, "top" to aim.top, "right" to aim.right, "bottom" to aim.bottom,
            "sensitivity" to aim.sensitivity, "sensitivityY" to aim.sensitivityY,
            Binding.Stick.SLOT to aim.stick?.encode(),
            "fireX" to aim.fireX, "fireY" to aim.fireY, "fire" to aim.fire?.encode(), "releaseKey" to aim.releaseKey?.encode(),
        )
    }

    override fun decode(id: String, fields: Map<String, Any?>): Control? {
        val left = Geometry.clampUnit(fields.readFloat("left", 0.5f))
        val top = Geometry.clampUnit(fields.readFloat("top", 0.1f))
        val right = Geometry.clampUnit(fields.readFloat("right", 0.95f))
        val bottom = Geometry.clampUnit(fields.readFloat("bottom", 0.9f))
        if (right - left < AimControl.MIN_SIDE || bottom - top < AimControl.MIN_SIDE) return null
        val sensitivity = readSensitivity(fields, "sensitivity", 1f)
        val fireX = (fields["fireX"] as? Number)?.toFloat()
        val fireY = (fields["fireY"] as? Number)?.toFloat()
        val hasFire = fireX != null && fireY != null
        // A profile saved before the axes were split has no sensitivityY: it keeps the one value for both. One saved
        // before the fire point has none (the aim does not fire) and gets the default fire and release keys.
        return AimControl(
            id, left, top, right, bottom, sensitivity, readSensitivity(fields, "sensitivityY", sensitivity), fields.readStick(),
            fireX = if (hasFire) Geometry.clampUnit(fireX!!) else null,
            fireY = if (hasFire) Geometry.clampUnit(fireY!!) else null,
            fire = fields.readOptional("fire", AimControl.DEFAULT_FIRE) { Binding.parse(it)?.takeUnless { b -> b is Binding.Stick } },
            releaseKey = fields.readOptional("releaseKey", AimControl.DEFAULT_RELEASE_KEY) { Binding.parse(it) as? Binding.Key },
        )
    }
}

object SkillCodec : ControlCodec {
    override val kind = SkillControl.KIND

    override fun encode(control: Control): Map<String, Any?> {
        val skill = control as SkillControl
        return mapOf(
            "x" to skill.x, "y" to skill.y, "reach" to skill.reach,
            "centerX" to skill.centerX, "centerY" to skill.centerY, "range" to skill.range,
            "key" to skill.binding?.encode(), "cancelKey" to skill.cancelKey?.encode(),
            "cancelX" to skill.cancelX, "cancelY" to skill.cancelY,
        )
    }

    override fun decode(id: String, fields: Map<String, Any?>): Control {
        val cancelX = (fields["cancelX"] as? Number)?.toFloat()
        val cancelY = (fields["cancelY"] as? Number)?.toFloat()
        val hasCancel = cancelX != null && cancelY != null
        return SkillControl(
            id = id,
            x = Geometry.clampUnit(fields.readFloat("x", 0.8f)),
            y = Geometry.clampUnit(fields.readFloat("y", 0.8f)),
            reach = Geometry.clampRange(
                fields.readFloat("reach", SkillControl.DEFAULT_REACH), Geometry.MIN_RADIUS, Geometry.MAX_RADIUS,
            ),
            centerX = Geometry.clampUnit(fields.readFloat("centerX", 0.5f)),
            centerY = Geometry.clampUnit(fields.readFloat("centerY", 0.5f)),
            range = SkillControl.roundRange(fields.readFloat("range", SkillControl.DEFAULT_RANGE)),
            binding = fields.readKey("key"),
            cancelKey = fields.readKey("cancelKey"),
            cancelX = if (hasCancel) Geometry.clampUnit(cancelX!!) else null,
            cancelY = if (hasCancel) Geometry.clampUnit(cancelY!!) else null,
        )
    }
}

object FreeLookCodec : ControlCodec {
    override val kind = FreeLookControl.KIND

    override fun encode(control: Control): Map<String, Any?> {
        val look = control as FreeLookControl
        return mapOf(
            "left" to look.left, "top" to look.top, "right" to look.right, "bottom" to look.bottom,
            "sensitivity" to look.sensitivity, "sensitivityY" to look.sensitivityY, "key" to look.binding?.encode(),
            Binding.Stick.SLOT to look.stick?.encode(),
        )
    }

    override fun decode(id: String, fields: Map<String, Any?>): Control? {
        val left = Geometry.clampUnit(fields.readFloat("left", 0.5f))
        val top = Geometry.clampUnit(fields.readFloat("top", 0.1f))
        val right = Geometry.clampUnit(fields.readFloat("right", 0.95f))
        val bottom = Geometry.clampUnit(fields.readFloat("bottom", 0.9f))
        if (right - left < AimControl.MIN_SIDE || bottom - top < AimControl.MIN_SIDE) return null
        val sensitivity = readSensitivity(fields, "sensitivity", 1f)
        return FreeLookControl(
            id, left, top, right, bottom, sensitivity, readSensitivity(fields, "sensitivityY", sensitivity),
            fields.readKey("key"), fields.readStick(),
        )
    }
}

/** Profile and settings files. A file that does not parse gives null, never a half profile. */
object ProfileCodec {
    const val VERSION = 1
    private val CODECS: Map<String, ControlCodec> = listOf(TapCodec, JoystickCodec, AimCodec, ScrollCodec, SwipeCodec, PinchCodec, FreeLookCodec, SkillCodec).associateBy { it.kind }

    fun encode(profile: Profile): String = MiniJson.write(
        mapOf(
            "version" to VERSION,
            "package" to profile.packageName,
            "label" to profile.label,
            "enabled" to profile.isEnabled,
            "sensitivity" to profile.sensitivity,
            "aimToggleKey" to profile.aimToggleKey,
            "hideInput" to profile.isInputHidden,
            "mouseTouch" to profile.isMouseTouch,
            "schemeKey" to profile.schemeKey,
        ) + encodeSchemes(profile.schemes),
    )

    /** One unnamed layout is written the way it always was ("controls"), so the file stays what older builds read. */
    private fun encodeSchemes(schemes: List<Scheme>): Map<String, Any?> {
        val only = schemes.singleOrNull()?.takeIf { it.name.isEmpty() }
        if (only != null) return mapOf("controls" to only.controls.map(::encodeControl))
        return mapOf(
            "schemes" to schemes.map { mapOf("name" to it.name, "controls" to it.controls.map(::encodeControl)) },
        )
    }

    /** "schemes" when the file has it; otherwise the old "controls" list is the one and only layout. */
    private fun decodeSchemes(root: Map<*, *>): List<Scheme> {
        val raw = (root["schemes"] as? List<*>)?.mapNotNull { it as? Map<*, *> }?.take(Profile.MAX_SCHEMES)
        if (raw.isNullOrEmpty()) return listOf(Scheme(controls = decodeControls(root["controls"])))
        return raw.map { Scheme(((it["name"] as? String) ?: "").trim().take(Profile.MAX_SCHEME_NAME), decodeControls(it["controls"])) }
    }

    private fun decodeControls(raw: Any?): List<Control> =
        (raw as? List<*>)?.mapNotNull(::decodeControl)?.distinctBy { it.id } ?: emptyList()

    private fun encodeControl(control: Control): Map<String, Any?> {
        val codec = CODECS.getValue(control.kind)
        return linkedMapOf<String, Any?>("kind" to control.kind, "id" to control.id) + codec.encode(control)
    }

    fun decode(text: String): Profile? {
        val root = runCatching { MiniJson.parse(text) }.getOrNull() as? Map<*, *> ?: return null
        val packageName = (root["package"] as? String)?.takeIf(::isPackageName) ?: return null
        return Profile(
            packageName = packageName,
            label = (root["label"] as? String) ?: packageName,
            isEnabled = (root["enabled"] as? Boolean) ?: true,
            sensitivity = Geometry.clampRange(
                (root["sensitivity"] as? Number)?.toFloat() ?: 1f, Profile.MIN_SENSITIVITY, Profile.MAX_SENSITIVITY,
            ),
            aimToggleKey = (root["aimToggleKey"] as? Number)?.toInt() ?: KeyCodes.F1,
            isInputHidden = (root["hideInput"] as? Boolean) ?: false,
            isMouseTouch = (root["mouseTouch"] as? Boolean) ?: false,
            schemes = decodeSchemes(root),
            schemeKey = (root["schemeKey"] as? Number)?.toInt() ?: KeyCodes.NONE,
        )
    }

    private fun decodeControl(raw: Any?): Control? {
        val fields = (raw as? Map<*, *>)?.entries?.associate { it.key.toString() to it.value } ?: return null
        val id = fields["id"] as? String ?: return null
        return CODECS[fields["kind"]]?.decode(id, fields)
    }

    /** Same rule as Android package names, which also keeps a file name safe. */
    fun isPackageName(text: String): Boolean = PACKAGE_NAME.matches(text)

    private val PACKAGE_NAME = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")

    fun encodeSettings(settings: KeymapperSettings): String = MiniJson.write(
        mapOf(
            "version" to VERSION,
            "editorHotkey" to settings.editorHotkey.encode(),
            "pauseHotkey" to settings.pauseHotkey.encode(),
            "hint" to settings.isHintShown,
            "labelOpacity" to settings.labelOpacity,
        ),
    )

    fun decodeSettings(text: String): KeymapperSettings {
        val defaults = KeymapperSettings()
        val root = runCatching { MiniJson.parse(text) }.getOrNull() as? Map<*, *> ?: return defaults
        return KeymapperSettings(
            editorHotkey = Hotkey.parse(root["editorHotkey"] as? String) ?: defaults.editorHotkey,
            pauseHotkey = Hotkey.parse(root["pauseHotkey"] as? String) ?: defaults.pauseHotkey,
            isHintShown = (root["hint"] as? Boolean) ?: defaults.isHintShown,
            // A settings file saved before the labels existed has no value: it gets the default.
            labelOpacity = (root["labelOpacity"] as? Number)?.toInt()
                ?.coerceIn(0, KeymapperSettings.MAX_LABEL_OPACITY) ?: defaults.labelOpacity,
        )
    }
}
