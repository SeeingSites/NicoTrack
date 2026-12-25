import WidgetKit
import SwiftUI
import AppIntents
import NicoCore

struct LevelEntry: TimelineEntry {
    let date: Date
    let level: Double
    let trend: Trend
    /// Short status against the target range, if one is set.
    let status: String?
    let statusIsWarning: Bool
    /// What happens next, e.g. when the level drops below the floor.
    let next: String?
    let lastDose: String?
}

struct LevelProvider: TimelineProvider {
    func placeholder(in context: Context) -> LevelEntry {
        LevelEntry(date: Date(), level: 12.4, trend: .falling, status: "In range", statusIsWarning: false,
                   next: "Below 8 at 4:30 PM", lastDose: "Pouch")
    }

    func getSnapshot(in context: Context, completion: @escaping (LevelEntry) -> Void) {
        completion(context.isPreview ? placeholder(in: context) : LevelProvider.entry(for: SharedStore.load(), at: Date()))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<LevelEntry>) -> Void) {
        // The level changes continuously, so entries are worked out ahead of time.
        let data = SharedStore.load()
        let now = Date()
        let entries = (0..<24).map { LevelProvider.entry(for: data, at: now.addingTimeInterval(Double($0) * 600)) }
        completion(Timeline(entries: entries, policy: .after(now.addingTimeInterval(4 * 3600))))
    }

    static func entry(for data: AppData, at date: Date) -> LevelEntry {
        let glance = LevelGlance(of: data, at: date)
        var next: String?
        if let target = glance.dropTarget, let drop = glance.dropsAt {
            next = "Below \(Fmt.mg(target)) at \(Fmt.time(drop))"
        }
        return LevelEntry(date: date, level: glance.level, trend: glance.trend, status: glance.status?.label,
                          statusIsWarning: glance.status?.isWarning ?? false, next: next, lastDose: glance.lastDose)
    }
}

struct LevelWidgetView: View {
    @Environment(\.widgetFamily) private var family
    let entry: LevelEntry

    private var trendIcon: String {
        switch entry.trend {
        case .rising: return "arrow.up.right"
        case .falling: return "arrow.down.right"
        case .steady: return "arrow.right"
        }
    }

    var body: some View {
        switch family {
        case .accessoryInline:
            Text("Nicotine \(Fmt.level(entry.level)) ng/mL")
        case .accessoryCircular:
            VStack(spacing: 0) {
                Text(Fmt.level(entry.level))
                    .font(.system(.title3, design: .rounded).weight(.bold))
                    .minimumScaleFactor(0.6)
                Text("ng/mL")
                    .font(.system(size: 9))
            }
        case .accessoryRectangular:
            VStack(alignment: .leading, spacing: 1) {
                Label("\(Fmt.level(entry.level)) ng/mL · \(entry.trend.rawValue.capitalized)", systemImage: trendIcon)
                    .font(.headline)
                if let status = entry.status { Text(status) }
                if let next = entry.next { Text(next).foregroundStyle(.secondary) }
            }
            .font(.caption)
        case .systemMedium:
            HStack(alignment: .top) {
                summary
                Spacer()
                VStack(alignment: .trailing, spacing: 8) {
                    if let last = entry.lastDose {
                        Button(intent: LogLastDoseIntent()) {
                            Label("Log again", systemImage: "arrow.clockwise")
                        }
                        .tint(.teal)
                        Text(last)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                }
            }
        default:
            summary
        }
    }

    private var summary: some View {
        VStack(alignment: .leading, spacing: 4) {
            Label("Nicotine", systemImage: trendIcon)
                .font(.caption)
                .foregroundStyle(.secondary)
            HStack(alignment: .firstTextBaseline, spacing: 4) {
                Text(Fmt.level(entry.level))
                    .font(.system(size: 36, weight: .bold, design: .rounded))
                    .foregroundStyle(.teal)
                    .minimumScaleFactor(0.6)
                Text("ng/mL")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            Text(entry.trend.rawValue.capitalized)
                .font(.caption.weight(.semibold))
                .foregroundStyle(.secondary)
            if let status = entry.status {
                Text(status)
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(entry.statusIsWarning ? Color.orange : Color.teal)
            }
            if let next = entry.next {
                Text(next)
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }
        }
    }
}

struct LevelWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "NicoTrackLevel", provider: LevelProvider()) { entry in
            LevelWidgetView(entry: entry)
                .containerBackground(.fill.tertiary, for: .widget)
        }
        .configurationDisplayName("Nicotine Level")
        .description("Your estimated blood nicotine level, and when it will drop.")
        .supportedFamilies([.systemSmall, .systemMedium, .accessoryCircular, .accessoryRectangular, .accessoryInline])
    }
}

@main
struct NicoWidgetBundle: WidgetBundle {
    var body: some Widget {
        LevelWidget()
        LevelActivityWidget()
    }
}
