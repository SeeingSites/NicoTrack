# NicoTrack Watch

Minimal watchOS companion for the NicoTrack nicotine tracker.

## Features
- Estimated blood nicotine (ng/mL), refreshed every minute
- Optional target range: in-range status and when you will drop below the floor
- Quick-log buttons for Cigarette, Vape, Pouch, Gum, Patch, Other
- Today’s estimated absorbed mg total, with delete for each entry
- Optional daily goal progress and streak of days at or under goal
- Body weight setting for the blood estimate (70 kg assumed if empty)
- Local storage on the watch (UserDefaults)

## How to run
Either:
- Install [XcodeGen](https://github.com/yonaskolb/XcodeGen) (`brew install xcodegen`), run `xcodegen` in this folder, and open the generated `NicoTrackWatch.xcodeproj`; or
- Create a new watchOS app project in Xcode and replace the generated Swift files with the ones here.

Then select the Watch App target, choose your Apple Watch or a simulator, and Build & Run.

Change the bundle identifier in `project.yml` (or in Xcode) to one you own before running on a real watch.

## Notes
- Product estimates and the blood model match the web app (`web/core.js`). If you change one, change the other.
- The watch shows the nicotine level and range status only; cotinine, charts, predictions, sleep forecast, history and backups are in the web app.
- No sync with the web/PWA version yet (that would need WatchConnectivity plus an iPhone app, or iCloud).

Requires Xcode 15+ and a free or paid Apple Developer account to run on a real watch.
