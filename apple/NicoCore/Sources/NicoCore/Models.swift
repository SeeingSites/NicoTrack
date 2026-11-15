import Foundation

enum ISODate {
    static func string(from date: Date) -> String {
        let f = ISO8601DateFormatter()
        f.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        return f.string(from: date)
    }

    static func date(from string: String) -> Date? {
        let f = ISO8601DateFormatter()
        f.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        if let d = f.date(from: string) { return d }
        f.formatOptions = [.withInternetDateTime]
        return f.date(from: string)
    }
}

public func newEntryID() -> String {
    UUID().uuidString.replacingOccurrences(of: "-", with: "").lowercased().prefix(16).description
}

/// One logged dose. The JSON shape matches the web app's backup format.
public struct LogEntry: Identifiable, Equatable, Sendable {
    public var id: String
    public var type: ProductType
    public var label: String
    public var quantity: Double
    public var strength: Double?
    /// Estimated absorbed nicotine in mg.
    public var estimatedMg: Double
    /// Patch wear time in hours (patches only).
    public var durationH: Double?
    public var cost: Double?
    public var craving: Int?
    public var mood: String
    public var notes: String
    public var timestamp: Date
    /// Last edit time, used to resolve conflicts when syncing.
    public var modified: Date?

    public init(id: String = newEntryID(), type: ProductType, label: String = "", quantity: Double = 1,
                strength: Double? = nil, estimatedMg: Double, durationH: Double? = nil, cost: Double? = nil,
                craving: Int? = nil, mood: String = "", notes: String = "", timestamp: Date = Date(),
                modified: Date? = nil) {
        self.id = id
        self.type = type
        self.label = label
        self.quantity = quantity
        self.strength = strength
        self.estimatedMg = estimatedMg
        self.durationH = durationH
        self.cost = cost
        self.craving = craving
        self.mood = mood
        self.notes = notes
        self.timestamp = timestamp
        self.modified = modified
    }

    public var displayName: String { label.isEmpty ? type.label : label }
}

extension LogEntry: Codable {
    enum CodingKeys: String, CodingKey {
        case id, type, label, quantity, strength, estimatedMg, durationH, cost, craving, mood, notes, timestamp, modified
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = (try? c.decode(String.self, forKey: .id)) ?? newEntryID()
        type = (try? c.decode(ProductType.self, forKey: .type)) ?? .other
        label = (try? c.decode(String.self, forKey: .label)) ?? ""
        quantity = (try? c.decode(Double.self, forKey: .quantity)) ?? 1
        strength = try? c.decode(Double.self, forKey: .strength)
        estimatedMg = (try? c.decode(Double.self, forKey: .estimatedMg)) ?? 0
        durationH = try? c.decode(Double.self, forKey: .durationH)
        cost = try? c.decode(Double.self, forKey: .cost)
        if let value = try? c.decode(Double.self, forKey: .craving) {
            craving = min(10, max(1, Int(value.rounded())))
        } else {
            craving = nil
        }
        mood = (try? c.decode(String.self, forKey: .mood)) ?? ""
        notes = (try? c.decode(String.self, forKey: .notes)) ?? ""
        let raw = try c.decode(String.self, forKey: .timestamp)
        guard let date = ISODate.date(from: raw) else {
            throw DecodingError.dataCorruptedError(forKey: .timestamp, in: c, debugDescription: "Invalid date")
        }
        timestamp = date
        if let m = try? c.decode(String.self, forKey: .modified) {
            modified = ISODate.date(from: m)
        } else {
            modified = nil
        }
    }

    public func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(id, forKey: .id)
        try c.encode(type, forKey: .type)
        try c.encode(label, forKey: .label)
        try c.encode(quantity, forKey: .quantity)
        try c.encode(strength, forKey: .strength)
        try c.encode(estimatedMg, forKey: .estimatedMg)
        try c.encode(durationH, forKey: .durationH)
        try c.encode(cost, forKey: .cost)
        try c.encode(craving, forKey: .craving)
        try c.encode(mood, forKey: .mood)
        try c.encode(notes, forKey: .notes)
        try c.encode(ISODate.string(from: timestamp), forKey: .timestamp)
        try c.encodeIfPresent(modified.map(ISODate.string(from:)), forKey: .modified)
    }
}

/// A saved product for one-tap logging.
public struct Preset: Codable, Identifiable, Equatable, Sendable {
    public var id: String
    public var name: String
    public var type: ProductType
    public var strength: Double?
    /// Absorbed nicotine per unit, in mg.
    public var mg: Double
    public var price: Double?

    public init(id: String = newEntryID(), name: String, type: ProductType, strength: Double? = nil,
                mg: Double, price: Double? = nil) {
        self.id = id
        self.name = name
        self.type = type
        self.strength = strength
        self.mg = mg
        self.price = price
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = (try? c.decode(String.self, forKey: .id)) ?? newEntryID()
        name = try c.decode(String.self, forKey: .name)
        type = (try? c.decode(ProductType.self, forKey: .type)) ?? .other
        strength = try? c.decode(Double.self, forKey: .strength)
        mg = try c.decode(Double.self, forKey: .mg)
        price = try? c.decode(Double.self, forKey: .price)
    }
}

/// Inputs to the blood-level model.
public struct Profile: Equatable, Sendable {
    public static let defaultWeightKg = 70.0
    public static let defaultHalfLifeH = 2.0

    public var weightKg: Double
    public var halfLifeH: Double
    /// Personal calibration factor from a lab test (1 = population average).
    public var scale: Double

    public init(weightKg: Double? = nil, halfLifeH: Double? = nil, scale: Double? = nil) {
        self.weightKg = (weightKg ?? 0) > 0 ? weightKg! : Profile.defaultWeightKg
        self.halfLifeH = (halfLifeH ?? 0) > 0 ? halfLifeH! : Profile.defaultHalfLifeH
        self.scale = (scale ?? 0) > 0 ? scale! : 1
    }

    /// Elimination rate constant per minute.
    var ke: Double { log(2.0) / (halfLifeH * 60) }
}

/// User settings. Keys match the web app so backups move between the two.
public struct Settings: Equatable, Sendable {
    public var dailyGoal: Double?
    public var trackStreak: Bool = true
    public var weightKg: Double?
    public var weightUnit: String = "kg"
    public var halfLifeH: Double?
    public var showCotinine: Bool = true
    public var zoneMin: Double?
    public var zoneMax: Double?
    /// Usual bedtime as "HH:mm", or empty.
    public var bedtime: String = ""
    public var sleepLimit: Double?
    public var presets: [Preset] = []
    public var chartHours: Int = 12
    public var scale: Double?
    public var alerts: Bool = false

    public init() {}

    public var profile: Profile { Profile(weightKg: weightKg, halfLifeH: halfLifeH, scale: scale) }
    public var hasZone: Bool { (zoneMin ?? 0) > 0 || zoneMax != nil }
    public var zoneFloor: Double { max(0, zoneMin ?? 0) }
    public var zoneCeiling: Double { zoneMax ?? .infinity }

    /// Next occurrence of the configured bedtime after `now`.
    public func nextBedtime(after now: Date, calendar: Calendar = .current) -> Date? {
        let parts = bedtime.split(separator: ":").compactMap { Int($0) }
        guard parts.count == 2, (0..<24).contains(parts[0]), (0..<60).contains(parts[1]) else { return nil }
        var comps = DateComponents()
        comps.hour = parts[0]
        comps.minute = parts[1]
        return calendar.nextDate(after: now, matching: comps, matchingPolicy: .nextTime)
    }
}

extension Settings: Codable {
    enum CodingKeys: String, CodingKey {
        case dailyGoal, trackStreak, weightKg, weightUnit, halfLifeH, showCotinine, zoneMin, zoneMax,
             bedtime, sleepLimit, presets, chartHours, scale, alerts
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        dailyGoal = try? c.decode(Double.self, forKey: .dailyGoal)
        trackStreak = (try? c.decode(Bool.self, forKey: .trackStreak)) ?? true
        weightKg = try? c.decode(Double.self, forKey: .weightKg)
        weightUnit = (try? c.decode(String.self, forKey: .weightUnit)) == "lb" ? "lb" : "kg"
        halfLifeH = try? c.decode(Double.self, forKey: .halfLifeH)
        showCotinine = (try? c.decode(Bool.self, forKey: .showCotinine)) ?? true
        zoneMin = try? c.decode(Double.self, forKey: .zoneMin)
        zoneMax = try? c.decode(Double.self, forKey: .zoneMax)
        bedtime = (try? c.decode(String.self, forKey: .bedtime)) ?? ""
        sleepLimit = try? c.decode(Double.self, forKey: .sleepLimit)
        presets = (try? c.decode([FailableBox<Preset>].self, forKey: .presets))?.compactMap { $0.value } ?? []
        let hours = (try? c.decode(Int.self, forKey: .chartHours)) ?? 12
        chartHours = [12, 24, 48].contains(hours) ? hours : 12
        scale = try? c.decode(Double.self, forKey: .scale)
        alerts = (try? c.decode(Bool.self, forKey: .alerts)) ?? false
    }
}

/// Decodes an element or yields nil, so one bad item does not fail the whole array.
struct FailableBox<T: Decodable>: Decodable {
    let value: T?
    init(from decoder: Decoder) throws {
        value = try? T(from: decoder)
    }
}

/// Everything the app stores: the same shape as the web app's full backup,
/// plus bookkeeping for syncing between devices.
public struct AppData: Equatable, Sendable {
    public var settings: Settings
    public var logs: [LogEntry]
    /// IDs of deleted entries, so deletions propagate when syncing.
    public var deletedIDs: [String]
    public var settingsModified: Date?

    public init(settings: Settings = Settings(), logs: [LogEntry] = [], deletedIDs: [String] = [],
                settingsModified: Date? = nil) {
        self.settings = settings
        self.logs = logs
        self.deletedIDs = deletedIDs
        self.settingsModified = settingsModified
    }
}

extension AppData: Codable {
    enum CodingKeys: String, CodingKey {
        case app, version, exportedAt, settings, logs, deletedIDs, settingsModified
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        guard (try? c.decode(String.self, forKey: .app)) == "nicotrack" else {
            throw DecodingError.dataCorruptedError(forKey: .app, in: c, debugDescription: "Not a NicoTrack file")
        }
        settings = (try? c.decode(Settings.self, forKey: .settings)) ?? Settings()
        logs = try c.decode([FailableBox<LogEntry>].self, forKey: .logs).compactMap { $0.value }
        deletedIDs = (try? c.decode([String].self, forKey: .deletedIDs)) ?? []
        if let m = try? c.decode(String.self, forKey: .settingsModified) {
            settingsModified = ISODate.date(from: m)
        } else {
            settingsModified = nil
        }
    }

    public func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode("nicotrack", forKey: .app)
        try c.encode(1, forKey: .version)
        try c.encode(settings, forKey: .settings)
        try c.encode(logs, forKey: .logs)
        try c.encode(deletedIDs, forKey: .deletedIDs)
        try c.encodeIfPresent(settingsModified.map(ISODate.string(from:)), forKey: .settingsModified)
    }
}
