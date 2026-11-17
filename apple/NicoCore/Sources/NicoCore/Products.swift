import Foundation

/// Product categories. Raw values match the web app (`web/core.js`).
public enum ProductType: String, CaseIterable, Sendable, Hashable {
    case cigarette, vape, pouch, gum, patch, other
}

extension ProductType: Codable {
    public init(from decoder: Decoder) throws {
        let raw = try decoder.singleValueContainer().decode(String.self)
        self = ProductType(rawValue: raw) ?? .other
    }

    public func encode(to encoder: Encoder) throws {
        var container = encoder.singleValueContainer()
        try container.encode(rawValue)
    }
}

public struct ProductInfo: Sendable {
    public let label: String
    public let unit: String
    /// Rough absorbed nicotine per unit, in mg.
    public let estPerUnit: Double
    /// Absorption half-life in minutes; nil means constant release (patch).
    public let absorbHalfMin: Double?
    public let strengthHint: String
}

extension ProductType {
    public var info: ProductInfo {
        switch self {
        case .cigarette:
            return ProductInfo(label: "Cigarette", unit: "cigarettes", estPerUnit: 1.2, absorbHalfMin: 2,
                               strengthHint: "Nicotine yield per cigarette in mg, if known")
        case .vape:
            // One entry is one puff. estPerUnit is a 50 mg/mL salt puff when strength is unknown.
            return ProductInfo(label: "Vape", unit: "puffs", estPerUnit: 0.1, absorbHalfMin: 2.5,
                               strengthHint: "Liquid strength in mg/mL")
        case .pouch:
            return ProductInfo(label: "Pouch", unit: "pouches", estPerUnit: 2.0, absorbHalfMin: 12,
                               strengthHint: "Labelled mg per pouch")
        case .gum:
            return ProductInfo(label: "Gum / Lozenge", unit: "pieces", estPerUnit: 1.2, absorbHalfMin: 10,
                               strengthHint: "Labelled mg per piece")
        case .patch:
            return ProductInfo(label: "Patch", unit: "patches", estPerUnit: 14, absorbHalfMin: nil,
                               strengthHint: "Labelled mg per patch (for example 21, 14 or 7)")
        case .other:
            return ProductInfo(label: "Other", unit: "units", estPerUnit: 1.0, absorbHalfMin: 5,
                               strengthHint: "Not used — enter the estimate directly")
        }
    }

    public var label: String { info.label }
    public var isPatch: Bool { info.absorbHalfMin == nil }
}

public struct CatalogItem: Sendable, Identifiable {
    public let name: String
    public let type: ProductType
    public let strength: Double?
    public var id: String { name }
    public var absorbedMg: Double { Products.estimateAbsorbedMg(type: type, quantity: 1, strength: strength) }
}

public enum Products {
    public static let defaultPatchHours = 24.0

    /// Common products for quick setup. Strengths are label values; check your pack.
    public static let catalog: [CatalogItem] = [
        CatalogItem(name: "Zyn 3 mg", type: .pouch, strength: 3),
        CatalogItem(name: "Zyn 6 mg", type: .pouch, strength: 6),
        CatalogItem(name: "Velo 2 mg", type: .pouch, strength: 2),
        CatalogItem(name: "Velo 4 mg", type: .pouch, strength: 4),
        CatalogItem(name: "Velo 7 mg", type: .pouch, strength: 7),
        CatalogItem(name: "on! 2 mg", type: .pouch, strength: 2),
        CatalogItem(name: "on! 4 mg", type: .pouch, strength: 4),
        CatalogItem(name: "on! 8 mg", type: .pouch, strength: 8),
        CatalogItem(name: "Rogue 3 mg", type: .pouch, strength: 3),
        CatalogItem(name: "Rogue 6 mg", type: .pouch, strength: 6),
        CatalogItem(name: "Nicotine gum 2 mg", type: .gum, strength: 2),
        CatalogItem(name: "Nicotine gum 4 mg", type: .gum, strength: 4),
        CatalogItem(name: "Nicotine lozenge 2 mg", type: .gum, strength: 2),
        CatalogItem(name: "Nicotine lozenge 4 mg", type: .gum, strength: 4),
        CatalogItem(name: "Patch 7 mg", type: .patch, strength: 7),
        CatalogItem(name: "Patch 14 mg", type: .patch, strength: 14),
        CatalogItem(name: "Patch 21 mg", type: .patch, strength: 21),
        CatalogItem(name: "Vape 20 mg/mL (salt)", type: .vape, strength: 20),
        CatalogItem(name: "Vape 50 mg/mL (salt)", type: .vape, strength: 50),
        CatalogItem(name: "Vape 3 mg/mL (freebase)", type: .vape, strength: 3),
        CatalogItem(name: "Vape 6 mg/mL (freebase)", type: .vape, strength: 6),
        CatalogItem(name: "Cigarette (regular)", type: .cigarette, strength: nil),
        CatalogItem(name: "Cigar / cigarillo (not inhaled)", type: .other, strength: nil)
    ]

    static func round3(_ value: Double) -> Double { (value * 1000).rounded() / 1000 }

    /// Rough absorbed nicotine (mg) for an entry.
    public static func estimateAbsorbedMg(type: ProductType, quantity: Double, strength: Double?) -> Double {
        let q = quantity > 0 ? quantity : 1
        var perUnit = type.info.estPerUnit
        if let s = strength, s > 0 {
            switch type {
            case .cigarette: perUnit = s          // yield is roughly what is absorbed
            case .vape: perUnit = s * 0.002       // one puff: ~0.004 mL aerosol, ~50% absorbed
            case .pouch: perUnit = s * 0.45       // roughly half of labelled content
            case .gum: perUnit = s * 0.6          // buccal bioavailability ~50-60%
            case .patch: perUnit = s              // label is the delivered dose
            case .other: break
            }
        }
        return round3(perUnit * q)
    }
}
