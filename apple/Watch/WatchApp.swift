import SwiftUI
import WatchKit
import NicoCore

@main
struct NicoTrackWatchApp: App {
    @StateObject private var model = WatchModel()

    var body: some Scene {
        WindowGroup {
            WatchContentView()
                .environmentObject(model)
        }
    }
}

/// The watch keeps its own copy of recent data and syncs it with the iPhone.
@MainActor
final class WatchModel: ObservableObject {
    @Published private(set) var data: AppData

    init() {
        // UI tests pass these arguments to work on throwaway data.
        let arguments = ProcessInfo.processInfo.arguments
        if arguments.contains("-uitest") {
            SharedStore.overrideURL = FileManager.default.temporaryDirectory
                .appendingPathComponent("nicotrack-uitest-\(UUID().uuidString).json")
        }
        data = SharedStore.load()
        if arguments.contains("-uitest-seed") {
            data = WatchModel.sampleData()
            SharedStore.save(data)
        }
        SyncSession.shared.onReceive = { [weak self] remote in
            Task { @MainActor in self?.receive(remote) }
        }
        SyncSession.shared.start()
        SyncSession.shared.send(data)
    }

    func mutate(_ change: (inout AppData) -> Void) {
        var copy = data
        change(&copy)
        copy.normalize()
        guard copy != data else { return }
        data = copy
        SharedStore.save(data)
        SyncSession.shared.send(data)
    }

    /// Sample data for UI tests.
    static func sampleData(now: Date = Date()) -> AppData {
        var data = AppData()
        data.settings.weightKg = 80
        data.settings.zoneMin = 8
        data.settings.zoneMax = 18
        let preset = Preset(name: "Zyn 6 mg", type: .pouch, strength: 6, mg: 2.7)
        data.settings.presets = [preset]
        for hoursAgo in [11.0, 9, 7, 5, 3.2, 1.5, 0.4] {
            data.logDose(type: .pouch, preset: preset, at: now.addingTimeInterval(-hoursAgo * 3600))
        }
        data.settingsModified = now
        return data
    }

    private func receive(_ remote: AppData) {
        var merged = Sync.merge(data, remote)
        // The iPhone holds the full history; the watch only needs recent entries.
        merged.logs = merged.recentLogs(days: 30)
        if merged != data {
            data = merged
            SharedStore.save(data)
        }
        if merged.slice(days: 14) != remote { SyncSession.shared.send(merged) }
    }
}

struct WatchContentView: View {
    @EnvironmentObject private var model: WatchModel

    private let columns = [GridItem(.flexible()), GridItem(.flexible())]

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 8) {
                    TimelineView(.periodic(from: .now, by: 60)) { context in
                        LevelSummaryView(data: model.data, now: context.date)
                    }

                    let today = model.data.logs(onSameDayAs: Date())
                    Text("\(Fmt.mg(today.reduce(0) { $0 + $1.estimatedMg })) mg today")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .accessibilityIdentifier("todayTotal")

                    // Generic types sit under the total so a small watch face can reach a pouch
                    // without flicking past it into the catalog.
                    LazyVGrid(columns: columns, spacing: 6) {
                        ForEach([ProductType.pouch, .vape, .cigarette, .gum, .patch, .other], id: \.self) { type in
                            Button {
                                model.mutate { $0.logDose(type: type) }
                                WKInterfaceDevice.current().play(.click)
                            } label: {
                                Text(type == .gum ? "Gum" : type.label)
                                    .font(.caption)
                                    .frame(maxWidth: .infinity)
                            }
                            .buttonStyle(.bordered)
                            .tint(.teal)
                            .accessibilityIdentifier("quick-\(type.rawValue)")
                        }
                    }

                    if let last = model.data.lastEntry {
                        Button {
                            model.mutate { $0.repeatLast() }
                            WKInterfaceDevice.current().play(.click)
                        } label: {
                            Label("\(last.displayName) again", systemImage: "arrow.clockwise")
                                .lineLimit(1)
                                .minimumScaleFactor(0.7)
                        }
                        .tint(.teal)
                        .accessibilityIdentifier("repeatLast")
                    }

                    if !model.data.settings.presets.isEmpty {
                        Text("Saved")
                            .font(.headline)
                    }
                    ForEach(model.data.settings.presets) { preset in
                        Button {
                            model.mutate { $0.logDose(type: preset.type, preset: preset) }
                            WKInterfaceDevice.current().play(.click)
                        } label: {
                            Text(preset.name)
                                .lineLimit(1)
                                .minimumScaleFactor(0.7)
                                .frame(maxWidth: .infinity)
                        }
                        .tint(.teal)
                    }
                    Text("One puff / pouch")
                        .font(.headline)
                    ForEach(Products.catalog.filter { $0.type == .vape || $0.type == .pouch }) { item in
                        Button {
                            model.mutate { $0.logDose(type: item.type, label: item.name, strength: item.strength) }
                            WKInterfaceDevice.current().play(.click)
                        } label: {
                            Text(item.name)
                                .lineLimit(1)
                                .minimumScaleFactor(0.6)
                                .frame(maxWidth: .infinity)
                        }
                        .tint(.teal)
                    }

                    if !today.isEmpty {
                        Text("Today")
                            .font(.headline)
                            .frame(maxWidth: .infinity, alignment: .leading)
                        ForEach(today) { entry in
                            HStack {
                                VStack(alignment: .leading) {
                                    Text(entry.displayName)
                                        .font(.caption.bold())
                                        .lineLimit(1)
                                    Text("\(Fmt.mg(entry.estimatedMg)) mg · \(Fmt.time(entry.timestamp))")
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                }
                                Spacer()
                                Button {
                                    model.mutate { $0.delete(id: entry.id) }
                                } label: {
                                    Image(systemName: "trash")
                                        .font(.caption2)
                                }
                                .buttonStyle(.plain)
                                .foregroundStyle(.red)
                                .accessibilityLabel("Delete entry")
                            }
                        }
                    }

                    Text("Weight, target range and saved products come from the iPhone app.")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }
                .padding(.horizontal)
            }
            .navigationTitle("NicoTrack")
        }
    }
}

struct LevelSummaryView: View {
    let data: AppData
    let now: Date

    var body: some View {
        let doses = data.activeDoses(now: now)
        let profile = data.settings.profile
        let summary = BloodModel.summarize(
            doses, now: now, dayStart: Calendar.current.startOfDay(for: now), profile: profile)
        let level = summary.now
        let floor = data.settings.zoneFloor

        return VStack(spacing: 2) {
            Text(Fmt.level(level))
                .font(.system(size: 32, weight: .bold, design: .rounded))
                .foregroundStyle(.teal)
                .accessibilityIdentifier("levelValue")
            Text("ng/mL in blood (est.)")
                .font(.caption2)
                .foregroundStyle(.secondary)
            Text(summary.trend.rawValue.capitalized)
                .font(.caption2.weight(.semibold))
                .foregroundStyle(.secondary)
                .accessibilityIdentifier("watchTrend")
            if let last = data.lastEntry {
                Text("Last \(Fmt.ago(last.timestamp, now: now))")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }
            if data.settings.hasZone {
                if level > data.settings.zoneCeiling {
                    Text("Above ceiling — hold off")
                        .font(.caption2.bold())
                        .foregroundStyle(.red)
                        .accessibilityIdentifier("rangeAbove")
                } else if level < floor {
                    Text("Below target range")
                        .font(.caption2.bold())
                        .foregroundStyle(.orange)
                } else {
                    Text("In target range")
                        .font(.caption2.bold())
                        .foregroundStyle(.teal)
                        .accessibilityIdentifier("rangeInside")
                }
            }
            if floor > 0, level >= floor, let drop = BloodModel.dropsBelow(doses, floor: floor, from: now, profile: profile) {
                Text("Below \(Fmt.mg(floor)) at \(Fmt.time(drop))")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            } else if level >= 1, let clear = BloodModel.dropsBelow(doses, floor: 1, from: now, profile: profile) {
                Text("Below 1 at \(Fmt.time(clear))")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }
        }
    }
}
