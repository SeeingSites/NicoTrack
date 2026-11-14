import Foundation

struct LogEntry: Codable, Identifiable {
    var id: UUID = UUID()
    var type: String
    var quantity: Double
    var estimatedMg: Double
    var craving: Int?
    var timestamp: Date = Date()
    var notes: String = ""
    /// Patch wear time in hours (patches only).
    var durationH: Double?
}

/// Product defaults. Keep in sync with PRODUCTS in web/core.js.
struct Product: Identifiable {
    let name: String
    /// Rough absorbed nicotine per unit, in mg.
    let estimatedMg: Double
    /// Absorption half-life in minutes; nil means constant release (patch).
    let absorbHalfMin: Double?
    var id: String { name }
}

let products: [Product] = [
    Product(name: "Cigarette", estimatedMg: 1.2, absorbHalfMin: 2),
    Product(name: "Vape", estimatedMg: 1.0, absorbHalfMin: 2.5),
    Product(name: "Pouch", estimatedMg: 2.0, absorbHalfMin: 12),
    Product(name: "Gum", estimatedMg: 1.2, absorbHalfMin: 10),
    Product(name: "Patch", estimatedMg: 14, absorbHalfMin: nil),
    Product(name: "Other", estimatedMg: 1.0, absorbHalfMin: 5)
]

/// One-compartment model of plasma nicotine. Same maths as web/core.js.
enum BloodModel {
    static let vdLitresPerKg = 2.6
    static let halfLifeMin = 120.0
    static let defaultWeightKg = 70.0
    static let defaultPatchHours = 24.0

    /// Nicotine in the body (mg) at `date` from one entry.
    static func amount(of entry: LogEntry, at date: Date) -> Double {
        let ke = log(2.0) / halfLifeMin
        let dt = date.timeIntervalSince(entry.timestamp) / 60
        guard dt > 0, entry.estimatedMg > 0 else { return 0 }
        let product = products.first { $0.name == entry.type }
        let isPatch = product != nil && product?.absorbHalfMin == nil
        if isPatch {
            let duration = (entry.durationH ?? defaultPatchHours) * 60
            let rate = entry.estimatedMg / duration
            if dt <= duration {
                return rate / ke * (1 - exp(-ke * dt))
            }
            return rate / ke * (1 - exp(-ke * duration)) * exp(-ke * (dt - duration))
        }
        let ka = log(2.0) / (product?.absorbHalfMin ?? 5)
        return entry.estimatedMg * ka / (ka - ke) * (exp(-ke * dt) - exp(-ka * dt))
    }

    /// Estimated plasma nicotine in ng/mL.
    static func level(of logs: [LogEntry], at date: Date, weightKg: Double?) -> Double {
        let weight = (weightKg ?? 0) > 0 ? weightKg! : defaultWeightKg
        // Doses older than two days no longer contribute.
        let cutoff = date.addingTimeInterval(-48 * 3600)
        let total = logs
            .filter { $0.timestamp > cutoff }
            .reduce(0.0) { $0 + amount(of: $1, at: date) }
        return total / (vdLitresPerKg * weight) * 1000
    }

    /// First time at or after `date` when the level is below `threshold`,
    /// or nil if it stays at or above it for the next 48 hours.
    static func dropsBelow(_ threshold: Double, logs: [LogEntry], from date: Date, weightKg: Double?) -> Date? {
        var t = date
        let end = date.addingTimeInterval(48 * 3600)
        while t <= end {
            if level(of: logs, at: t, weightKg: weightKg) < threshold { return t }
            t = t.addingTimeInterval(120)
        }
        return nil
    }
}

class Store: ObservableObject {
    @Published var logs: [LogEntry] = []
    @Published var dailyGoal: Double? {
        didSet { saveSetting(dailyGoal, forKey: goalKey) }
    }
    @Published var weightKg: Double? {
        didSet { saveSetting(weightKg, forKey: weightKey) }
    }

    /// Optional target range in ng/mL.
    @Published var zoneMin: Double? {
        didSet { saveSetting(zoneMin, forKey: zoneMinKey) }
    }
    @Published var zoneMax: Double? {
        didSet { saveSetting(zoneMax, forKey: zoneMaxKey) }
    }

    private let zoneMinKey = "nicotrack_watch_zone_min"
    private let zoneMaxKey = "nicotrack_watch_zone_max"
    private let key = "nicotrack_watch_logs"
    private let goalKey = "nicotrack_watch_goal"
    private let weightKey = "nicotrack_watch_weight"

    init() {
        load()
    }

    func add(_ entry: LogEntry) {
        logs.append(entry)
        saveLogs()
    }

    func delete(_ id: UUID) {
        logs.removeAll { $0.id == id }
        saveLogs()
    }

    var todayLogs: [LogEntry] {
        let cal = Calendar.current
        return logs.filter { cal.isDateInToday($0.timestamp) }
    }

    var todayMg: Double {
        todayLogs.reduce(0) { $0 + $1.estimatedMg }
    }

    func bloodLevel(at date: Date) -> Double {
        BloodModel.level(of: logs, at: date, weightKg: weightKg)
    }

    /// When the level next falls below `threshold` (nil if not within 48 hours).
    func dropsBelow(_ threshold: Double, from date: Date) -> Date? {
        BloodModel.dropsBelow(threshold, logs: logs, from: date, weightKg: weightKg)
    }

    /// Consecutive days at or under the goal, ending today. Days before the
    /// first entry do not count, so a new user starts at zero.
    var streak: Int {
        guard let goal = dailyGoal, let first = logs.map({ $0.timestamp }).min() else { return 0 }
        let cal = Calendar.current
        let firstDay = cal.startOfDay(for: first)
        var day = cal.startOfDay(for: Date())
        var count = 0
        while day >= firstDay {
            let mg = logs
                .filter { cal.isDate($0.timestamp, inSameDayAs: day) }
                .reduce(0) { $0 + $1.estimatedMg }
            if mg > goal { break }
            count += 1
            guard let prev = cal.date(byAdding: .day, value: -1, to: day) else { break }
            day = prev
        }
        return count
    }

    private func saveLogs() {
        if let data = try? JSONEncoder().encode(logs) {
            UserDefaults.standard.set(data, forKey: key)
        }
    }

    private func saveSetting(_ value: Double?, forKey key: String) {
        if let value {
            UserDefaults.standard.set(value, forKey: key)
        } else {
            UserDefaults.standard.removeObject(forKey: key)
        }
    }

    private func load() {
        if let data = UserDefaults.standard.data(forKey: key),
           let decoded = try? JSONDecoder().decode([LogEntry].self, from: data) {
            logs = decoded
        }
        dailyGoal = UserDefaults.standard.object(forKey: goalKey) as? Double
        weightKg = UserDefaults.standard.object(forKey: weightKey) as? Double
        zoneMin = UserDefaults.standard.object(forKey: zoneMinKey) as? Double
        zoneMax = UserDefaults.standard.object(forKey: zoneMaxKey) as? Double
    }
}
