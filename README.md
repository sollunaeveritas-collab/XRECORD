# XRecorder 3.0 — Android source project

XRecorder monitors visual changes locally using Android MediaProjection, provides a configurable central marker, and displays a movable floating PLAY/PAUSE + close panel.

## What changed in 3.0

- App branding changed to **XRecorder**; Android version is **3.0.0**.
- Monitoring sensitivity defaults to **5**.
- Central marker defaults to **4 dp**.
- The color sensor is limited to one trigger per PLAY session by default. Set the limit to 0 for unlimited triggers, or choose 1–100 in the app.
- Color tolerance and sensor enablement are configurable.
- Tap coordinates are saved both in pixels and as normalized display ratios, then recalculated for the current capture resolution.
- The point picker writes the same normalized calibration to prevent coordinate drift across device resolutions.
- The floating panel contains one larger PLAY/PAUSE button and a separate close button.
- Floating panel button size (44–84 dp) and opacity (20–100%) are configurable.
- App settings are stored in Android SharedPreferences and restored when the app opens.
- Android 13+ notification permission is requested before capture starts; the foreground notification uses a fresh channel for the 3.0 release.
- The frame loop reuses pixel buffers to avoid allocating a new list/array on every sample.
- Sampling callbacks are removed while paused instead of polling in the background; the screen reader buffer count is reduced to lower memory use.
- SharedPreferences are cached by the capture service to reduce repeated lookups.

## Permissions

1. **Display over other apps** — for the floating panel and central marker.
2. **Screen capture** — Android asks for approval for each MediaProjection session.
3. **Accessibility service** — needed for the configured coordinate gesture. Android does not allow an app to silently re-enable this service after a user or system disables it. XRecorder re-checks its state when the app returns to the foreground and provides a shortcut to Android settings.
4. **Notifications** — Android 13 and later require runtime permission for notifications to appear in the notification drawer. If permission is denied, Android may still show the foreground-service entry in system task controls but hide the normal notification.

Accessibility gestures are powerful. Use them only in apps you own or are authorized to test. Android or the target app can reject/intercept gestures; a dispatched gesture is not proof that the target app acted on it.

## Settings

- Sensitivity: 1–60, default 5.
- Color sensor: on/off, trigger limit 0–100 (0 = unlimited; default 1), tolerance 1–60.
- Tap point: physical screen pixels; the app displays the current resolution and offers a point picker.
- Tap delay: 0–2000 ms.
- Central marker: size 2–20 dp, opacity 10–100%, X/Y offset −500…500 dp.
- Three independently movable floating buttons: center aim toggle, change-detection mode toggle, and stop.
- Each floating button stores its own screen position and restores it after service restarts.
- Floating controls: button size 44–84 dp, opacity 0–100% (0% makes them invisible but still touchable).

All committed settings are persisted locally. They remain on the device across app restarts and normal app updates; uninstalling the app or clearing its storage removes them.

## Build

Requirements: Node.js 20 and Java 17.

```bash
npm install
npm run typecheck
npx expo prebuild --platform android --no-install
cd android
./gradlew assembleRelease
```

GitHub Actions runs the TypeScript check and builds the release APK for pushes to `main` and `xrecorder-v3`. The output is uploaded as `XRecorder-3.0.0-release-apk`.

## Verification status

This is a source update. The APK must still pass the Android CI build and be tested on a real device. In particular, verify notification visibility, coordinate alignment, permission persistence, and one-trigger-per-PLAY behavior on the target Android version.

## App icon

The repository currently has no supplied app icon asset. The icon supplied in the earlier chat is not present in the accessible repository files, so the exact image still needs to be added to the project before the branded launcher icon can be finalized.
