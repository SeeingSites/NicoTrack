import Foundation

/// Where a level stands against the target range.
public enum RangeStatus: String, Codable, Hashable, Sendable {
    case above, inside, below

    public var label: String {
        switch self {
        case .above: return "Above ceiling"
        case .inside: return "In range"
        case .below: return "Below range"
        }
    }

    public var isWarning: Bool { self != .inside }
}

/// What a widget or Live Activity shows: the level at one moment and what happens next.
public struct LevelGlance: Codable, Hashable, Sendable {
    public var date: Date
    public var level: Double
    public var isRising: Bool
    public var isFalling: Bool
    /// Nil when no target range is set.
    public var status: RangeStatus?
    /// The level the estimate is heading down to, the target floor or 1 ng/mL, and when it gets there.
    public var dropTarget: Double?
    public var dropsAt: Date?
    public var lastDose: String?

    public var trend: Trend { isRising ? .rising : (isFalling ? .falling : .steady) }

    public init(of data: AppData, at date: Date) {
        let doses = data.activeDoses(now: date)
        let profile = data.settings.profile
        let level = BloodModel.nicotineLevel(doses, at: date, profile: profile)
        let soon = BloodModel.nicotineLevel(doses, at: date.addingTimeInterval(300), profile: profile)
        let floor = data.settings.zoneFloor
        self.date = date
        self.level = level
        isRising = soon - level > 0.05
        isFalling = level - soon > 0.05
        if data.settings.hasZone {
            status = level > data.settings.zoneCeiling ? .above : (level < floor ? .below : .inside)
        }
        let target: Double? = floor > 0 && level >= floor ? floor : (level >= 1 ? 1 : nil)
        if let target, let drop = BloodModel.dropsBelow(doses, floor: target, from: date, profile: profile) {
            dropTarget = target
            dropsAt = drop
        }
        lastDose = data.lastEntry?.displayName
    }
}
