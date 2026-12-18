# Key Mapper (Android Gradle Project)

Key mapping app for Android using Kotlin, Jetpack Compose (Material 3), and an `AccessibilityService` overlay system. Keyboard keys, mouse movement/buttons, and gamepad inputs are mapped to touch controls over running games.

## Architecture

- `:core` (`core/src/org/lineageos/pckeymapper/core/`) — Pure Kotlin mapping engine, geometry, control definitions (`Tap`, `Joystick`, `Aim`, `Scroll`, `Swipe`, `Pinch`, `FreeLook`, `Skill`), multi-layout `Profile` model, and `MiniJson`/`ProfileCodec` serialization.
- `:app` (`app/src/main/java/org/lineageos/pckeymapper/`) — Jetpack Compose settings UI (`MainActivity`, `KeyMapperScreen`, `HotkeyDialog`), `KeyMapperService`, overlays (`EditorOverlay`, `HintOverlay`, `LabelsOverlay`, `SchemeToast`), and device input/window integration (`TouchInjector`, `GameWindowTracker`, `PointerControl`, `WindowStack`, `MouseTouchRouter`, `ServiceEnabler`).

## Standard Android SDK & Privileged Compatibility

- Compiles directly with standard **Android SDK 36**, **AGP 9.1.1**, **Gradle 9.3.1**, and **JDK 21** without requiring an AOSP/LineageOS build tree.
- `TouchInjector`, `GameWindowTracker`, `PointerControl`, and `WindowStack` use privileged system APIs via reflection when system permissions (`INJECT_EVENTS`, `REAL_GET_TASKS`, `SET_POINTER_SPEED`) are granted, and automatically fall back to public Android `AccessibilityService` APIs (`dispatchGesture`, `AccessibilityWindowInfo`, Accessibility Settings intent) on standard devices.

## Building an APK

### Local / AI Studio
```bash
./gradlew assembleDebug
```
Outputs `app/build/outputs/apk/debug/app-debug.apk`.

### GitHub Actions (Zero Actions Storage Usage)
The workflow at `.github/workflows/build-apk.yml` disables Gradle caching and avoids `actions/upload-artifact` so it never hits the GitHub Actions artifact/cache storage quota. Trigger it manually via **Actions → Build Android APK → Run workflow** (or push a `v*` tag) to build and attach `app-debug.apk` and `app-release.apk` directly to a GitHub Release.
