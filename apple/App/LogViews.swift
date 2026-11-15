import SwiftUI
import NicoCore

/// "If taken now" prediction shared by the quick log and the detailed form.
func predictionText(data: AppData, type: ProductType, mg: Double, durationH: Double?, now: Date = Date()) -> String? {
    guard mg > 0, let extra = BloodModel.makeDose(type: type, mg: mg, at: now, durationH: durationH) else { return nil }
    let horizon = type.isPatch ? 30.0 : 3.0
    let peak = BloodModel.peak(data.activeDoses(now: now) + [extra], from: now, to: now.addingTimeInterval(horizon * 3600),
                               profile: data.settings.profile, stepMin: type.isPatch ? 10 : 2)
    var text = "If taken now: peak ~\(Fmt.level(peak.level)) ng/mL around \(Fmt.when(peak.time, now: now))"
    if let ceiling = data.settings.zoneMax, peak.level > ceiling { text += " — above your ceiling" }
    return text
}

struct QuickLogSheet: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @State private var presetID: String?
    @State private var type: ProductType = .cigarette
    @State private var quantity = 1.0

    private var preset: Preset? { model.settings.presets.first { $0.id == presetID } }
    private var selectedType: ProductType { preset?.type ?? type }
    private var mgPerUnit: Double { preset?.mg ?? type.info.estPerUnit }

    var body: some View {
        NavigationStack {
            Form {
                if !model.settings.presets.isEmpty {
                    Section("My products") {
                        ForEach(model.settings.presets) { item in
                            choiceRow(title: item.name, detail: "\(item.type.label) · ~\(Fmt.mg(item.mg)) mg",
                                      selected: presetID == item.id) {
                                presetID = item.id
                            }
                        }
                    }
                }
                Section("Product type") {
                    ForEach(ProductType.allCases, id: \.self) { item in
                        choiceRow(title: item.label, detail: "~\(Fmt.mg(item.info.estPerUnit)) mg",
                                  selected: presetID == nil && type == item) {
                            presetID = nil
                            type = item
                        }
                        .accessibilityIdentifier("quick-\(item.rawValue)")
                    }
                }
                Section {
                    Stepper(value: $quantity, in: 0.5...20, step: 0.5) {
                        Text("Quantity: \(Fmt.mg(quantity))")
                    }
                    if let text = predictionText(data: model.data, type: selectedType, mg: mgPerUnit * quantity,
                                                 durationH: selectedType.isPatch ? Products.defaultPatchHours : nil) {
                        Text(text)
                            .font(.footnote)
                            .foregroundStyle(.teal)
                            .accessibilityIdentifier("quickPrediction")
                    }
                }
            }
            .navigationTitle("Quick Log")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        let chosen = preset
                        let kind = type
                        let amount = quantity
                        model.mutate { $0.logDose(type: kind, preset: chosen, quantity: amount) }
                        dismiss()
                    }
                    .accessibilityIdentifier("quickSave")
                }
            }
            .onAppear {
                if let last = model.data.lastEntry {
                    type = last.type
                    presetID = model.settings.presets.first { $0.name == last.label }?.id
                }
            }
        }
    }

    private func choiceRow(title: String, detail: String, selected: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack {
                VStack(alignment: .leading) {
                    Text(title).foregroundStyle(.primary)
                    Text(detail).font(.caption).foregroundStyle(.secondary)
                }
                Spacer()
                if selected {
                    Image(systemName: "checkmark").foregroundStyle(.teal)
                }
            }
        }
    }
}

/// Detailed entry form, for new entries and for editing.
struct EntryFormView: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.dismiss) private var dismiss
    let existing: LogEntry?

    @State private var type: ProductType = .cigarette
    @State private var quantity = 1.0
    @State private var strength: Double?
    @State private var durationH = 24.0
    @State private var estimatedMg = 1.2
    @State private var craving = 5.0
    @State private var mood = ""
    @State private var notes = ""
    @State private var time = Date()
    @State private var loaded = false

    private let moods = ["", "calm", "stressed", "anxious", "focused", "tired", "good", "neutral"]

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Picker("Product", selection: $type) {
                        ForEach(ProductType.allCases, id: \.self) { Text($0.label).tag($0) }
                    }
                    Stepper(value: $quantity, in: 0.5...40, step: 0.5) {
                        Text("Quantity: \(Fmt.mg(quantity)) \(type.info.unit)")
                    }
                    HStack {
                        Text("Strength")
                        TextField("optional", value: $strength, format: .number)
                            .keyboardType(.decimalPad)
                            .multilineTextAlignment(.trailing)
                    }
                    if type.isPatch {
                        Picker("Wear time", selection: $durationH) {
                            Text("24 hours").tag(24.0)
                            Text("16 hours").tag(16.0)
                        }
                    }
                } footer: {
                    Text(type.info.strengthHint)
                }

                Section {
                    HStack {
                        Text("Absorbed (mg)")
                        TextField("mg", value: $estimatedMg, format: .number)
                            .keyboardType(.decimalPad)
                            .multilineTextAlignment(.trailing)
                    }
                    if existing == nil, let text = predictionText(data: model.data, type: type, mg: estimatedMg,
                                                                  durationH: type.isPatch ? durationH : nil) {
                        Text(text)
                            .font(.footnote)
                            .foregroundStyle(.teal)
                    }
                } footer: {
                    Text("Rough estimate only — varies widely by person and product. Edit it if you know better.")
                }

                Section {
                    VStack(alignment: .leading) {
                        Text("Craving: \(Int(craving))/10")
                        Slider(value: $craving, in: 1...10, step: 1)
                    }
                    Picker("Mood", selection: $mood) {
                        ForEach(moods, id: \.self) { Text($0.isEmpty ? "—" : $0.capitalized).tag($0) }
                    }
                    TextField("Notes", text: $notes, axis: .vertical)
                    DatePicker(type.isPatch ? "Applied" : "Time", selection: $time)
                }
            }
            .navigationTitle(existing == nil ? "New Entry" : "Edit Entry")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") { save() }
                }
            }
            .onAppear(perform: load)
            .onChange(of: type) { _, _ in estimate() }
            .onChange(of: quantity) { _, _ in estimate() }
            .onChange(of: strength) { _, _ in estimate() }
        }
    }

    private func load() {
        guard !loaded else { return }
        if let e = existing {
            type = e.type
            quantity = e.quantity
            strength = e.strength
            durationH = e.durationH == 16 ? 16 : 24
            craving = Double(e.craving ?? 5)
            mood = moods.contains(e.mood) ? e.mood : ""
            notes = e.notes
            time = e.timestamp
        }
        // Setting the fields above triggers estimate(); restore the saved value afterwards.
        DispatchQueue.main.async {
            if let e = existing { estimatedMg = e.estimatedMg }
            loaded = true
        }
    }

    private func estimate() {
        guard loaded else { return }
        estimatedMg = Products.estimateAbsorbedMg(type: type, quantity: quantity, strength: strength)
    }

    private func save() {
        var entry = existing ?? LogEntry(type: type, estimatedMg: 0)
        if entry.type != type { entry.label = "" }
        entry.type = type
        entry.quantity = quantity
        entry.strength = strength
        entry.estimatedMg = max(0, estimatedMg)
        entry.durationH = type.isPatch ? durationH : nil
        entry.craving = Int(craving)
        entry.mood = mood
        entry.notes = notes.trimmingCharacters(in: .whitespacesAndNewlines)
        entry.timestamp = time
        model.mutate { $0.update(entry) }
        dismiss()
    }
}

struct HistoryView: View {
    @EnvironmentObject private var model: AppModel
    @State private var days = 7
    @State private var editing: LogEntry?

    private var groups: [(day: Date, entries: [LogEntry])] {
        let cutoff = days == 0 ? Date.distantPast : Date().addingTimeInterval(-Double(days) * 24 * 3600)
        let filtered = model.data.logs.filter { $0.timestamp >= cutoff }
        let grouped = Dictionary(grouping: filtered) { Calendar.current.startOfDay(for: $0.timestamp) }
        return grouped.keys.sorted(by: >).map { day in
            (day: day, entries: grouped[day]!.sorted { $0.timestamp > $1.timestamp })
        }
    }

    var body: some View {
        NavigationStack {
            List {
                Picker("Period", selection: $days) {
                    Text("7 days").tag(7)
                    Text("30 days").tag(30)
                    Text("All").tag(0)
                }
                .pickerStyle(.segmented)

                if groups.isEmpty {
                    Text("No entries in this period.")
                        .foregroundStyle(.secondary)
                }
                ForEach(groups, id: \.day) { group in
                    Section {
                        ForEach(group.entries) { entry in
                            Button {
                                editing = entry
                            } label: {
                                EntryRow(entry: entry, showDate: false)
                            }
                            .buttonStyle(.plain)
                        }
                        .onDelete { offsets in
                            let ids = offsets.map { group.entries[$0].id }
                            model.mutate { data in ids.forEach { data.delete(id: $0) } }
                        }
                    } header: {
                        let total = group.entries.reduce(0) { $0 + $1.estimatedMg }
                        Text("\(group.day.formatted(date: .complete, time: .omitted)) · ~\(Fmt.mg(total)) mg")
                    }
                }
            }
            .navigationTitle("History")
            .sheet(item: $editing) { entry in EntryFormView(existing: entry) }
        }
    }
}
