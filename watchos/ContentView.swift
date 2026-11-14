import SwiftUI

struct ContentView: View {
    @StateObject private var store = Store()
    @State private var showingLog = false
    
    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 12) {
                    // Today summary
                    VStack(spacing: 4) {
                        Text("\(store.todayMg, specifier: \"%.1f\") mg")
                            .font(.system(size: 36, weight: .bold, design: .rounded))
                            .foregroundStyle(.teal)
                        Text("today")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                        
                        if let goal = store.dailyGoal {
                            ProgressView(value: min(store.todayMg / max(goal, 0.1), 1.0))
                                .tint(store.todayMg > goal ? .red : .teal)
                            Text("Goal: \(goal, specifier: \"%.0f\") mg")
                                .font(.caption2)
                        }
                        
                        Text("Streak: \(store.streak)d")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    .padding(.vertical, 8)
                    
                    // Quick log buttons
                    Text("Quick Log")
                        .font(.headline)
                    
                    LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 8) {
                        ForEach(Array(productEstimates.keys.sorted()), id: \.self) { type in
                            Button {
                                quickLog(type: type)
                            } label: {
                                Text(type)
                                    .font(.caption)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 8)
                            }
                            .buttonStyle(.bordered)
                            .tint(.teal)
                        }
                    }
                    
                    // Recent
                    if !store.todayLogs.isEmpty {
                        Text("Today")
                            .font(.headline)
                            .frame(maxWidth: .infinity, alignment: .leading)
                        
                        ForEach(store.todayLogs.reversed()) { entry in
                            HStack {
                                VStack(alignment: .leading) {
                                    Text(entry.type)
                                        .font(.caption.bold())
                                    Text("\(entry.estimatedMg, specifier: \"%.1f\") mg")
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                }
                                Spacer()
                                Text(entry.timestamp, style: .time)
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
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
                    NavigationLink("Settings") {
                        SettingsView(store: store)
                    }
                }
            }
        }
    }
    
    func quickLog(type: String) {
        let mg = productEstimates[type] ?? 1.0
        let entry = LogEntry(type: type, quantity: 1, estimatedMg: mg)
        store.add(entry)
        // Haptic
        WKInterfaceDevice.current().play(.click)
    }
}

struct SettingsView: View {
    @ObservedObject var store: Store
    @State private var goalText = ""
    
    var body: some View {
        Form {
            Section("Daily Goal (mg)") {
                TextField("Optional", text: $goalText)
                    .onAppear {
                        if let g = store.dailyGoal {
                            goalText = String(format: "%.0f", g)
                        }
                    }
                Button("Save") {
                    store.dailyGoal = Double(goalText)
                }
            }
            Section {
                Text("Estimates are rough averages only (≈1.2 mg/cigarette, etc.). Not actual blood levels.")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }
        }
        .navigationTitle("Settings")
    }
}