# Development and contributing

## Prerequisites

- JDK 17 for Gradle. The app compiles Java/Kotlin bytecode for JVM 11.
- Android SDK platform API 37.2, build tools and platform tools; minimum
  supported Android version is API 31. Configure `ANDROID_HOME` or Android
  Studio's SDK location for your machine.
- The repository's Gradle 9.9.3 wrapper. Android Gradle Plugin 9.5.3 and
  Kotlin 2.5.0 are declared in the build files.
- Node.js 18 or newer for the built-in JavaScript tests; no npm install or
  separate frontend build is required.
- Git. Android Studio or VS Code with Android/Kotlin support is useful.
- For hardware checks, an authorized Pixel 3 or compatible Android 12+
  device, USB debugging/ADB, and the relevant BLE devices. An emulator
  cannot establish physical sensor accuracy or BLE compatibility.

Use your own SDK path; do not assume a particular Windows account or drive.
The wrapper and dependencies may need network access the first time. Once
cached, add `--offline` if appropriate. The app targets API 37 while retaining
API 31 as its minimum supported version. API 37.2 is the Android 17 platform.
On Android 17, grant Local network access when prompted so the dashboard and
local discovery can operate.

## Build and test

From the repository root on Windows PowerShell:

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:assembleDebugAndroidTest
node --test .\app\src\test\js\overlay.test.js .\app\src\test\js\qr.test.js .\app\src\test\js\settings.test.js
```

The Android test APK is compiled, **not run**, by `assembleDebugAndroidTest`.
Run the smallest relevant tests during development; the commands above cover
the current JVM and browser suites. Build the debug APK after code changes.
Linux/macOS users can use `./gradlew`.
To run lint separately:

```powershell
.\gradlew.bat :app:lintDebug
```

## Android Auto

The optional projected car screen uses the phone's companion connection; it
does not host levelling or expose dashboard controls. Set up the devices when
safe: enable sharing on the host, select companion mode on the phone, grant
Nearby devices permission and select the trusted host in Settings. Selection is
retained only in memory and must be repeated after the app process ends.
Returning to the screen reconnects unless the user explicitly disconnected.
The screen is intended to remain visible while scouting slowly; this has not
been verified in a vehicle. Never change the Pixel's settings or install on
either phone without approval.

For development, follow Google's [Desktop Head Unit instructions](https://developer.android.com/training/cars/testing/dhu)
and verify setup, image colours and quadrant direction, update timing,
stale/disconnected readings, and closing and reopening both the phone and car
screens. Compare the image with the phone's levelling view. Check the text-only
fallback on Car API levels below 4. Follow the device-safety rules
below; avoid replacing existing ADB forwards. For real vehicles, Google
requires a trusted installation source such as Play Internal App Sharing or
an internal test track. Android Auto's unknown-sources option does not apply
to Car App Library apps. See [Android Auto testing](https://developer.android.com/training/cars/testing).
The IoT category is provisional and Play eligibility is not established.
Neither DHU nor a vehicle head unit has yet been validated.

## GitHub Releases

The [release workflow](.github/workflows/release.yml) builds, tests, signs and
verifies a release APK, then publishes it with a SHA-256 checksum when a
`vMAJOR.MINOR.PATCH` tag is pushed. The tag must match `versionName` in
`app/build.gradle.kts`; increment `versionCode` for every subsequent release.
No release is created until the repository and signing secrets are configured.

Create a dedicated release keystore **outside the repository**, for example
with the JDK's interactive `keytool`:

```powershell
keytool -genkeypair -v -keystore <private-path>\camperhub-release.jks -alias camperhub -keyalg RSA -keysize 3072 -validity 10000
```

Replace `<private-path>` with a secure directory. Record the alias and
passwords securely and back up the keystore: future updates need the same
signing identity. Do not commit the keystore or passwords. Under the GitHub
repository's **Settings > Secrets and variables > Actions**, add:

| Secret | Value |
| --- | --- |
| `SIGNING_KEYSTORE_BASE64` | Base64-encoded keystore file |
| `SIGNING_STORE_PASSWORD` | Keystore password |
| `SIGNING_KEY_ALIAS` | Signing key alias, e.g. `camperhub` |
| `SIGNING_KEY_PASSWORD` | Signing key password |

For example, use the following locally to copy the encoded file to the
clipboard, then paste it into the secret field and clear the clipboard:

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes('<private-path>\camperhub-release.jks')) | Set-Clipboard
```

Once the changes are committed and pushed to the GitHub repository, push a
matching tag, for example `v1.1.1`. The workflow runs on GitHub-hosted
infrastructure; its result and release should be checked in Actions and
Releases. The debug installation on the Pixel uses a different signing key:
Android will normally reject a release-signed APK as an in-place update.
Do not uninstall or clear its data without an approved preservation plan.

## Device safety and access

The connected Pixel may be an in-use appliance. Ask before installing,
restarting, running device tests, changing settings, or interacting with
other apps. Preserve existing calibration and selected devices; never clear
app data or uninstall as a workaround. With approval, an in-place update is:

```powershell
adb devices
adb -s <device-serial> install -r .\app\build\outputs\apk\debug\app-debug.apk
adb -s <device-serial> shell am start -n com.camperhub.app/.MainActivity
```

If signing or installation fails, report it rather than uninstalling the app.
Gradle's `connectedAndroidTest` can uninstall the target app and erase its
data. Use a disposable device/emulator or obtain explicit approval and an
appropriate preservation plan before running it. Compiling its APK does not
perform a device test.

For USB browser access, inspect existing forwards first and avoid replacing
someone else's mapping:

```powershell
adb forward --list
adb -s <device-serial> forward --no-rebind tcp:8080 tcp:8080
```

Then open `http://127.0.0.1:8080/`; choose another unused host port if
necessary. Remove only a forward you created and no longer need. The Pixel's
Settings page provides the Wi-Fi address and QR alternative. A forwarded USB
address is not a Wi-Fi address for other devices.

Useful read-only checks include `adb logcat` for `LevellingEngine`,
`SolarModule`, `PropaneModule` and `LocalDiscovery`, and `GET /health` or
`GET /api/status`. Never expose the unauthenticated service to the Internet.

## Contribution practices

1. Read [AGENTS.md](AGENTS.md) for a short orientation, then the relevant
   specification and [architecture/status](ARCHITECTURE.md) sections. Inspect
   the code and tests before changing behavior. Treat requirements, current
   implementation, and hardware verification as distinct.
2. Keep changes focused, preserve existing calibration and user settings,
   and update affected documentation. Do not silently turn missing sensor
   values into zero. Report permission, device, decoding and connection
   failures explicitly.
3. Implement a telemetry source as a typed `TelemetryModule` with a stable,
   unique shared `TelemetryKey`; register before the hub starts. Manage
   resources in lifecycle methods, expose immutable state and unavailable/
   stale conditions, and avoid assuming a snapshot is atomic across modules.
   The existing modules and tests are the reference.
4. Keep BLE lifecycle and settings actions consistent with the existing main
   thread/handler pattern. Never hardcode hardware addresses or disable
   Bluetooth globally. Preserve the solar integration's read-only behavior.
5. Add focused tests for changed behavior, including failure and freshness
   cases. Test actual device/UI behavior only with appropriate permission and
   state preservation. Record what was tested and what remains unverified;
   simulated data is not hardware evidence.
6. Keep the spec for agreed product intent, architecture/status for current
   facts, and this guide for workflows. Update the short AI orientation only
   when its summary or links change; avoid duplicating detailed requirements.

When uncertain about a product decision, physical installation, safety, or a
potentially destructive action, ask the owner rather than guess.
