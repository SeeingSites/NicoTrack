import SwiftUI
import WatchKit

struct ContentView: View {
    @StateObject private var store = Store()

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 12) {
                    // Estimated blood level, refreshed every minute
                    TimelineView(.periodic(from: .now, by: 60)) { context in
                        VStack(spacing: 2) {
                            Text("\(store.bloodLevel(at: context.date), specifier: "%.1f")")
                                .font(.system(size: 36, weight: .bold, design: .rounded))
                                .foregroundStyle(.teal)
                            Text("ng/mL in blood (est.)")
                                .font(.caption2)
                                .foregroundStyle(.secondary)
                            RangeStatusView(store: store, date: context.date)
                        }
                    }

                    // Today summary
                    VStack(spacing: 4) {
                        Text("\(store.todayMg, specifier: "%.1f") mg today")
                            .font(.headline)

                        if let goal = store.dailyGoal {
                            ProgressView(value: min(store.todayMg / max(goal, 0.1), 1.0))
                                .tint(store.todayMg > goal ? .red : .teal)
                            Text("Goal: \(goal, specifier: "%.0f") mg")
                                .font(.caption2)
                            Text("Streak: \(store.streak)d")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .padding(.vertical, 4)

                    // Quick log buttons
                    Text("Quick Log")
                        .font(.headline)

                    LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 8) {
                        ForEach(products) { product in
                            Button {
                                quickLog(product)
                            } label: {
                                Text(product.name)
                                    .font(.caption)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 8)
                            }
                            .buttonStyle(.bordered)
                            .tint(.teal)
                        }
                    }

                    // Today's entries
                    if !store.todayLogs.isEmpty {
                        Text("Today")
                            .font(.headline)
                            .frame(maxWidth: .infinity, alignment: .leading)

                        ForEach(store.todayLogs.reversed()) { entry in
                            HStack {
                                VStack(alignment: .leading) {
                                    Text(entry.type)
                                        .font(.caption.bold())
                                    Text("\(entry.estimatedMg, specifier: "%.1f") mg")
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                }
                                Spacer()
                                Text(entry.timestamp, style: .time)
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                                Button {
                                    store.delete(entry.id)
                                } label: {
                                    Image(systemName: "trash")
                                        .font(.caption2)
                                }
                                .buttonStyle(.plain)
                                .foregroundStyle(.red)
                                .accessibilityLabel("Delete entry")
                            }
                            .padding(.vertical, 2)
                        }
                    }
                }
                .padding()
            }
            .navigationTitle("NicoTrack")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    NavigationLink {
                        SettingsView(store: store)
                    } label: {
                        Image(systemName: "gearshape")
                    }
                }
            }
        }
    }

    func quickLog(_ product: Product) {
        let entry = LogEntry(
            type: product.name,
            quantity: 1,
            estimatedMg: product.estimatedMg,
            durationH: product.absorbHalfMin == nil ? BloodModel.defaultPatchHours : nil
        )
        store.add(entry)
        WKInterfaceDevice.current().play(.click)
    }
}

/// Target range status and when the level will next drop out of range or clear.
struct RangeStatusView: View {
    @ObservedObject var store: Store
    let date: Date

    var body: some View {
        let level = store.bloodLevel(at: date)
        VStack(spacing: 2) {
            if store.zoneMin != nil || store.zoneMax != nil {
                if let ceiling = store.zoneMax, level > ceiling {
                    Text("Above ceiling — hold off")
                        .font(.caption2.bold())
                        .foregroundStyle(.red)
                } else if let floor = store.zoneMin, level < floor {
                    Text("Below target range")
                        .font(.caption2.bold())
                        .foregroundStyle(.orange)
                } else {
                    Text("In target range")
                        .font(.caption2.bold())
                        .foregroundStyle(.teal)
                }
            }
            if let floor = store.zoneMin, level >= floor, let drop = store.dropsBelow(floor, from: date) {
                Text("Below \(floor, specifier: "%.0f") at \(drop, style: .time)")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            } else if level >= 1, let clear = store.dropsBelow(1, from: date) {
                Text("Below 1 at \(clear, style: .time)")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }
        }
    }
}

struct SettingsView: View {
    @ObservedObject var store: Store
    @State private var goalText = ""
    @State private var weightText = ""
    @State private var zoneMinText = ""
    @State private var zoneMaxText = ""

    var body: some View {
        Form {
            Section("Daily Goal (mg)") {
                TextField("Optional", text: $goalText)
            }
            Section("Body Weight (kg)") {
                TextField("70", text: $weightText)
            }
            Section("Target Range (ng/mL)") {
                TextField("Floor", text: $zoneMinText)
                TextField("Ceiling", text: $zoneMaxText)
            }
            Section {
                Button("Save") {
                    store.dailyGoal = number(from: goalText, allowZero: true)
                    store.weightKg = number(from: weightText, allowZero: false)
                    store.zoneMin = number(from: zoneMinText, allowZero: false)
                    store.zoneMax = number(from: zoneMaxText, allowZero: false)
                }
            }
            Section {
                Text("Blood levels are estimated from logged doses using rough averages (about 1.2 mg per cigarette, 2 hour half-life). They are not measurements.")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }
        }
        .navigationTitle("Settings")
        .onAppear {
            if let g = store.dailyGoal { goalText = String(format: "%.0f", g) }
            if let w = store.weightKg { weightText = String(format: "%.0f", w) }
            if let lo = store.zoneMin { zoneMinText = String(format: "%.0f", lo) }
            if let hi = store.zoneMax { zoneMaxText = String(format: "%.0f", hi) }
        }
    }

    private func number(from text: String, allowZero: Bool) -> Double? {
        let cleaned = text.trimmingCharacters(in: .whitespaces).replacingOccurrences(of: ",", with: ".")
        guard let value = Double(cleaned), value >= 0, allowZero || value > 0 else { return nil }
        return value
    }
}
