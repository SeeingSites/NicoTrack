import AppIntents

/// Phrases that work with Siri and appear in the Shortcuts app without any setup.
struct NicoTrackShortcuts: AppShortcutsProvider {
    static var appShortcuts: [AppShortcut] {
        AppShortcut(
            intent: LogLastDoseIntent(),
            phrases: ["Log my last dose in \(.applicationName)", "Log again in \(.applicationName)"],
            shortTitle: "Log Last Dose",
            systemImageName: "arrow.clockwise"
        )
        AppShortcut(
            intent: CurrentLevelIntent(),
            phrases: ["What is my level in \(.applicationName)", "Check my nicotine level in \(.applicationName)"],
            shortTitle: "Nicotine Level",
            systemImageName: "waveform.path.ecg"
        )
        AppShortcut(
            intent: LogDoseIntent(),
            phrases: ["Log a dose in \(.applicationName)"],
            shortTitle: "Log Dose",
            systemImageName: "plus.circle"
        )
    }
}
