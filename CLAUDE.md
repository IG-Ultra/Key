# PcKeyMapper: notes for agents

- No Android build here (`m`, `lunch`, soong, ninja): never, and never on the build machine. Check with
  `tools/typecheck.sh` (needs a framework jar: `KEYMAPPER_JARS=<dir with framework.jar and
  kotlinx_coroutines.jar>` when `out/` has none). Keep JVMs at -Xmx1.5g or less.
- The owner asked for no tests in this project (overrides the global TDD rule). Keep the pure logic in
  `core/` anyway; `src/` reads the device and draws.
- Names start with an English verb or prefix (`is`, `has`, `on`, `find`, `build`, `apply`), never a
  Portuguese one. Tables and strategy objects over if/else chains: `ControlCodec`s, `Control` subclasses
  (each knows its bounds, move, resize, slots and handler), `HOTKEY_ACTIONS`, `MOUSE_ROUTES`,
  `keyRoutes`, `SHAPES`, `LABEL_LAYOUTS`, `TOUCH_HANDLERS`.
- A new control kind: a `Control` subclass in `core/Control.kt` (with a handler in `Engine.kt`, or in `Gestures.kt` when it moves fingers over time; it then sets `isTimed`), a
  `ControlCodec` in `ProfileCodec.kt`, a builder in `ControlFactory`, and entries in the editor's `SHAPES`
  and `LABEL_LAYOUTS`.
- Input design (README, "Technical decisions"): touches by `InputManager.injectInputEvent`; keys and mouse
  by the accessibility service (`onKeyEvent`, `setMotionEventSources(SOURCE_MOUSE)` only while aiming);
  overlays of type `TYPE_ACCESSIBILITY_OVERLAY`. Do not add a touchable overlay over the game: injected
  touches would hit it.
- `PointerControl` calls `InputManager.setMousePointerVisible` by name. It exists only with the
  frameworks/base commit on branch `keymapper` (local, not pushed).
- UI text: pt-BR in `res/values-pt`, English in `res/values`; what happened and what to do, no em dash, no
  design explanations. The editor draws its own text in views, from the same string files.
- Not run on a device yet (no build was allowed): the accessibility service connection, the injection into
  a real game, the pointer hiding and the editor layout are verified by reading the framework source and
  by `tools/typecheck.sh` only. Test in the VM first (README, steps in the delivery notes).
- Commits: small, one topic, English, no AI attribution lines (no Co-Authored-By, no "Generated with").
