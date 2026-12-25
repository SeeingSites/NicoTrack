import ActivityKit
import Foundation
import NicoCore

/// Starts, updates and ends the Lock Screen countdown. Off until the user turns it on.
///
/// Nothing can update a Live Activity while the app is closed without a push server, so it shows the
/// level with the time it was worked out, and the system itself runs the countdown.
@MainActor
enum LiveActivityController {
    /// Kept on this phone only: whether to show it is about this Lock Screen, not the log.
    static let enabledKey = "liveActivity"

    static var isAllowed: Bool { ActivityAuthorizationInfo().areActivitiesEnabled }

    static func refresh(for data: AppData, now: Date = Date()) {
        // Most people never turn this on: leave the system's activity service alone until they do.
        guard UserDefaults.standard.bool(forKey: enabledKey) else { return }
        let glance = LevelGlance(of: data, at: now)
        guard isAllowed, let end = glance.dropsAt, end > now else { return stop() }
        let running = Activity<LevelActivityAttributes>.activities
        // Past this moment the countdown is over and the views say so.
        let content = ActivityContent(state: glance, staleDate: end)
        if let current = running.first(where: { $0.activityState == .active || $0.activityState == .stale }) {
            Task { await current.update(content) }
        } else {
            _ = try? Activity.request(attributes: LevelActivityAttributes(), content: content)
        }
    }

    /// Take it off the Lock Screen.
    static func stop() {
        let running = Activity<LevelActivityAttributes>.activities
        Task { for activity in running { await activity.end(nil, dismissalPolicy: .immediate) } }
    }
}
