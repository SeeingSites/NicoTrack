import SwiftUI
import UniformTypeIdentifiers
import NicoCore

struct BackupDocument: FileDocument {
    static var readableContentTypes: [UTType] { [.json] }
    var data: Data

    init(data: Data) { self.data = data }

    init(configuration: ReadConfiguration) throws {
        data = configuration.file.regularFileContents ?? Data()
    }

    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper {
        FileWrapper(regularFileWithContents: data)
    }
}

struct CSVDocument: FileDocument {
    static var readableContentTypes: [UTType] { [.commaSeparatedText, .plainText] }
    var text: String

    init(text: String) { self.text = text }

    init(configuration: ReadConfiguration) throws {
        let data = configuration.file.regularFileContents ?? Data()
        text = String(data: data, encoding: .utf8) ?? ""
    }

    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper {
        FileWrapper(regularFileWithContents: Data(text.utf8))
    }
}

struct SettingsView: View {
    @EnvironmentObject private var model: AppModel
    @State private var calTime = Date()
    @State private var calValue: Double?
    @State private var message: String?
    @State private var exporting = false
    @State private var importing = false
    @State private var exportingCSV = false
    @State private var importingCSV = false
    @State private var confirmingClear = false
    @AppStorage(LiveActivityController.enabledKey) private var liveActivity = false

    private let lbPerKg = 2.20462

    private var weight: Binding<Double?> {
        Binding(
            get: {
                guard let kg = model.settings.weightKg else { return nil }
                let shown = model.settings.weightUnit == "lb" ? kg * lbPerKg : kg
                return (shown * 10).rounded() / 10
            },
            set: { value in
                model.updateSettings { s in
                    guard let value, value > 0 else { s.weightKg = nil; return }
                    let kg = s.weightUnit == "lb" ? value / lbPerKg : value
                    s.weightKg = (20...400).contains(kg) ? kg : s.weightKg
                }
            }
        )
    }

    private var bedtimeOn: Binding<Bool> {
        Binding(
            get: { !model.settings.bedtime.isEmpty },
            set: { on in model.updateSettings { $0.bedtime = on ? "23:00" : "" } }
        )
    }

    private var bedtime: Binding<Date> {
        Binding(
            get: { model.settings.nextBedtime(after: Date()) ?? Date() },
            set: { date in
                let c = Calendar.current.dateComponents([.hour, .minute], from: date)
                model.updateSettings { $0.bedtime = String(format: "%02d:%02d", c.hour ?? 23, c.minute ?? 0) }
            }
        )
    }

    private var alerts: Binding<Bool> {
        Binding(
            get: { model.settings.alerts },
            set: { on in
                guard on else { model.updateSettings { $0.alerts = false }; return }
                Task {
                    let granted = await NotificationScheduler.requestPermission()
                    model.updateSettings { $0.alerts = granted }
                    if !granted { message = "Notifications are turned off for NicoTrack in the Settings app." }
                }
            }
        )
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    numberRow("Body weight", weight, prompt: "70")
                    Picker("Unit", selection: model.binding(\.weightUnit)) {
                        Text("kg").tag("kg")
                        Text("lb").tag("lb")
                    }
                    numberRow("Half-life (hours)", halfLife, prompt: "2")
                    Toggle("Show estimated cotinine", isOn: model.binding(\.showCotinine))
                } header: {
                    Text("Blood level estimate")
                } footer: {
                    Text("70 kg and a 2 hour half-life are assumed if left empty. Half-life is typically 1–4 hours depending on the person.")
                }

                Section {
                    numberRow("Floor (ng/mL)", model.binding(\.zoneMin), prompt: "none")
                    numberRow("Ceiling (ng/mL)", model.binding(\.zoneMax), prompt: "none")
                } header: {
                    Text("Target range")
                } footer: {
                    Text("Optional. Shown on the chart, with time in range and when you will drop below the floor. The app does not suggest values; choose your own.")
                }

                Section {
                    Toggle("Set a bedtime", isOn: bedtimeOn)
                    if !model.settings.bedtime.isEmpty {
                        DatePicker("Bedtime", selection: bedtime, displayedComponents: .hourAndMinute)
                        numberRow("Limit at bedtime (ng/mL)", model.binding(\.sleepLimit), prompt: "none")
                    }
                } header: {
                    Text("Sleep")
                } footer: {
                    Text("Nicotine is a stimulant. With a limit set, the app forecasts your bedtime level and the latest time for another dose.")
                }

                Section {
                    Toggle("Alerts", isOn: alerts)
                    numberRow("Daily cap (mg absorbed)", model.binding(\.dailyGoal), prompt: "none")
                } footer: {
                    Text("Alerts notify you when you drop below your range floor and 15 minutes before your last-dose time for sleep.")
                }

                Section {
                    Toggle("Countdown on the Lock Screen", isOn: $liveActivity)
                        .accessibilityIdentifier("liveActivity")
                        .onChange(of: liveActivity) { _, on in
                            if on && !LiveActivityController.isAllowed {
                                liveActivity = false
                                message = "Live Activities are turned off for NicoTrack in the Settings app."
                            }
                            if liveActivity { model.refreshLiveActivity() } else { LiveActivityController.stop() }
                        }
                } footer: {
                    Text("Shows your level and the time until it drops below your floor, or below 1 ng/mL, on the Lock Screen and in the Dynamic Island. It starts again whenever you log a dose in the app.")
                }

                Section {
                    NavigationLink("My products (\(model.settings.presets.count))") {
                        ProductsView()
                    }
                }

                Section {
                    DatePicker("Sample taken", selection: $calTime, in: ...Date())
                    numberRow("Cotinine (ng/mL)", $calValue, prompt: "result")
                    Button("Calibrate") { calibrate() }
                    if let scale = model.settings.scale {
                        Button("Remove calibration (×\(String(format: "%.2f", scale)))", role: .destructive) {
                            model.updateSettings { $0.scale = nil }
                        }
                    }
                } header: {
                    Text("Calibrate with a lab test")
                } footer: {
                    Text("Enter a blood (serum or plasma) cotinine result to scale the estimates to your body. It works best when the 3–4 days before the test are fully logged. Do not enter urine or saliva results.")
                }

                Section {
                    Button("Export backup") { exporting = true }
                    Button("Restore backup") { importing = true }
                    Button("Export CSV") { exportingCSV = true }
                        .accessibilityIdentifier("exportCSV")
                    Button("Import CSV") { importingCSV = true }
                        .accessibilityIdentifier("importCSV")
                    Button("Clear all data", role: .destructive) { confirmingClear = true }
                } header: {
                    Text("Data")
                } footer: {
                    Text("Backups use the same file format as the NicoTrack web app, so data can move between the two. CSV files contain log entries only, in the web app's CSV format. Everything is stored on your devices only.")
                }

                Section {
                    Text("Blood levels are calculated from your logged doses with a standard one-compartment model and population averages. They are estimates, not measurements, and real levels differ several-fold between people. For personal tracking only, not medical advice.")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            }
            .paperScreen()
            .navigationTitle("Settings")
            .alert("NicoTrack", isPresented: Binding(get: { message != nil }, set: { if !$0 { message = nil } })) {
                Button("OK", role: .cancel) {}
            } message: {
                Text(message ?? "")
            }
            .confirmationDialog("Delete all entries and settings on this device?", isPresented: $confirmingClear,
                                titleVisibility: .visible) {
                Button("Clear all data", role: .destructive) {
                    var empty = AppData()
                    empty.deletedIDs = model.data.deletedIDs + model.data.logs.map { $0.id }
                    model.replaceAll(with: empty)
                }
            }
            .fileExporter(isPresented: $exporting,
                          document: BackupDocument(data: (try? Persistence.encode(model.data, pretty: true)) ?? Data()),
                          contentType: .json,
                          defaultFilename: "nicotrack-backup") { result in
                if case .failure(let error) = result { message = error.localizedDescription }
            }
            .fileImporter(isPresented: $importing, allowedContentTypes: [.json]) { result in
                restore(result)
            }
            .fileExporter(isPresented: $exportingCSV,
                          document: CSVDocument(text: CSV.export(model.data.logs)),
                          contentType: .commaSeparatedText,
                          defaultFilename: "nicotrack") { result in
                if case .failure(let error) = result { message = error.localizedDescription }
            }
            .fileImporter(isPresented: $importingCSV, allowedContentTypes: [.commaSeparatedText, .plainText]) { result in
                importCSV(result)
            }
        }
    }

    private var halfLife: Binding<Double?> {
        Binding(
            get: { model.settings.halfLifeH },
            set: { value in
                model.updateSettings { s in
                    guard let value else { s.halfLifeH = nil; return }
                    if (0.5...6).contains(value) { s.halfLifeH = value }
                }
            }
        )
    }

    private func numberRow(_ title: String, _ value: Binding<Double?>, prompt: String) -> some View {
        HStack {
            Text(title)
            TextField(prompt, value: value, format: .number)
                .keyboardType(.decimalPad)
                .multilineTextAlignment(.trailing)
        }
    }

    private func calibrate() {
        let result = BloodModel.calibration(BloodModel.doses(from: model.data.logs), testTime: calTime,
                                            measuredNgMl: calValue ?? 0, profile: model.profile)
        switch result {
        case .factor(let factor, let modelled):
            model.updateSettings { $0.scale = factor == 1 ? nil : factor }
            message = "Calibrated: the model said \(Int(modelled.rounded())) ng/mL, so estimates are now multiplied by \(String(format: "%.2f", factor))."
        case .failure(let reason):
            message = reason
        }
    }

    private func importCSV(_ result: Result<URL, Error>) {
        do {
            let url = try result.get()
            let scoped = url.startAccessingSecurityScopedResource()
            defer { if scoped { url.stopAccessingSecurityScopedResource() } }
            let bytes = try Data(contentsOf: url)
            guard let text = String(data: bytes, encoding: .utf8) else {
                message = "That is not a NicoTrack CSV file."
                return
            }
            let parsed = CSV.importLogs(text)
            guard parsed.recognized else {
                message = "That is not a NicoTrack CSV file."
                return
            }
            var added = 0
            model.mutate { data in
                let merged = CSV.merge(data, parsed.entries)
                data = merged.data
                added = merged.added
            }
            message = "CSV imported: \(added) new entries."
        } catch {
            message = "That is not a NicoTrack CSV file."
        }
    }

    private func restore(_ result: Result<URL, Error>) {
        do {
            let url = try result.get()
            let scoped = url.startAccessingSecurityScopedResource()
            defer { if scoped { url.stopAccessingSecurityScopedResource() } }
            var incoming = try Persistence.decode(Data(contentsOf: url))
            let before = model.data.logs.count
            // Entries are merged; settings and saved products come from the backup.
            incoming.settingsModified = Date()
            incoming.deletedIDs = []
            var merged = Sync.merge(model.data, incoming)
            merged.settings = incoming.settings
            model.replaceAll(with: merged)
            message = "Backup restored: \(model.data.logs.count - before) new entries."
        } catch {
            message = "That is not a NicoTrack backup file."
        }
    }
}

struct ProductsView: View {
    @EnvironmentObject private var model: AppModel
    @State private var name = ""
    @State private var type: ProductType = .pouch
    @State private var strength: Double?
    @State private var mg: Double? = 2
    @State private var price: Double?

    var body: some View {
        Form {
            Section("Saved products") {
                if model.settings.presets.isEmpty {
                    Text("No saved products yet.")
                        .foregroundStyle(.secondary)
                }
                ForEach(model.settings.presets) { preset in
                    HStack(spacing: 10) {
                        ProductMark(type: preset.type)
                        VStack(alignment: .leading) {
                            Text(preset.name)
                            Text("\(preset.type.label) · ~\(Fmt.mg(preset.mg)) mg absorbed"
                                 + (preset.price.map { " · \(String(format: "%.2f", $0)) each" } ?? ""))
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                }
                .onDelete { offsets in
                    model.updateSettings { $0.presets.remove(atOffsets: offsets) }
                }
            }

            Section("Add a common product") {
                Menu("Choose from catalogue") {
                    ForEach(Products.catalog) { item in
                        Button("\(item.name) (~\(Fmt.mg(item.absorbedMg)) mg)") {
                            guard !model.settings.presets.contains(where: { $0.name == item.name }) else { return }
                            model.updateSettings {
                                $0.presets.append(Preset(name: item.name, type: item.type, strength: item.strength, mg: item.absorbedMg))
                            }
                        }
                    }
                }
            }

            Section {
                TextField("Name, e.g. Zyn Cool Mint 6", text: $name)
                Picker("Type", selection: $type) {
                    ForEach(ProductType.allCases, id: \.self) { Text($0.label).tag($0) }
                }
                row("Strength", $strength, prompt: "optional")
                row("Absorbed per unit (mg)", $mg, prompt: "mg")
                row("Price per unit", $price, prompt: "optional")
                Button("Add product") { add() }
                    .disabled(name.trimmingCharacters(in: .whitespaces).isEmpty || (mg ?? 0) <= 0)
            } header: {
                Text("Add your own")
            } footer: {
                Text(type.info.strengthHint)
            }
        }
        .paperScreen()
        .navigationTitle("My products")
        .onChange(of: type) { _, _ in estimate() }
        .onChange(of: strength) { _, _ in estimate() }
    }

    private func row(_ title: String, _ value: Binding<Double?>, prompt: String) -> some View {
        HStack {
            Text(title)
            TextField(prompt, value: value, format: .number)
                .keyboardType(.decimalPad)
                .multilineTextAlignment(.trailing)
        }
    }

    private func estimate() {
        mg = Products.estimateAbsorbedMg(type: type, quantity: 1, strength: strength)
    }

    private func add() {
        let trimmed = String(name.trimmingCharacters(in: .whitespaces).prefix(40))
        guard !trimmed.isEmpty, let amount = mg, amount > 0 else { return }
        let preset = Preset(name: trimmed, type: type, strength: strength, mg: amount,
                            price: (price ?? 0) > 0 ? price : nil)
        model.updateSettings { $0.presets.append(preset) }
        name = ""
        strength = nil
        price = nil
    }
}
