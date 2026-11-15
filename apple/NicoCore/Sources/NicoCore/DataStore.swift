import Foundation

extension AppData {
    /// Entries from the last `days` days (plus anything in the future).
    public func recentLogs(days: Double, now: Date = Date()) -> [LogEntry] {
        let cutoff = now.addingTimeInterval(-days * 24 * 3600)
        return logs.filter { $0.timestamp > cutoff }
    }

    /// Doses that can still affect nicotine or cotinine estimates.
    public func activeDoses(now: Date = Date()) -> [Dose] {
        BloodModel.doses(from: recentLogs(days: 11, now: now))
    }

    public var lastEntry: LogEntry? {
        logs.max { $0.timestamp < $1.timestamp }
    }

    public func logs(onSameDayAs date: Date, calendar: Calendar = .current) -> [LogEntry] {
        logs.filter { calendar.isDate($0.timestamp, inSameDayAs: date) }
            .sorted { $0.timestamp > $1.timestamp }
    }

    public mutating func add(_ entry: LogEntry, now: Date = Date()) {
        var e = entry
        e.modified = now
        logs.append(e)
        normalize()
    }

    public mutating func update(_ entry: LogEntry, now: Date = Date()) {
        var e = entry
        e.modified = now
        if let i = logs.firstIndex(where: { $0.id == e.id }) { logs[i] = e } else { logs.append(e) }
        normalize()
    }

    public mutating func delete(id: String) {
        logs.removeAll { $0.id == id }
        if !deletedIDs.contains(id) { deletedIDs.append(id) }
        normalize()
    }

    /// Log one unit-quantity dose of a product type or saved product.
    @discardableResult
    public mutating func logDose(type: ProductType, preset: Preset? = nil, quantity: Double = 1,
                                 at time: Date = Date()) -> LogEntry {
        let q = quantity > 0 ? quantity : 1
        let kind = preset?.type ?? type
        let perUnit = preset?.mg ?? kind.info.estPerUnit
        let entry = LogEntry(
            type: kind,
            label: preset?.name ?? "",
            quantity: q,
            strength: preset?.strength,
            estimatedMg: (perUnit * q * 10).rounded() / 10,
            durationH: kind.isPatch ? Products.defaultPatchHours : nil,
            cost: (preset?.price).flatMap { $0 > 0 ? ($0 * q * 100).rounded() / 100 : nil },
            timestamp: time
        )
        add(entry, now: time)
        return entry
    }

    /// Log another of the most recent entry. Returns nil when there is nothing to repeat.
    @discardableResult
    public mutating func repeatLast(at time: Date = Date()) -> LogEntry? {
        guard var entry = lastEntry else { return nil }
        entry.id = newEntryID()
        entry.notes = ""
        entry.mood = ""
        entry.timestamp = time
        add(entry, now: time)
        return entry
    }

    /// Keep a stable order so equal data encodes identically on every device.
    public mutating func normalize() {
        logs.sort { ($0.timestamp, $0.id) < ($1.timestamp, $1.id) }
        deletedIDs = Array(Set(deletedIDs)).sorted()
        if deletedIDs.count > 2000 { deletedIDs = Array(deletedIDs.suffix(2000)) }
    }

    /// A copy holding only recent entries, for sending to the watch.
    public func slice(days: Double, now: Date = Date()) -> AppData {
        var copy = self
        copy.logs = recentLogs(days: days, now: now)
        return copy
    }
}

public enum Sync {
    /// Combine two copies of the data. Entries are matched by id (the most recently
    /// edited wins), deletions on either side win, and the most recently changed
    /// settings win. Entries missing from one side are kept, so a partial copy
    /// (such as the watch's recent slice) never removes history.
    public static func merge(_ local: AppData, _ remote: AppData) -> AppData {
        var result = local
        let deleted = Set(local.deletedIDs).union(remote.deletedIDs)
        var byID: [String: LogEntry] = [:]
        for entry in local.logs { byID[entry.id] = entry }
        for entry in remote.logs {
            if let existing = byID[entry.id] {
                let a = existing.modified ?? existing.timestamp
                let b = entry.modified ?? entry.timestamp
                if b > a { byID[entry.id] = entry }
            } else {
                byID[entry.id] = entry
            }
        }
        result.logs = byID.values.filter { !deleted.contains($0.id) }
        result.deletedIDs = Array(deleted)
        if (remote.settingsModified ?? .distantPast) > (local.settingsModified ?? .distantPast) {
            result.settings = remote.settings
            result.settingsModified = remote.settingsModified
        }
        result.normalize()
        return result
    }
}

public enum Persistence {
    public static func encode(_ data: AppData, pretty: Bool = false) throws -> Data {
        let encoder = JSONEncoder()
        encoder.outputFormatting = pretty ? [.prettyPrinted, .sortedKeys] : [.sortedKeys]
        return try encoder.encode(data)
    }

    /// Decode stored data or a backup file, including backups made by the web app.
    public static func decode(_ data: Data) throws -> AppData {
        var decoded = try JSONDecoder().decode(AppData.self, from: data)
        decoded.normalize()
        return decoded
    }

    public static func load(from url: URL) -> AppData {
        guard let raw = try? Data(contentsOf: url), let data = try? decode(raw) else { return AppData() }
        return data
    }

    public static func save(_ data: AppData, to url: URL) throws {
        try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
        try encode(data).write(to: url, options: .atomic)
    }
}
