# NicoTrack for iPhone and Apple Watch

Native SwiftUI apps that estimate your blood nicotine level from logged doses, using the same model as the web app.

## What's here
- `NicoCore/` — Swift package with the blood-level model, product estimates, calibration, backup format and sync merge. It has unit tests and no Apple-only dependencies.
- `App/` — the iPhone app: Today, History, Stats and Settings.
- `Widgets/` — Home Screen and Lock Screen widgets showing the current level, with a "Log again" button on the medium widget, and the Live Activity.
- `Watch/` — the Apple Watch companion app.
- `Shared/` — storage location, Siri/Shortcuts actions and iPhone–Watch sync, used by more than one target.
- `UITests/` — simulator tests that drive the iPhone app.
- `WatchUITests/` — simulator tests that drive the watch app.
- `project.yml` — [XcodeGen](https://github.com/yonaskolb/XcodeGen) spec that produces the Xcode project.

## Features
- Estimated blood nicotine now, with trend, peak today, time to fall below 1 ng/mL and optional cotinine
- Chart of the last 12, 24 or 48 hours with a projection
- Target range: status, time in range, and when you will drop below the floor
- "If taken now" peak prediction before you log
- Sleep forecast: level at bedtime and latest time for another dose
- Quick log, saved products with a catalogue of common ones, and one-tap repeat
- Stats: daily peak, daily absorbed dose, time-of-day pattern and insights
- Calibration against a blood cotinine lab result
- Notifications scheduled ahead of time, so they arrive when the app is closed
- Lock Screen and Dynamic Island countdown (Live Activity) to the time you drop below your floor, or below 1 ng/mL. Turn it on in Settings
- Siri and Shortcuts: "Log my last dose in NicoTrack", "What is my level in NicoTrack"
- Apple Watch app that syncs recent entries, settings and saved products with the iPhone
- CSV import and export of log entries, in the same format as the web app. Settings and saved products stay in the JSON backup
- Backups in the same JSON format as the web app, so data moves in either direction

## Running it
1. Install XcodeGen: `brew install xcodegen`
2. In this folder run `xcodegen`, then open `NicoTrack.xcodeproj`
3. Pick the `NicoTrack` scheme and an iPhone simulator, then Run

To run on your own iPhone and Watch:
1. Replace every `com.example.nicotrack` in `project.yml`, and the App Group in `Shared/SharedStore.swift`, with identifiers from your Apple developer account, then run `xcodegen` again
2. In Xcode, set your team under Signing & Capabilities for the app, widget and watch targets
3. The App Group must be enabled for the app and widget targets; the widget reads the app's data through it

## Tests
```
cd NicoCore && swift test      # model and data tests; also runs on Linux
```
The UI tests run from Xcode (Product > Test) or in CI on a simulator.

## Not included
- iCloud sync between several iPhones or iPads. Use backup and restore to move data.
- Live Activity updates while the app is closed, which need a push server. The countdown keeps running, and the level is shown with the time it was worked out.
