import Foundation

/// A dose as the model sees it.
public struct Dose: Equatable, Sendable {
    public var time: Date
    /// Absorbed nicotine in mg.
    public var mg: Double
    /// Absorption rate constant per minute; nil for constant-release patches.
    public var ka: Double?
    /// Release time in minutes (patches only).
    public var durationMin: Double
}

public struct LevelPoint: Equatable, Sendable {
    public var time: Date
    public var level: Double
}

public struct RangeTime: Equatable, Sendable {
    public var below = 0.0
    public var inRange = 0.0
    public var above = 0.0
}

public enum Trend: String, Sendable {
    case rising, falling, steady
}

public struct LevelSummary: Sendable {
    public var now: Double
    public var trend: Trend
    public var peak: LevelPoint
    /// When the level is expected to be back under 1 ng/mL; nil if it already is.
    public var clearAt: Date?
}

public struct DosingPattern: Sendable {
    public var count: Int
    /// Absorbed mg by hour of day (0-23), summed over the entries given.
    public var byHour: [Double]
    public var medianGapMin: Double?
    public var avgLevelAtDose: Double?
}

public enum CalibrationResult: Equatable, Sendable {
    case factor(Double, modelled: Double)
    case failure(String)
}

/// One-compartment model of plasma nicotine with first-order elimination.
/// Inhaled and oral products are absorbed first-order; patches release at a
/// constant rate. The same maths as `web/core.js`. Population averages only.
public enum BloodModel {
    public static let nicotineVdLPerKg = 2.6
    public static let cotinineFraction = 0.72
    public static let cotinineMWRatio = 176.22 / 162.23
    public static let cotinineVdLPerKg = 0.88
    public static let cotinineHalfLifeMin = 16.0 * 60
    public static let clearThreshold = 1.0

    static let ln2 = log(2.0)

    // MARK: Doses

    public static func doses(from logs: [LogEntry]) -> [Dose] {
        logs.compactMap { entry in
            guard entry.estimatedMg > 0 else { return nil }
            if let half = entry.type.info.absorbHalfMin {
                return Dose(time: entry.timestamp, mg: entry.estimatedMg, ka: ln2 / half, durationMin: 0)
            }
            let hours = (entry.durationH ?? 0) > 0 ? entry.durationH! : Products.defaultPatchHours
            return Dose(time: entry.timestamp, mg: entry.estimatedMg, ka: nil, durationMin: hours * 60)
        }
    }

    /// A hypothetical dose, for "what if" predictions.
    public static func makeDose(type: ProductType, mg: Double, at time: Date, durationH: Double? = nil) -> Dose? {
        doses(from: [LogEntry(type: type, estimatedMg: mg, durationH: durationH, timestamp: time)]).first
    }

    /// Nicotine in the body (mg) at `date` from a single dose.
    public static func amount(of dose: Dose, at date: Date, ke: Double) -> Double {
        let dt = date.timeIntervalSince(dose.time) / 60
        guard dt > 0 else { return 0 }
        guard let ka = dose.ka else {
            let T = dose.durationMin
            let rate = dose.mg / T
            if dt <= T { return rate / ke * (1 - exp(-ke * dt)) }
            return rate / ke * (1 - exp(-ke * T)) * exp(-ke * (dt - T))
        }
        if abs(ka - ke) < 1e-9 { return dose.mg * ka * dt * exp(-ka * dt) }
        return dose.mg * (ka / (ka - ke)) * (exp(-ke * dt) - exp(-ka * dt))
    }

    static func totalAmount(_ doses: [Dose], at date: Date, ke: Double) -> Double {
        // Ignore doses more than 14 half-lives past the end of their input.
        let tail = 14 * ln2 / ke * 60
        var sum = 0.0
        for dose in doses {
            let elapsed = date.timeIntervalSince(dose.time)
            if elapsed <= 0 || elapsed > dose.durationMin * 60 + tail { continue }
            sum += amount(of: dose, at: date, ke: ke)
        }
        return sum
    }

    // MARK: Levels

    /// Estimated plasma nicotine in ng/mL.
    public static func nicotineLevel(_ doses: [Dose], at date: Date, profile: Profile) -> Double {
        totalAmount(doses, at: date, ke: profile.ke) / (nicotineVdLPerKg * profile.weightKg) * 1000 * profile.scale
    }

    public static func series(_ doses: [Dose], from: Date, to: Date, stepMin: Double, profile: Profile) -> [LevelPoint] {
        var out: [LevelPoint] = []
        var t = from
        while t <= to {
            out.append(LevelPoint(time: t, level: nicotineLevel(doses, at: t, profile: profile)))
            t = t.addingTimeInterval(stepMin * 60)
        }
        return out
    }

    /// Estimated plasma cotinine in ng/mL, by integrating formation from nicotine.
    public static func cotinineLevel(_ doses: [Dose], at date: Date, profile: Profile) -> Double {
        guard let earliest = doses.map({ $0.time }).min() else { return 0 }
        let kc = ln2 / cotinineHalfLifeMin
        let step = 5.0
        var t = max(earliest, date.addingTimeInterval(-10 * 24 * 3600))
        guard t < date else { return 0 }
        let decay = exp(-kc * step)
        let gain = (1 - decay) / kc
        var cot = 0.0 // mg of cotinine in the body
        while t < date {
            let h = min(step, date.timeIntervalSince(t) / 60)
            let nic = totalAmount(doses, at: t.addingTimeInterval(h * 30), ke: profile.ke)
            let formation = cotinineFraction * cotinineMWRatio * profile.ke * nic // mg per minute
            if h == step {
                cot = cot * decay + formation * gain
            } else {
                cot = cot * exp(-kc * h) + formation * (1 - exp(-kc * h)) / kc
            }
            t = t.addingTimeInterval(step * 60)
        }
        return cot / (cotinineVdLPerKg * profile.weightKg) * 1000 * profile.scale
    }

    /// Highest level between two times, and when it happens.
    public static func peak(_ doses: [Dose], from: Date, to: Date, profile: Profile, stepMin: Double = 2) -> LevelPoint {
        var best = LevelPoint(time: from, level: 0)
        var t = from
        while t <= to {
            let level = nicotineLevel(doses, at: t, profile: profile)
            if level > best.level { best = LevelPoint(time: t, level: level) }
            t = t.addingTimeInterval(stepMin * 60)
        }
        return best
    }

    /// Headline numbers for the dashboard.
    public static func summarize(_ doses: [Dose], now: Date, dayStart: Date, profile: Profile) -> LevelSummary {
        let current = nicotineLevel(doses, at: now, profile: profile)
        let soon = nicotineLevel(doses, at: now.addingTimeInterval(300), profile: profile)
        var trend = Trend.steady
        if soon - current > 0.05 { trend = .rising } else if current - soon > 0.05 { trend = .falling }

        var best = peak(doses, from: dayStart, to: now, profile: profile)
        if current >= best.level { best = LevelPoint(time: now, level: current) }

        var clearAt: Date?
        var t = now
        let end = now.addingTimeInterval(72 * 3600)
        while t <= end {
            if nicotineLevel(doses, at: t, profile: profile) >= clearThreshold { clearAt = t.addingTimeInterval(300) }
            t = t.addingTimeInterval(300)
        }
        return LevelSummary(now: current, trend: trend, peak: best, clearAt: clearAt)
    }

    // MARK: Target range and planning

    /// Minutes spent below, inside and above a range between two times.
    public static func timeInRange(_ doses: [Dose], from: Date, to: Date, floor: Double, ceiling: Double,
                                   profile: Profile, stepMin: Double = 5) -> RangeTime {
        var out = RangeTime()
        var t = from
        while t < to {
            let level = nicotineLevel(doses, at: t, profile: profile)
            let span = min(stepMin, to.timeIntervalSince(t) / 60)
            if level < floor { out.below += span } else if level > ceiling { out.above += span } else { out.inRange += span }
            t = t.addingTimeInterval(stepMin * 60)
        }
        return out
    }

    /// When the level next falls below `floor`. Returns `now` if already below,
    /// or nil if it stays at or above the floor for the next 48 hours.
    public static func dropsBelow(_ doses: [Dose], floor: Double, from now: Date, profile: Profile) -> Date? {
        var t = now
        let end = now.addingTimeInterval(48 * 3600)
        while t <= end {
            if nicotineLevel(doses, at: t, profile: profile) < floor { return t }
            t = t.addingTimeInterval(120)
        }
        return nil
    }

    /// Latest time at or after `now` that a dose can be taken while the level stays
    /// under `limit` from bedtime through the following two hours. Nil if no time works.
    public static func latestDoseTime(_ doses: [Dose], type: ProductType, mg: Double, now: Date, bedtime: Date,
                                      limit: Double, profile: Profile) -> Date? {
        func peakAfterBed(_ list: [Dose]) -> Double {
            peak(list, from: bedtime, to: bedtime.addingTimeInterval(2 * 3600), profile: profile, stepMin: 10).level
        }
        guard bedtime > now, peakAfterBed(doses) < limit else { return nil }
        var t = bedtime
        while t >= now {
            if let extra = makeDose(type: type, mg: mg, at: t), peakAfterBed(doses + [extra]) < limit { return t }
            t = t.addingTimeInterval(-300)
        }
        return nil
    }

    /// Peak estimated level for each day starting at the given times.
    public static func dailyPeaks(_ doses: [Dose], dayStarts: [Date], profile: Profile) -> [Double] {
        dayStarts.map { start in
            let end = start.addingTimeInterval(24 * 3600)
            let relevant = doses.filter { $0.time < end && $0.time > start.addingTimeInterval(-72 * 3600) }
            return relevant.isEmpty ? 0 : peak(relevant, from: start, to: end, profile: profile, stepMin: 10).level
        }
    }

    // MARK: Calibration and patterns

    /// Personal calibration from a blood (serum/plasma) cotinine test: the ratio of the
    /// measured value to what the uncalibrated model predicts for that moment.
    public static func calibration(_ doses: [Dose], testTime: Date, measuredNgMl: Double, profile: Profile) -> CalibrationResult {
        guard measuredNgMl > 0 else { return .failure("Enter the measured cotinine value") }
        var base = profile
        base.scale = 1
        let modelled = cotinineLevel(doses, at: testTime, profile: base)
        guard modelled >= 10 else {
            return .failure("Not enough logged use in the days before that test to calibrate")
        }
        let factor = measuredNgMl / modelled
        guard factor >= 0.25, factor <= 4 else {
            return .failure("That result is too far from the estimate to calibrate — check the value, unit and your logs")
        }
        return .factor((factor * 100).rounded() / 100, modelled: modelled)
    }

    /// Dosing pattern: absorbed mg by hour of day, gap between doses, and the
    /// estimated level at the moment each dose was taken.
    public static func dosingPattern(_ logs: [LogEntry], profile: Profile, calendar: Calendar = .current) -> DosingPattern {
        let valid = logs.filter { $0.estimatedMg > 0 }.sorted { $0.timestamp < $1.timestamp }
        var byHour = [Double](repeating: 0, count: 24)
        let all = doses(from: valid)
        var gaps: [Double] = []
        var levelSum = 0.0
        for (i, entry) in valid.enumerated() {
            byHour[calendar.component(.hour, from: entry.timestamp)] += entry.estimatedMg
            levelSum += nicotineLevel(all, at: entry.timestamp, profile: profile)
            if i > 0 {
                let gap = entry.timestamp.timeIntervalSince(valid[i - 1].timestamp) / 60
                if gap < 12 * 60 { gaps.append(gap) } // ignore overnight breaks
            }
        }
        gaps.sort()
        return DosingPattern(
            count: valid.count,
            byHour: byHour,
            medianGapMin: gaps.isEmpty ? nil : gaps[gaps.count / 2],
            avgLevelAtDose: valid.isEmpty ? nil : levelSum / Double(valid.count)
        )
    }
}
