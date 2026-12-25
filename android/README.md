# NicoTrack for Android

A native Android app (Kotlin, Jetpack Compose) that estimates your blood nicotine level from logged doses, using the same model as the web and iPhone apps.

## What's here
- `core/` — plain Kotlin module with the blood-level model, product estimates, calibration, backup format and merge. It has unit tests and no Android dependencies.
- `app/` — the Android app: Today, History, Stats and Settings screens, alerts and a home-screen widget.
- `wear/` — the Wear OS watch app: level, range status, quick log and today's entries.
- `shared/` — phone–watch sync code compiled into both apps.

## Features
- Estimated blood nicotine now, with trend, peak today, time to fall below 1 ng/mL and optional cotinine
- Chart of the last 12, 24 or 48 hours with a projection
- Target range: status, time in range, and when you will drop below the floor
- "If taken now" peak prediction before you log
- Sleep forecast: level at bedtime and latest time for another dose
- Quick log, saved products with a catalogue of common ones, and one-tap repeat
- Stats: daily peak, daily absorbed dose, time-of-day pattern and insights
- Calibration against a blood cotinine lab result
- Alerts scheduled ahead of time, so they arrive when the app is closed
- Home-screen widget with the current level and a "Log again" button
- Wear OS tile with the level, what happens next and a "Log again" button, and a watch-face complication with the level
- Wear OS app that syncs recent entries, settings and saved products with the phone
- CSV import and export of log entries, in the same format as the web app. Settings and saved products stay in the JSON backup
- Backups in the same JSON format as the web and iPhone apps

## Running it
Open the `android/` folder in Android Studio and run the `app` configuration, or from a terminal with the Android SDK installed:

```
./gradlew :app:installDebug
```

CI also uploads a debug APK (`nicotrack-debug-apk`) on every run of the Android workflow; it can be installed directly on a phone that allows installing from unknown sources.

Releases are automatic: raising `versionName` (and `versionCode`) in `app` and `wear` and merging to main makes the Release workflow publish GitHub release `v<versionName>` with the phone and watch APKs. They are signed with the release key when the `ANDROID_KEYSTORE_B64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` and `ANDROID_KEY_PASSWORD` secrets are set, and are debug-signed builds (`*-debug.apk`) until then.

## Tests
```
./gradlew :core:test                     # model and data tests
./gradlew :app:connectedDebugAndroidTest # UI tests; needs a device or emulator
./gradlew :wear:connectedDebugAndroidTest # watch UI tests; needs a Wear OS device or emulator
```
On a machine without the Android SDK, `NICOTRACK_CORE_ONLY=1 ./gradlew :core:test` runs the model tests alone.

## Watch app
Install the `wear` module on a Wear OS 3+ watch (`./gradlew :wear:installDebug` with the watch connected over ADB). It works on its own; when the phone app is installed too, the two exchange data through the Wear OS Data Layer. For that they must share the same application ID and signing key, which debug builds from one machine do.

## Not included
- Sync between phones. Use backup and restore to move data.
