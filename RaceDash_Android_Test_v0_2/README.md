# Race Dash Android Test v0.2.0

This is an early Android Studio source project for a read-only ELM327 Bluetooth Classic test.

## Included
- Android app branded Race Dash
- Android paired-device listing filtered for common ELM/OBD names
- Bluetooth Classic SPP RFCOMM connection
- Basic ELM327 initialisation
- Generic OBD-II Mode 01 polling: RPM (010C), speed (010D), coolant (0105), intake temperature (010F), MAP (010B), throttle (0111)
- Initial ECU-first speed selection/calibration logic as a standalone module (not yet connected to GPS collector)
- No ECU write/flash/control functions

## Not yet implemented
GPS acquisition and calibration UI, ABS/SSM channels, oil/fuel pressure and dual AFR sensor inputs, alarms, shift LEDs, theme editor/save/import/export, persistent vehicle profiles, logging/export, background service, BLE/Wi-Fi/USB adapters.

## Build
Open this folder in Android Studio (Giraffe or newer), allow Gradle sync, then use Build > Build Bundle(s) / APK(s) > Build APK(s). The output APK is normally under `app/build/outputs/apk/debug/`.

Requires Android SDK Platform 35 and JDK 17. On Android 12+ the app requests BLUETOOTH_CONNECT permission. The ELM327 must already be paired in Android Bluetooth settings.

## Download an APK from GitHub Actions

The `Build Race Dash Android APK` workflow runs when Android project files are pushed to `main` or `master`. You can also start it manually from the repository's **Actions** tab by selecting the workflow and choosing **Run workflow**. When it completes, open that run, scroll to **Artifacts**, and download `RaceDash-debug-apk`. Install `app-debug.apk` on an Android device to test; Android may ask you to allow installation from the app used to open the download. This is a debug build intended for testing, not a Play Store release.

## Important test notes
- This is source code, not a precompiled APK.
- The code has not been compiled or tested against a physical ELM327 in this environment.
- Adapter firmware varies. Some low-cost ELM327 clones may not support every command or may behave unreliably.
- Only the first six generic PIDs listed above are requested. A `--` value means no valid response was decoded.
- This is not a certified speedometer or safety instrument. Use a separate approved speedometer while driving.
- Do not operate the phone while driving. Have a passenger perform tests or test while stationary.
