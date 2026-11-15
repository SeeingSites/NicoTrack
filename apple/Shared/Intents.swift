import AppIntents
import WidgetKit
import NicoCore

/// Product choices offered to Siri and Shortcuts.
enum ProductChoice: String, AppEnum {
    case cigarette, vape, pouch, gum, patch, other

    static var typeDisplayRepresentation: TypeDisplayRepresentation = "Product"

    static var caseDisplayRepresentations: [ProductChoice: DisplayRepresentation] = [
        .cigarette: "Cigarette",
        .vape: "Vape",
        .pouch: "Pouch",
        .gum: "Gum or lozenge",
        .patch: "Patch",
        .other: "Other"
    ]

    var productType: ProductType { ProductType(rawValue: rawValue) ?? .other }
}

private func currentLevelText(_ data: AppData) -> String {
    let level = BloodModel.nicotineLevel(data.activeDoses(), at: Date(), profile: data.settings.profile)
    return Fmt.level(level)
}

struct LogLastDoseIntent: AppIntent {
    static var title: LocalizedStringResource = "Log Last Dose Again"
    static var description = IntentDescription("Logs another of your most recent nicotine dose.")

    func perform() async throws -> some IntentResult & ProvidesDialog {
        var data = SharedStore.load()
        guard let entry = data.repeatLast() else {
            return .result(dialog: "There is nothing to repeat yet.")
        }
        SharedStore.save(data)
        WidgetCenter.shared.reloadAllTimelines()
        return .result(dialog: "Logged \(entry.displayName).")
    }
}

struct LogDoseIntent: AppIntent {
    static var title: LocalizedStringResource = "Log Nicotine Dose"
    static var description = IntentDescription("Logs a dose with the standard estimate for that product.")

    @Parameter(title: "Product")
    var product: ProductChoice

    @Parameter(title: "Quantity", default: 1)
    var quantity: Double

    func perform() async throws -> some IntentResult & ProvidesDialog {
        var data = SharedStore.load()
        let entry = data.logDose(type: product.productType, quantity: quantity)
        SharedStore.save(data)
        WidgetCenter.shared.reloadAllTimelines()
        return .result(dialog: "Logged \(entry.displayName), about \(Fmt.mg(entry.estimatedMg)) milligrams.")
    }
}

struct CurrentLevelIntent: AppIntent {
    static var title: LocalizedStringResource = "Get Nicotine Level"
    static var description = IntentDescription("Tells you your estimated blood nicotine level.")

    func perform() async throws -> some IntentResult & ProvidesDialog & ReturnsValue<Double> {
        let data = SharedStore.load()
        let level = BloodModel.nicotineLevel(data.activeDoses(), at: Date(), profile: data.settings.profile)
        return .result(value: level, dialog: "Your estimated level is \(currentLevelText(data)) nanograms per millilitre.")
    }
}
