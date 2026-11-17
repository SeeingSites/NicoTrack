# NicoTrack

A simple, private nicotine tracker that estimates how much nicotine is in your blood. It comes as a browser app and as native iPhone, Apple Watch and Android apps that share the same model and backup format.

## Features
- Estimated blood nicotine level (ng/mL) right now, with a curve of the last 12, 24 or 48 hours and a projection
- Peak level today, and when the level is expected to fall below 1 ng/mL
- Target range: set your own floor and ceiling, see the band on the chart, time spent in range, and when you will drop below it
- "If taken now" prediction of the peak a dose would produce, before you log it
- Sleep forecast: estimated level at bedtime and the latest time for another dose that stays under your limit
- Saved products (name, strength, price) for one-tap logging, with a catalogue of common pouches, gum, patches and vapes
- One-tap repeat of your last dose
- Calibration against a blood cotinine lab result, to scale the estimates to your body
- Dosing pattern: when in the day you dose, typical gap between doses, and your level when you redose
- Optional alerts: the web app alerts while the page is open, and an installed Chromium app also schedules the floor drop and the last-dose alert for when the page is closed
- Estimated cotinine, the longer-lived marker that lab tests measure (optional)
- Quick daily logging for cigarettes, vapes, pouches, gum, patches, and other products
- Rough estimated absorbed nicotine (mg) per entry, using labelled strength where it helps
- Craving intensity, mood, and notes; entries can be edited or deleted
- Today dashboard with totals and optional daily goal progress
- History with filters, CSV export and import, and a full JSON backup that includes settings. The iPhone and Android apps import and export that same CSV from Settings
- Light and dark mode, following your device
- Charts: 30-day daily peak level, daily absorbed dose, and product type breakdown
- Printable report (save as PDF from the print dialog)
- Streak tracking (days at or under an optional goal)
- All data stored locally in your browser (localStorage) — nothing leaves your device
- Mobile-friendly, works offline, and installable as a Progressive Web App
- Native iPhone app with widgets, Siri shortcuts and scheduled notifications, plus a synced Apple Watch app (see `apple/`)
- Native Android app with scheduled alerts and a home-screen widget, plus a synced Wear OS watch app (see `android/`)

## Web / PWA (primary app)
Serve the `web/` folder with any static web server, for example:

```
cd web
python3 -m http.server 8000
```

then open http://localhost:8000. Opening `web/index.html` directly also works, but offline support and installation need it to be served over http(s).

On mobile: use “Add to Home Screen” for an app-like experience.

## How the blood estimate works
Each entry is converted to an estimated absorbed dose in mg, then run through a standard one-compartment pharmacokinetic model (`web/core.js`):

- **Absorption** depends on the product: cigarettes and vapes peak within about 10–15 minutes, pouches and gum within about 40 minutes, and patches release steadily over their wear time (24 or 16 hours).
- **Distribution** uses 2.6 L per kg of body weight. Set your weight in Settings; 70 kg is assumed otherwise.
- **Elimination** uses a 2-hour half-life by default, adjustable in Settings.
- **Cotinine** assumes about 72% of nicotine is converted, with a 16-hour half-life.

The contributions of all doses are added together.

## Important
All figures are estimates from population averages. They are not measurements of your blood. Real levels differ several-fold between people and with how a product is used (puff depth, how long a pouch is kept in, and so on). This tool is for personal awareness and tracking, not medical advice.

## Privacy
No accounts, no servers, no tracking. Your data stays on the device where you use the app. Use the full backup to save everything, and restore it on the same or another device. CSV export gives you just the entries for use in a spreadsheet.

## Development
The model and data helpers have unit tests, and a browser smoke test drives the real app in headless Chromium. With Node 20 or later:

```
npm test                 # unit tests, no install needed
npm ci
npx playwright install chromium
npm run test:browser     # browser smoke test
```

GitHub Actions runs both on every push and pull request (`.github/workflows/ci.yml`). A second workflow (`apple.yml`) tests the Swift core, builds the iPhone, widget and watch targets, and runs UI tests on a simulator when files under `apple/` change.

There is no build step. Chart.js is vendored in `web/vendor/` so the app works offline.

## iPhone and Apple Watch
See `apple/README.md` for the native apps and how to open them in Xcode.

## Android
See `android/README.md` for the Android app and how to build it.

## Local model queue

Do the first unchecked task and stop. Do not start the next one. Do not commit, push, or add a dependency. Do not search the repository. Read only the files named in that task. Change its box from `[ ]` to `[x]` only after the command in the task passes.

These are one sitting each. They are not the work: iCloud sync, Live Activities, a Wear OS tile or complication, and sync between phones.

For an Android command, set `JAVA_HOME` to `/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home` and run it from `android/`. The SDK is already installed.

- [x] **Android widget trend.** In `android/app/src/main/kotlin/com/nicotrack/app/LevelWidget.kt`, show Rising, Falling, or Steady under the level. Use the rule in `BloodModel.summarize`: compare the level now with the level five minutes later, and call it rising or falling only when the difference is more than 0.05 ng/mL. Read that function in `android/core/src/main/kotlin/com/nicotrack/core/BloodModel.kt` and no other file. Check with `./gradlew :app:compileDebugKotlin`.
- [x] **Wear trend.** In `LevelSummary` in `android/wear/src/main/kotlin/com/nicotrack/wear/WearActivity.kt`, show the same Rising, Falling, or Steady word under the ng/mL line. Use the same 0.05 rule. Read `BloodModel.summarize` and `LevelSummary` only. Check with `./gradlew :wear:compileDebugKotlin`.
- [x] **Apple Watch trend.** In `LevelSummaryView` in `apple/Watch/WatchApp.swift`, show the same word under the ng/mL line. Use `BloodModel.summarize` in `apple/NicoCore/Sources/NicoCore/BloodModel.swift`. Do not edit NicoCore. Check with `cd apple/NicoCore && swift test`.
- [ ] **Browser smoke covers CSV.** In `tests/browser-smoke.js`, export the log to CSV and import that file back through the controls in `web/app.js` (`exportCSV` and `importCSV`). Assert the imported rows did not duplicate the seeded entries. Read those two functions and the smoke test only. Check with `npm run test:browser`.
- [x] **CSV button labels for tests.** Add accessibility identifier `exportCSV` and `importCSV` on the iPhone Settings buttons in `apple/App/SettingsView.swift`, and test tags of the same names on the Android buttons in `android/app/src/main/kotlin/com/nicotrack/app/SettingsScreen.kt`. In `testSeededScreens` in `apple/UITests/NicoTrackUITests.swift`, after opening Settings, assert both buttons exist. Do not run a simulator. Check with `cd apple/NicoCore && swift test` and `./gradlew :app:compileDebugKotlin`.

## Project structure
- `web/` — full browser app (HTML/CSS/JS + PWA)
  - `core.js` — blood-level model, estimates, streaks, CSV
  - `app.js` — user interface
- `tests/` — unit tests for `core.js` and the browser smoke test
- `apple/` — native iPhone app, widgets and Apple Watch app, with the shared Swift core
- `android/` — native Android app, widget and Wear OS app, with the shared Kotlin core
