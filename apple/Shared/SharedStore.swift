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

    /// Up to three decimal places, so a single puff (0.006–0.1 mg) does not display as 0.
    static func mg(_ value: Double) -> String {
        var text = String(format: "%.3f", value)
        while text.last == "0" { text.removeLast() }
        if text.last == "." || text.last == "," { text.removeLast() }
        if text == "-0" || text == "-" || text.isEmpty { return "0" }
        return text
    }

    static func time(_ date: Date) -> String {
        date.formatted(date: .omitted, time: .shortened)
    }

    /// Clock time, with the weekday when it is not today.
    static func when(_ date: Date, now: Date = Date()) -> String {
        if Calendar.current.isDate(date, inSameDayAs: now) { return time(date) }
        return date.formatted(.dateTime.weekday(.abbreviated)) + " " + time(date)
    }

    /// "puffs" at 2, "puff" at exactly 1. The stored unit stays plural.
    static func units(_ unit: String, _ quantity: Double) -> String {
        guard abs(quantity - 1) < 0.000_001, unit.count > 1, unit.hasSuffix("s") else { return unit }
        return String(unit.dropLast())
    }

    /// Short age of a dose: "just now", "12 min ago", "3 h ago", otherwise a clock time.
    static func ago(_ date: Date, now: Date = Date()) -> String {
        let seconds = now.timeIntervalSince(date)
        if seconds < 45 { return "just now" }
        let minutes = Int(seconds / 60)
        if minutes < 60 { return "\(max(1, minutes)) min ago" }
        let hours = minutes / 60
        if hours < 24 { return "\(hours) h ago" }
        return when(date, now: now)
    }

    static func duration(minutes: Double) -> String {
        let m = Int(minutes.rounded())
        if m < 60 { return "\(m) min" }
        return m % 60 == 0 ? "\(m / 60) h" : "\(m / 60) h \(m % 60) min"
    }
}
