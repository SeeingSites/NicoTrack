import Foundation
import UserNotifications
import NicoCore

/// Schedules local notifications ahead of time, so they arrive even when the app is closed.
enum NotificationScheduler {
    private static let floorID = "nicotrack.floor"
    private static let cutoffID = "nicotrack.cutoff"

    static func requestPermission() async -> Bool {
        (try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound])) ?? false
    }

    static func reschedule(for data: AppData, now: Date = Date()) {
        let center = UNUserNotificationCenter.current()
        center.removePendingNotificationRequests(withIdentifiers: [floorID, cutoffID])
        guard data.settings.alerts else { return }

        let doses = data.activeDoses(now: now)
        let profile = data.settings.profile
        let floor = data.settings.zoneFloor
        if floor > 0, BloodModel.nicotineLevel(doses, at: now, profile: profile) >= floor,
           let drop = BloodModel.dropsBelow(doses, floor: floor, from: now, profile: profile) {
            schedule(floorID, title: "Below your target range",
                     body: "Your estimated level has dropped under \(Fmt.mg(floor)) ng/mL.", at: drop, now: now)
        }

        if let forecast = data.sleepForecast(now: now), let latest = forecast.latestDose {
            schedule(cutoffID, title: "Last-dose time for sleep",
                     body: "Latest time for another \(forecast.doseName) is \(Fmt.time(latest)).",
                     at: latest.addingTimeInterval(-15 * 60), now: now)
        }
    }

    private static func schedule(_ id: String, title: String, body: String, at date: Date, now: Date) {
        let delay = date.timeIntervalSince(now)
        guard delay > 60 else { return }
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        content.sound = .default
        let trigger = UNTimeIntervalNotificationTrigger(timeInterval: delay, repeats: false)
        UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: id, content: content, trigger: trigger))
    }
}
