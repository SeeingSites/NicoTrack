# NicoTrack

A simple, private, browser-based nicotine usage tracker with an optional Apple Watch companion.

## Features
- Quick daily logging for cigarettes, vapes, pouches, gum, patches, and other products
- Rough estimated absorbed nicotine (mg) based on public research averages
- Craving intensity, mood, and notes
- Today dashboard with totals and optional daily goal progress
- History with filters and CSV export
- Charts: 30-day trend and product type breakdown
- Streak tracking (days under optional goal)
- All data stored locally in your browser (localStorage) — nothing leaves your device
- Mobile-friendly and installable as a Progressive Web App (Add to Home Screen on iPhone/Android)
- Minimal watchOS starter app for quick logging on Apple Watch

## Web / PWA (primary app)
Open `web/index.html` in any modern browser, or serve the `web/` folder.

On mobile: use “Add to Home Screen” for an app-like experience.

## Apple Watch
See `watchos/` for the SwiftUI starter. Open in Xcode, select the Watch App target, and run on simulator or device.

## Important
Estimated milligrams are approximate only and do not measure actual blood nicotine levels. Individual absorption varies widely. This tool is for personal awareness and tracking, not medical advice.

## Privacy
No accounts, no servers, no tracking. Your data stays on the device where you use the app. Use the CSV export to back up.

## Project structure
- `web/` — full browser app (HTML/CSS/JS + PWA)
- `watchos/` — watchOS Swift starter
