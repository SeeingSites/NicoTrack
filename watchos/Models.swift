import Foundation

struct LogEntry: Codable, Identifiable {
    var id: UUID = UUID()
    var type: String
    var quantity: Double
    var estimatedMg: Double
    var craving: Int?
    var timestamp: Date = Date()
    var notes: String = ""
}

class Store: ObservableObject {
    @Published var logs: [LogEntry] = []
    @Published var dailyGoal: Double?
    
    private let key = "nicotrack_watch_logs"
    private let goalKey = "nicotrack_watch_goal"
    
    init() {
        load()
    }
    
    func add(_ entry: LogEntry) {
        logs.append(entry)
        save()
    }
    
    func delete(_ id: UUID) {
        logs.removeAll { $0.id == id }
        save()
    }
    
    var todayLogs: [LogEntry] {
        let cal = Calendar.current
        return logs.filter { cal.isDateInToday($0.timestamp) }
    }
    
    var todayMg: Double {
        todayLogs.reduce(0) { $0 + $1.estimatedMg }
    }
    
    var streak: Int {
        guard let goal = dailyGoal else { return 0 }
        var count = 0
        var date = Date()
        let cal = Calendar.current
        while true {
            let dayLogs = logs.filter { cal.isDate($0.timestamp, inSameDayAs: date) }
            let mg = dayLogs.reduce(0) { $0 + $1.estimatedMg }
            if mg <= goal {
                count += 1
                guard let prev = cal.date(byAdding: .day, value: -1, to: date) else { break }
                date = prev
            } else { break }
            if count > 100 { break }
        }
        return count
    }
    
    private func save() {
        if let data = try? JSONEncoder().encode(logs) {
            UserDefaults.standard.set(data, forKey: key)
        }
        UserDefaults.standard.set(dailyGoal, forKey: goalKey)
    }
    
    private func load() {
        if let data = UserDefaults.standard.data(forKey: key),
           let decoded = try? JSONDecoder().decode([LogEntry].self, from: data) {
            logs = decoded
        }
        dailyGoal = UserDefaults.standard.object(forKey: goalKey) as? Double
    }
}

let productEstimates: [String: Double] = [
    "Cigarette": 1.2,
    "Vape": 1.0,
    "Pouch": 2.0,
    "Gum": 1.2,
    "Other": 1.0
]