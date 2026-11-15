# NicoTrack for Android

A native Android app (Kotlin, Jetpack Compose) that estimates your blood nicotine level from logged doses, using the same model as the web and iPhone apps.

## What's here
- `core/` — plain Kotlin module with the blood-level model, product estimates, calibration, backup format and merge. It has unit tests and no Android dependencies.
- `app/` — the Android app: Today, History, Stats and Settings screens, alerts and a home-screen widget.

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
- Backups in the same JSON format as the web and iPhone apps

## Running it
Open the `android/` folder in Android Studio and run the `app` configuration, or from a terminal with the Android SDK installed:

```
./gradlew :app:installDebug
```

CI also uploads a debug APK (`nicotrack-debug-apk`) on every run of the Android workflow; it can be installed directly on a phone that allows installing from unknown sources.

## Tests
```
./gradlew :core:test                     # model and data tests
./gradlew :app:connectedDebugAndroidTest # UI tests; needs a device or emulator
```
On a machine without the Android SDK, `NICOTRACK_CORE_ONLY=1 ./gradlew :core:test` runs the model tests alone.

## Not included
- Wear OS app.
- Sync between devices. Use backup and restore to move data.
- CSV import and export (the web app has these).
