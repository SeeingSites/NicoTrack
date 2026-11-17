import SwiftUI
import Charts
import NicoCore

struct DayValue: Identifiable {
    let day: Date
    let value: Double
    var id: Date { day }
}

struct HourValue: Identifiable {
    let hour: Int
    let value: Double
    var id: Int { hour }
    var label: String { String(format: "%02d", hour) }
}

struct TypeValue: Identifiable {
    let type: ProductType
    let value: Double
    var id: String { type.rawValue }
}

struct StatsView: View {
    @EnvironmentObject private var model: AppModel

    var body: some View {
        let stats = Stats(data: model.data, now: Date())
        return NavigationStack {
            List {
                Section("Daily peak blood level (30 days)") {
                    Chart {
                        ForEach(stats.peaks) { item in
                            LineMark(x: .value("Day", item.day, unit: .day), y: .value("ng/mL", item.value))
                                .foregroundStyle(.teal)
                        }
                        if let ceiling = model.settings.zoneMax {
                            RuleMark(y: .value("Ceiling", ceiling))
                                .foregroundStyle(.orange)
                                .lineStyle(StrokeStyle(lineWidth: 1, dash: [3, 3]))
                        }
                    }
                    .chartYAxisLabel("ng/mL")
                    .frame(height: 180)
                }
                Section("Daily absorbed nicotine (30 days)") {
                    Chart(stats.totals) { item in
                        BarMark(x: .value("Day", item.day, unit: .day), y: .value("mg", item.value))
                            .foregroundStyle(.teal)
                    }
                    .chartYAxisLabel("mg")
                    .frame(height: 180)
                }
                Section("When you dose (30 days)") {
                    Chart(stats.hours) { item in
                        BarMark(x: .value("Hour", item.label), y: .value("mg/day", item.value))
                            .foregroundStyle(.teal)
                    }
                    .chartXAxis {
                        AxisMarks(values: ["00", "06", "12", "18"])
                    }
                    .chartYAxisLabel("mg per day")
                    .frame(height: 160)
                }
                if !stats.types.isEmpty {
                    Section("By product type (30 days)") {
                        ForEach(stats.types) { item in
                            HStack {
                                Text(item.type.label)
                                Spacer()
                                Text("\(Fmt.mg(item.value)) mg")
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                }
                Section("Insights") {
                    ForEach(stats.insights, id: \.self) { Text($0) }
                }
            }
            .paperScreen()
            .navigationTitle("Stats")
        }
    }
}

/// Numbers behind the Stats screen.
struct Stats {
    var peaks: [DayValue] = []
    var totals: [DayValue] = []
    var hours: [HourValue] = []
    var types: [TypeValue] = []
    var insights: [String] = []

    init(data: AppData, now: Date) {
        let calendar = Calendar.current
        let today = calendar.startOfDay(for: now)
        let dayStarts = (0..<30).reversed().compactMap { calendar.date(byAdding: .day, value: -$0, to: today) }
        guard let first = dayStarts.first else { return }
        let profile = data.settings.profile
        let inRange = data.logs.filter { $0.timestamp >= first }
        let doses = BloodModel.doses(from: data.logs.filter { $0.timestamp > first.addingTimeInterval(-3 * 24 * 3600) })

        let peakValues = BloodModel.dailyPeaks(doses, dayStarts: dayStarts, profile: profile)
        peaks = zip(dayStarts, peakValues).map { DayValue(day: $0, value: $1) }

        var byDay: [Date: Double] = [:]
        var byType: [ProductType: Double] = [:]
        for entry in inRange {
            byDay[calendar.startOfDay(for: entry.timestamp), default: 0] += entry.estimatedMg
            byType[entry.type, default: 0] += entry.estimatedMg
        }
        totals = dayStarts.map { DayValue(day: $0, value: byDay[$0] ?? 0) }
        types = byType.map { TypeValue(type: $0.key, value: $0.value) }.sorted { $0.value > $1.value }

        let pattern = BloodModel.dosingPattern(inRange, profile: profile)
        hours = pattern.byHour.enumerated().map { HourValue(hour: $0.offset, value: $0.element / 30) }

        let activePeaks = peakValues.filter { $0 > 0 }
        if !activePeaks.isEmpty {
            let average = activePeaks.reduce(0, +) / Double(activePeaks.count)
            insights.append("Average daily peak: \(Fmt.level(average)) ng/mL; highest: \(Fmt.level(activePeaks.max() ?? 0)) ng/mL")
        }
        if data.settings.hasZone {
            let time = BloodModel.timeInRange(doses, from: now.addingTimeInterval(-7 * 24 * 3600), to: now,
                                              floor: data.settings.zoneFloor, ceiling: data.settings.zoneCeiling,
                                              profile: profile, stepMin: 10)
            var line = "Time in target range, last 7 days: \(Fmt.duration(minutes: time.inRange / 7)) per day"
            if data.settings.zoneMax != nil { line += "; above ceiling \(Fmt.duration(minutes: time.above / 7)) per day" }
            insights.append(line)
        }
        if let gap = pattern.medianGapMin { insights.append("Typical gap between doses: \(Fmt.duration(minutes: gap))") }
        if let level = pattern.avgLevelAtDose { insights.append("Average level when you dose: \(Fmt.level(level)) ng/mL") }
        let spend = inRange.reduce(0) { $0 + ($1.cost ?? 0) }
        if spend > 0 { insights.append("Spent on logged products, last 30 days: \(String(format: "%.2f", spend))") }
        let total = totals.reduce(0) { $0 + $1.value }
        insights.append("Average ~\(Fmt.level(total / 30)) mg per day over the last 30 days")
        insights.append("Days with any nicotine: \(totals.filter { $0.value > 0 }.count) of 30")
        insights.append("Total entries: \(data.logs.count)")
    }
}
