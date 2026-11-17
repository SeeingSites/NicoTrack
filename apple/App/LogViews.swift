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

/// 1, 5, and 10 puffs, for a single draw or a short session.
struct PuffCounts: View {
    @Binding var quantity: Double

    var body: some View {
        HStack(spacing: 8) {
            ForEach([1, 5, 10], id: \.self) { n in
                let on = quantity == Double(n)
                Button {
                    quantity = Double(n)
                } label: {
                    Text("\(n)")
                        .font(.body.weight(on ? .semibold : .regular))
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 6)
                        .background(on ? Color.teal.opacity(0.18) : Color.primary.opacity(0.06), in: Capsule())
                }
                .buttonStyle(.plain)
                .foregroundStyle(on ? Color.teal : Color.primary)
                .accessibilityLabel("\(n) \(n == 1 ? "puff" : "puffs")")
            }
        }
        .accessibilityIdentifier("puffCounts")
    }
}

struct QuickLogSheet: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme
    @State private var presetID: String?
    @State private var catalogName: String?
    @State private var type: ProductType = .cigarette
    @State private var quantity = 1.0

    private var preset: Preset? { model.settings.presets.first { $0.id == presetID } }
    private var catalog: CatalogItem? { Products.catalog.first { $0.name == catalogName } }
    private var selectedType: ProductType { preset?.type ?? catalog?.type ?? type }
    private var mgPerUnit: Double {
        if let preset { return preset.mg }
        if let catalog { return catalog.absorbedMg }
        return selectedType.info.estPerUnit
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Stepper(value: $quantity, in: selectedType == .vape ? 1.0...40.0 : 0.5...20.0, step: selectedType == .vape ? 1 : 0.5) {
                        Text("Quantity: \(Fmt.mg(quantity)) \(Fmt.units(selectedType.info.unit, quantity))")
                    }
                    if selectedType == .vape {
                        PuffCounts(quantity: $quantity)
                    }
                    if let text = predictionText(data: model.data, type: selectedType, mg: doseMg,
                                                 durationH: selectedType.isPatch ? Products.defaultPatchHours : nil) {
                        Text(text)
                            .font(.footnote)
                            .foregroundStyle(.teal)
                            .accessibilityIdentifier("quickPrediction")
                    }
                }
                if !model.settings.presets.isEmpty {
                    Section("My products") {
                        ForEach(model.settings.presets) { item in
                            choiceRow(title: item.name, detail: "\(item.type.label) · ~\(Fmt.mg(item.mg)) mg",
                                      type: item.type, selected: presetID == item.id) {
                                presetID = item.id
                                catalogName = nil
                            }
                        }
                    }
                }
                Section {
                    ForEach(Products.catalog.filter { $0.type == .vape }) { item in
                        choiceRow(title: item.name, detail: "~\(Fmt.mg(item.absorbedMg)) mg",
                                  type: item.type, selected: presetID == nil && catalogName == item.name) {
                            presetID = nil
                            catalogName = item.name
                            type = item.type
                        }
                        .accessibilityIdentifier(catalogTag(item.name))
                    }
                } header: {
                    Text("One puff")
                } footer: {
                    Text("Each row is a single puff at that liquid strength.")
                }
                Section {
                    ForEach(Products.catalog.filter { $0.type == .pouch }) { item in
                        choiceRow(title: item.name, detail: "~\(Fmt.mg(item.absorbedMg)) mg",
                                  type: item.type, selected: presetID == nil && catalogName == item.name) {
                            presetID = nil
                            catalogName = item.name
                            type = item.type
                        }
                        .accessibilityIdentifier(catalogTag(item.name))
                    }
                } header: {
                    Text("Pouches")
                } footer: {
                    Text("About 45% of the labelled milligrams.")
                }
                Section("Product type") {
                    ForEach(ProductType.allCases, id: \.self) { item in
                        choiceRow(title: item.label,
                                  detail: item == .vape
                                    ? "~\(Fmt.mg(item.info.estPerUnit)) mg per puff"
                                    : "~\(Fmt.mg(item.info.estPerUnit)) mg",
                                  type: item,
                                  selected: presetID == nil && catalogName == nil && type == item) {
                            presetID = nil
                            catalogName = nil
                            type = item
                        }
                        .accessibilityIdentifier("quick-\(item.rawValue)")
                    }
                }
            }
            .paperScreen()
            .navigationTitle("Quick Log")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        let amount = quantity
                        if let chosen = preset {
                            model.mutate { $0.logDose(type: chosen.type, preset: chosen, quantity: amount) }
                        } else if let item = catalog {
                            model.mutate {
                                $0.logDose(type: item.type, quantity: amount, label: item.name, strength: item.strength)
                            }
                        } else {
                            model.mutate { $0.logDose(type: type, quantity: amount) }
                        }
                        dismiss()
                    }
                    .accessibilityIdentifier("quickSave")
                }
            }
            .onChange(of: selectedType) { _, new in
                guard new == .vape else { return }
                let snapped = min(40, max(1, quantity.rounded(.up)))
                if snapped != quantity { quantity = snapped }
            }
            .onAppear {
                if let last = model.data.lastEntry {
                    type = last.type
                    if let match = model.settings.presets.first(where: { $0.name == last.label }) {
                        presetID = match.id
                    } else if Products.catalog.contains(where: { $0.name == last.label }) {
                        catalogName = last.label
                    }
                }
            }
        }
    }

    /// Absorbed mg for the current choice and quantity. Saved products keep their own figure.
    private var doseMg: Double {
        if preset != nil { return (mgPerUnit * quantity * 1000).rounded() / 1000 }
        let strength = catalog?.strength
        return Products.estimateAbsorbedMg(type: selectedType, quantity: quantity, strength: strength)
    }

    private func catalogTag(_ name: String) -> String {
        let slug = name.lowercased().split { !$0.isLetter && !$0.isNumber }.joined(separator: "-")
        return "quick-\(slug)"
    }

    private func choiceRow(title: String, detail: String, type: ProductType, selected: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 10) {
                ProductMark(type: type)
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).foregroundStyle(.primary)
                    Text(detail).font(.caption).foregroundStyle(.secondary)
                }
                Spacer()
                if selected {
                    Image(systemName: "checkmark").foregroundStyle(.teal)
                }
            }
        }
        .listRowBackground(selected
            ? (colorScheme == .dark ? Color.teal.opacity(0.22) : Color(red: 0.941, green: 0.992, blue: 0.980))
            : nil)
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
                    Stepper(value: $quantity, in: type == .vape ? 1.0...40.0 : 0.5...40.0, step: type == .vape ? 1 : 0.5) {
                        Text("Quantity: \(Fmt.mg(quantity)) \(Fmt.units(type.info.unit, quantity))")
                    }
                    if type == .vape {
                        PuffCounts(quantity: $quantity)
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
            .paperScreen()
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
            .onChange(of: type) { _, new in
                if loaded && new == .vape {
                    quantity = min(40, max(1, quantity.rounded(.up)))
                }
                estimate()
            }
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
            .paperScreen()
            .navigationTitle("History")
            .sheet(item: $editing) { entry in EntryFormView(existing: entry) }
        }
    }
}
