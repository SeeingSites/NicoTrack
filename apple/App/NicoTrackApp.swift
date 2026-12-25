import SwiftUI
import NicoCore

@main
struct NicoTrackApp: App {
    @StateObject private var model = AppModel()
    @Environment(\.scenePhase) private var scenePhase

    var body: some Scene {
        WindowGroup {
            RootView()
                .environmentObject(model)
                .tint(.teal)
        }
        .onChange(of: scenePhase) { _, phase in
            // Widgets and Siri may have logged doses while the app was in the background.
            if phase == .active {
                model.reload()
                model.refreshLiveActivity()
            }
        }
    }
}

struct RootView: View {
    var body: some View {
        TabView {
            TodayView()
                .tabItem { Label("Today", systemImage: "waveform.path.ecg") }
            HistoryView()
                .tabItem { Label("History", systemImage: "list.bullet") }
            StatsView()
                .tabItem { Label("Stats", systemImage: "chart.bar") }
            SettingsView()
                .tabItem { Label("Settings", systemImage: "gearshape") }
        }
    }
}
