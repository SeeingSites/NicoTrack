import Foundation
import NicoCore

/// Where the app, its widgets and its intents keep their data.
enum SharedStore {
    /// Must match the App Group in the entitlements of the app and widget targets.
    static let appGroupID = "group.com.example.nicotrack"

    /// Set by UI tests to keep test data away from real data.
    static var overrideURL: URL?

    static var fileURL: URL {
        if let overrideURL { return overrideURL }
        let fm = FileManager.default
        let base = fm.containerURL(forSecurityApplicationGroupIdentifier: appGroupID)
            ?? fm.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        return base.appendingPathComponent("nicotrack.json")
    }

    static func load() -> AppData {
        Persistence.load(from: fileURL)
    }

    static func save(_ data: AppData) {
        try? Persistence.save(data, to: fileURL)
    }
}

enum Fmt {
    static func level(_ value: Double) -> String {
        String(format: "%.1f", value)
    }

    static func mg(_ value: Double) -> String {
        value == value.rounded() ? String(format: "%.0f", value) : String(format: "%.1f", value)
    }

    static func time(_ date: Date) -> String {
        date.formatted(date: .omitted, time: .shortened)
    }

    /// Clock time, with the weekday when it is not today.
    static func when(_ date: Date, now: Date = Date()) -> String {
        if Calendar.current.isDate(date, inSameDayAs: now) { return time(date) }
        return date.formatted(.dateTime.weekday(.abbreviated)) + " " + time(date)
    }

    static func duration(minutes: Double) -> String {
        let m = Int(minutes.rounded())
        if m < 60 { return "\(m) min" }
        return m % 60 == 0 ? "\(m / 60) h" : "\(m / 60) h \(m % 60) min"
    }
}
