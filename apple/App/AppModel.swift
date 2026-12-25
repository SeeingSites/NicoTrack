import SwiftUI
import WidgetKit
import NicoCore

/// Holds the app's data and keeps storage, widgets, notifications and the watch in step.
@MainActor
final class AppModel: ObservableObject {
    @Published private(set) var data: AppData

    init() {
        let arguments = ProcessInfo.processInfo.arguments
        if arguments.contains("-uitest") {
            SharedStore.overrideURL = FileManager.default.temporaryDirectory
                .appendingPathComponent("nicotrack-uitest-\(UUID().uuidString).json")
        }
        data = SharedStore.load()
        if arguments.contains("-uitest-seed") {
            data = AppModel.sampleData()
            SharedStore.save(data)
        }
        SyncSession.shared.onReceive = { [weak self] remote in
            Task { @MainActor in self?.receive(remote) }
        }
        SyncSession.shared.start()
        NotificationScheduler.reschedule(for: data)
    }

    /// Bring the Lock Screen countdown up to date.
    func refreshLiveActivity() {
        LiveActivityController.refresh(for: data)
    }

    var settings: Settings { data.settings }
    var profile: Profile { data.settings.profile }

    /// Pick up changes written by widgets or Siri.
    func reload() {
        let merged = Sync.merge(data, SharedStore.load())
        guard merged != data else { return }
        data = merged
        persist()
    }

    func mutate(_ change: (inout AppData) -> Void) {
        var copy = Sync.merge(data, SharedStore.load())
        change(&copy)
        copy.normalize()
        guard copy != data else { return }
        data = copy
        persist()
    }

    func updateSettings(_ change: (inout Settings) -> Void) {
        mutate {
            change(&$0.settings)
            $0.settingsModified = Date()
        }
    }

    /// A binding to one setting that saves on every change.
    func binding<T>(_ keyPath: WritableKeyPath<Settings, T>) -> Binding<T> {
        Binding(
            get: { self.data.settings[keyPath: keyPath] },
            set: { value in self.updateSettings { $0[keyPath: keyPath] = value } }
        )
    }

    /// Replace everything, for restore and clear.
    func replaceAll(with newData: AppData) {
        var copy = newData
        copy.settingsModified = Date()
        copy.normalize()
        data = copy
        persist()
    }

    private func persist() {
        SharedStore.save(data)
        WidgetCenter.shared.reloadAllTimelines()
        NotificationScheduler.reschedule(for: data)
        refreshLiveActivity()
        SyncSession.shared.send(data)
    }

    private func receive(_ remote: AppData) {
        let merged = Sync.merge(data, remote)
        if merged != data {
            data = merged
            SharedStore.save(data)
            WidgetCenter.shared.reloadAllTimelines()
            NotificationScheduler.reschedule(for: data)
            refreshLiveActivity()
        }
        // Send back anything the other device is missing.
        if merged.slice(days: 14) != remote { SyncSession.shared.send(merged) }
    }

    /// Sample data for UI tests and screenshots.
    static func sampleData(now: Date = Date()) -> AppData {
        var data = AppData()
        data.settings.weightKg = 80
        data.settings.zoneMin = 8
        data.settings.zoneMax = 18
        data.settings.sleepLimit = 5
        let bed = Calendar.current.dateComponents([.hour], from: now.addingTimeInterval(5 * 3600))
        data.settings.bedtime = String(format: "%02d:00", bed.hour ?? 23)
        let preset = Preset(name: "Zyn 6 mg", type: .pouch, strength: 6, mg: 2.7, price: 0.5)
        data.settings.presets = [preset]
        for hoursAgo in [11.0, 9, 7, 5, 3.2, 1.5, 0.4] {
            data.logDose(type: .pouch, preset: preset, at: now.addingTimeInterval(-hoursAgo * 3600))
        }
        for day in 1..<25 {
            for k in 0..<(3 + day % 4) {
                data.logDose(type: .pouch, preset: preset,
                             at: now.addingTimeInterval(-(Double(day) * 24 + Double(k) * 2.5) * 3600))
            }
        }
        data.settingsModified = now
        return data
    }
}
