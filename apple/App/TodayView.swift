import SwiftUI
import Charts
import NicoCore

struct TodayView: View {
    @EnvironmentObject private var model: AppModel
    @State private var showingQuickLog = false
    @State private var showingForm = false
    @State private var editing: LogEntry?

    var body: some View {
        NavigationStack {
            TimelineView(.periodic(from: .now, by: 60)) { context in
                content(now: context.date)
            }
            .navigationTitle("NicoTrack")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        showingForm = true
                    } label: {
                        Label("Detailed log", systemImage: "square.and.pencil")
                    }
                }
            }
            .sheet(isPresented: $showingQuickLog) { QuickLogSheet() }
            .sheet(isPresented: $showingForm) { EntryFormView(existing: nil) }
            .sheet(item: $editing) { entry in EntryFormView(existing: entry) }
        }
    }

    private func content(now: Date) -> some View {
        let doses = model.data.activeDoses(now: now)
        let profile = model.profile
        let summary = BloodModel.summarize(doses, now: now, dayStart: Calendar.current.startOfDay(for: now), profile: profile)
        let today = model.data.logs(onSameDayAs: now)
        let totalMg = today.reduce(0) { $0 + $1.estimatedMg }

        return List {
            Section {
                LevelHeader(summary: summary, now: now,
                            cotinine: model.settings.showCotinine ? BloodModel.cotinineLevel(doses, at: now, profile: profile) : nil,
                            last: model.data.lastEntry)
                if model.settings.hasZone {
                    RangeLines(doses: doses, now: now, level: summary.now)
                }
                Picker("Chart range", selection: model.binding(\.chartHours)) {
                    Text("12 h").tag(12)
                    Text("24 h").tag(24)
                    Text("48 h").tag(48)
                }
                .pickerStyle(.segmented)
                LevelChart(doses: doses, now: now, hours: model.settings.chartHours, profile: profile,
                           floor: model.settings.zoneFloor > 0 ? model.settings.zoneFloor : nil,
                           ceiling: model.settings.zoneMax)
                    .frame(height: 200)
                if let forecast = model.data.sleepForecast(now: now) {
                    SleepLines(forecast: forecast, now: now)
                }
                Text(footnote)
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            } header: {
                Text("Estimated blood nicotine")
            }

            Section {
                Button {
                    showingQuickLog = true
                } label: {
                    Label("Quick Log", systemImage: "plus.circle.fill")
                        .font(.headline)
                }
                .accessibilityIdentifier("quickLogButton")
                if let last = model.data.lastEntry {
                    Button {
                        model.mutate { $0.repeatLast() }
                    } label: {
                        Label("\(last.displayName) × \(Fmt.mg(last.quantity)) again", systemImage: "arrow.clockwise")
                    }
                    .accessibilityIdentifier("repeatLastButton")
                }
            }

            Section {
                if today.isEmpty {
                    Text("No entries yet today.")
                        .foregroundStyle(.secondary)
                }
                ForEach(today) { entry in
                    Button {
                        editing = entry
                    } label: {
                        EntryRow(entry: entry, showDate: false)
                    }
                    .buttonStyle(.plain)
                }
                .onDelete { offsets in
                    let ids = offsets.map { today[$0].id }
                    model.mutate { data in ids.forEach { data.delete(id: $0) } }
                }
            } header: {
                Text("Today · \(today.count) \(today.count == 1 ? "entry" : "entries") · ~\(Fmt.mg(totalMg)) mg absorbed")
            } footer: {
                if let goal = model.settings.dailyGoal, goal > 0 {
                    Text(totalMg > goal ? "Over your daily cap of \(Fmt.mg(goal)) mg" : "Daily cap: \(Fmt.mg(goal)) mg")
                }
            }
        }
        .paperScreen()
    }

    private var footnote: String {
        var parts: [String] = []
        if let scale = model.settings.scale { parts.append("Calibrated to your lab test (×\(String(format: "%.2f", scale))).") }
        parts.append(model.settings.weightKg == nil
            ? "Estimate assumes 70 kg body weight. Set your weight in Settings for a closer figure."
            : "Estimate from your logged doses — not a measurement.")
        return parts.joined(separator: " ")
    }
}

struct LevelHeader: View {
    let summary: LevelSummary
    let now: Date
    let cotinine: Double?
    var last: LogEntry? = nil

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .firstTextBaseline) {
                Text(Fmt.level(summary.now))
                    .font(.system(size: 52, weight: .bold, design: .rounded))
                    .foregroundStyle(.teal)
                    .accessibilityIdentifier("levelValue")
                Text("ng/mL")
                    .foregroundStyle(.secondary)
                Spacer()
                if summary.now >= 0.05 || summary.trend != .steady {
                    Label(summary.trend.rawValue, systemImage: trendIcon)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
            }
            HStack {
                stat("Peak today", summary.peak.level >= 0.05
                     ? "\(Fmt.level(summary.peak.level)) at \(Fmt.time(summary.peak.time))" : "—")
                Spacer()
                stat("Below 1 ng/mL", summary.clearAt.map { "~" + Fmt.when($0, now: now) } ?? "now")
                if let cotinine {
                    Spacer()
                    stat("Est. cotinine", "\(Int(cotinine.rounded())) ng/mL")
                }
            }
            if let last {
                Text("Last dose \(Fmt.ago(last.timestamp, now: now)) · \(last.displayName)")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            } else {
                Text("No doses logged yet.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
        }
    }

    private var trendIcon: String {
        switch summary.trend {
        case .rising: return "arrow.up.right"
        case .falling: return "arrow.down.right"
        case .steady: return "arrow.right"
        }
    }

    private func stat(_ title: String, _ value: String) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title.uppercased())
                .font(.caption2)
                .foregroundStyle(.secondary)
            Text(value)
                .font(.subheadline.weight(.semibold))
        }
    }
}

struct RangeLines: View {
    @EnvironmentObject private var model: AppModel
    let doses: [Dose]
    let now: Date
    let level: Double

    var body: some View {
        let floor = model.settings.zoneFloor
        let ceiling = model.settings.zoneCeiling
        let rangeText = ceiling.isFinite ? "\(Fmt.mg(floor))–\(Fmt.mg(ceiling)) ng/mL" : "\(Fmt.mg(floor))+ ng/mL"
        let dayStart = Calendar.current.startOfDay(for: now)
        let time = BloodModel.timeInRange(doses, from: dayStart, to: now, floor: floor, ceiling: ceiling, profile: model.profile)
        let elapsed = max(1, now.timeIntervalSince(dayStart) / 60)

        return VStack(alignment: .leading, spacing: 4) {
            if level > ceiling {
                Text("Above your ceiling (\(rangeText)) — hold off")
                    .foregroundStyle(.red)
                    .fontWeight(.semibold)
            } else if level < floor {
                Text("Below your target range (\(rangeText))")
                    .foregroundStyle(.orange)
                    .fontWeight(.semibold)
            } else {
                Text("In your target range (\(rangeText))")
                    .foregroundStyle(.teal)
                    .fontWeight(.semibold)
            }
            Text("In range today: \(Fmt.duration(minutes: time.inRange)) (\(Int((time.inRange / elapsed * 100).rounded()))% of the day so far)"
                 + (time.above >= 1 ? ", above for \(Fmt.duration(minutes: time.above))" : ""))
            if floor > 0, level >= floor {
                if let drop = BloodModel.dropsBelow(doses, floor: floor, from: now, profile: model.profile) {
                    Text("Drops below \(Fmt.mg(floor)) ng/mL around \(Fmt.when(drop, now: now))")
                } else {
                    Text("Stays above \(Fmt.mg(floor)) ng/mL for the next 48 hours")
                }
            }
        }
        .font(.subheadline)
        .accessibilityIdentifier("rangeLines")
    }
}

struct SleepLines: View {
    let forecast: SleepForecast
    let now: Date

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(bedtimeText)
                .foregroundStyle(forecast.limit == nil ? Color.primary : (forecast.underLimit ? Color.teal : Color.red))
                .fontWeight(forecast.limit == nil ? .regular : .semibold)
            if forecast.limit != nil, forecast.underLimit {
                let name = "\(forecast.doseName) (~\(Fmt.mg(forecast.doseMg)) mg)"
                if let latest = forecast.latestDose {
                    Text("Latest time for another \(name): \(Fmt.when(latest, now: now))")
                } else {
                    Text("Another \(name) now would leave you above the limit at bedtime")
                        .foregroundStyle(.orange)
                }
            }
        }
        .font(.subheadline)
    }

    private var bedtimeText: String {
        var text = "At bedtime (\(Fmt.when(forecast.bedtime, now: now))): ~\(Fmt.level(forecast.levelAtBedtime)) ng/mL"
        if let limit = forecast.limit {
            text += forecast.underLimit ? " — under your \(Fmt.mg(limit)) ng/mL limit" : " — above your \(Fmt.mg(limit)) ng/mL limit"
        }
        return text
    }
}

struct LevelChart: View {
    let doses: [Dose]
    let now: Date
    let hours: Int
    let profile: Profile
    let floor: Double?
    let ceiling: Double?

    var body: some View {
        let future = hours == 12 ? 6.0 : (hours == 24 ? 8.0 : 12.0)
        let step = hours > 12 ? 10.0 : 5.0
        let past = BloodModel.series(doses, from: now.addingTimeInterval(-Double(hours) * 3600), to: now, stepMin: step, profile: profile)
        let projected = BloodModel.series(doses, from: now, to: now.addingTimeInterval(future * 3600), stepMin: step, profile: profile)

        return Chart {
            ForEach(past, id: \.time) { point in
                LineMark(x: .value("Time", point.time), y: .value("ng/mL", point.level), series: .value("Series", "Estimated"))
                    .foregroundStyle(.teal)
            }
            ForEach(projected, id: \.time) { point in
                LineMark(x: .value("Time", point.time), y: .value("ng/mL", point.level), series: .value("Series", "Projected"))
                    .foregroundStyle(.teal)
                    .lineStyle(StrokeStyle(lineWidth: 2, dash: [5, 4]))
            }
            RuleMark(x: .value("Now", now))
                .foregroundStyle(.secondary)
                .lineStyle(StrokeStyle(lineWidth: 1, dash: [2, 3]))
            if let floor {
                RuleMark(y: .value("Floor", floor))
                    .foregroundStyle(.orange)
                    .lineStyle(StrokeStyle(lineWidth: 1, dash: [3, 3]))
            }
            if let ceiling {
                RuleMark(y: .value("Ceiling", ceiling))
                    .foregroundStyle(.orange)
                    .lineStyle(StrokeStyle(lineWidth: 1, dash: [3, 3]))
            }
        }
        .chartYAxisLabel("ng/mL")
        .chartYScale(domain: .automatic(includesZero: true))
    }
}

struct EntryRow: View {
    let entry: LogEntry
    let showDate: Bool

    var body: some View {
        HStack(alignment: .center, spacing: 10) {
            ProductMark(type: entry.type)
            VStack(alignment: .leading, spacing: 2) {
                Text("\(entry.displayName) × \(Fmt.mg(entry.quantity))")
                    .font(.body.weight(.semibold))
                Text(detail)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                if !entry.notes.isEmpty {
                    Text(entry.notes)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
            Spacer()
            Text("~\(Fmt.mg(entry.estimatedMg)) mg")
                .foregroundStyle(.teal)
        }
        .contentShape(Rectangle())
    }

    private var detail: String {
        var parts: [String] = []
        parts.append(showDate ? entry.timestamp.formatted(date: .abbreviated, time: .shortened) : Fmt.time(entry.timestamp))
        if !entry.label.isEmpty { parts.append(entry.type.label) }
        if entry.type.isPatch { parts.append("\(Fmt.mg(entry.durationH ?? Products.defaultPatchHours)) h wear") }
        if let craving = entry.craving { parts.append("craving \(craving)/10") }
        if !entry.mood.isEmpty { parts.append(entry.mood) }
        return parts.joined(separator: " · ")
    }
}

/// Warm paper behind the lists, matching the patch-box surface. Dark mode stays on the system background.
private struct PaperScreen: ViewModifier {
    @Environment(\.colorScheme) private var scheme

    func body(content: Content) -> some View {
        if scheme == .dark {
            content
        } else {
            content
                .scrollContentBackground(.hidden)
                .background(Color(red: 0.953, green: 0.941, blue: 0.910))
        }
    }
}

extension View {
    func paperScreen() -> some View {
        modifier(PaperScreen())
    }
}

/// Flat product marks drawn like packaging: a pod with a liquid window, a peeled patch, and the other types in that language.
struct ProductMark: View {
    let type: ProductType
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        Canvas { context, size in
            let s = size.width / 32
            let well = scheme == .dark
                ? Color(red: 0.102, green: 0.180, blue: 0.169)
                : Color(red: 0.965, green: 0.945, blue: 0.910)
            markFill(context, s, 0, 0, 32, 32, 8, well)
            switch type {
            case .vape:
                markFill(context, s, 12, 11, 8, 16, 3, Color(red: 0.078, green: 0.239, blue: 0.220))
                markFill(context, s, 13.5, 4, 5, 9, 2, Color(red: 0.239, green: 0.388, blue: 0.361))
                markFill(context, s, 14, 15, 4, 8, 1.2, Color(red: 0.369, green: 0.918, blue: 0.831))
            case .patch:
                markFill(context, s, 6, 6, 20, 20, 5, Color(red: 0.957, green: 0.906, blue: 0.831))
                markStroke(context, s, 6, 6, 20, 20, 5, Color(red: 0.690, green: 0.537, blue: 0.408))
                var peel = Path()
                peel.move(to: CGPoint(x: 15 * s, y: 6.7 * s))
                peel.addLine(to: CGPoint(x: 25.3 * s, y: 6.7 * s))
                peel.addLine(to: CGPoint(x: 25.3 * s, y: 17 * s))
                peel.closeSubpath()
                context.fill(peel, with: .color(Color(red: 0.769, green: 0.647, blue: 0.455)))
                var crease = Path()
                crease.move(to: CGPoint(x: 15 * s, y: 7.2 * s))
                crease.addLine(to: CGPoint(x: 24.8 * s, y: 17 * s))
                context.stroke(crease, with: .color(Color(red: 0.549, green: 0.408, blue: 0.282)), lineWidth: 0.7 * s)
            case .pouch:
                markFill(context, s, 5, 9, 22, 14, 4, Color(red: 0.906, green: 0.965, blue: 0.953))
                markStroke(context, s, 5, 9, 22, 14, 4, Color(red: 0.059, green: 0.463, blue: 0.431))
                markFill(context, s, 7, 14, 18, 3.5, 1, Color(red: 0.059, green: 0.463, blue: 0.431))
            case .cigarette:
                markFill(context, s, 6, 13.5, 13, 5, 1, Color(red: 0.969, green: 0.953, blue: 0.918))
                markStroke(context, s, 6, 13.5, 13, 5, 1, Color(red: 0.839, green: 0.780, blue: 0.682))
                markFill(context, s, 19, 13.5, 7, 5, 1, Color(red: 0.769, green: 0.647, blue: 0.455))
            case .gum:
                markFill(context, s, 8, 11, 16, 10, 5, Color.white)
                markStroke(context, s, 8, 11, 16, 10, 5, Color(red: 0.059, green: 0.463, blue: 0.431))
            case .other:
                markFill(context, s, 8, 8, 16, 16, 4, Color(red: 0.906, green: 0.898, blue: 0.894))
                markStroke(context, s, 8, 8, 16, 16, 4, Color(red: 0.659, green: 0.635, blue: 0.620))
            }
        }
        .frame(width: 36, height: 36)
        .accessibilityHidden(true)
    }

    private func markFill(_ context: GraphicsContext, _ s: CGFloat, _ x: CGFloat, _ y: CGFloat,
                          _ w: CGFloat, _ h: CGFloat, _ r: CGFloat, _ color: Color) {
        let rect = CGRect(x: x * s, y: y * s, width: w * s, height: h * s)
        context.fill(Path(roundedRect: rect, cornerRadius: r * s), with: .color(color))
    }

    private func markStroke(_ context: GraphicsContext, _ s: CGFloat, _ x: CGFloat, _ y: CGFloat,
                            _ w: CGFloat, _ h: CGFloat, _ r: CGFloat, _ color: Color) {
        let rect = CGRect(x: x * s, y: y * s, width: w * s, height: h * s)
        context.stroke(Path(roundedRect: rect, cornerRadius: r * s), with: .color(color), lineWidth: 1.25 * s)
    }
}
