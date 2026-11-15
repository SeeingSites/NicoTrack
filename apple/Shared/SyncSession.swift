import Foundation
import WatchConnectivity
import NicoCore

/// Keeps the iPhone and Apple Watch copies of the data in step.
/// Each side sends its recent entries and settings; the receiver merges them.
final class SyncSession: NSObject, WCSessionDelegate {
    static let shared = SyncSession()

    /// Called on the main queue with data received from the other device.
    var onReceive: ((AppData) -> Void)?

    private var pending: AppData?
    private var lastSent: Data?

    func start() {
        guard WCSession.isSupported() else { return }
        WCSession.default.delegate = self
        WCSession.default.activate()
    }

    func send(_ data: AppData) {
        guard WCSession.isSupported() else { return }
        let session = WCSession.default
        guard session.activationState == .activated else {
            pending = data
            return
        }
        #if os(iOS)
        guard session.isPaired, session.isWatchAppInstalled else { return }
        #endif
        guard let payload = try? Persistence.encode(data.slice(days: 14)), payload != lastSent else { return }
        do {
            try session.updateApplicationContext(["data": payload])
            lastSent = payload
        } catch {
            // The other device will pick up the next change.
        }
    }

    func session(_ session: WCSession, activationDidCompleteWith activationState: WCSessionActivationState, error: Error?) {
        guard activationState == .activated else { return }
        handle(session.receivedApplicationContext)
        if let data = pending {
            pending = nil
            send(data)
        }
    }

    func session(_ session: WCSession, didReceiveApplicationContext applicationContext: [String: Any]) {
        handle(applicationContext)
    }

    private func handle(_ context: [String: Any]) {
        guard let raw = context["data"] as? Data, let data = try? Persistence.decode(raw) else { return }
        DispatchQueue.main.async { self.onReceive?(data) }
    }

    #if os(iOS)
    func sessionDidBecomeInactive(_ session: WCSession) {}

    func sessionDidDeactivate(_ session: WCSession) {
        session.activate()
    }
    #endif
}
