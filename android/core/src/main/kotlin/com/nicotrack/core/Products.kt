package com.nicotrack.core

import kotlin.math.roundToLong

/** Product categories. Keys match the web app (`web/core.js`). */
enum class ProductType(
    val key: String,
    val label: String,
    val unit: String,
    /** Rough absorbed nicotine per unit, in mg. */
    val estPerUnit: Double,
    /** Absorption half-life in minutes; null means constant release (patch). */
    val absorbHalfMin: Double?,
    val strengthHint: String,
) {
    CIGARETTE("cigarette", "Cigarette", "cigarettes", 1.2, 2.0, "Nicotine yield per cigarette in mg, if known"),
    // One entry is one puff. estPerUnit is a 50 mg/mL salt puff when strength is unknown.
    VAPE("vape", "Vape", "puffs", 0.1, 2.5, "Liquid strength in mg/mL"),
    POUCH("pouch", "Pouch", "pouches", 2.0, 12.0, "Labelled mg per pouch"),
    GUM("gum", "Gum / Lozenge", "pieces", 1.2, 10.0, "Labelled mg per piece"),
    PATCH("patch", "Patch", "patches", 14.0, null, "Labelled mg per patch (for example 21, 14 or 7)"),
    OTHER("other", "Other", "units", 1.0, 5.0, "Not used — enter the estimate directly");

    val isPatch: Boolean get() = absorbHalfMin == null

    companion object {
        fun fromKey(key: String?): ProductType = entries.firstOrNull { it.key == key } ?: OTHER
    }
}

data class CatalogItem(val name: String, val type: ProductType, val strength: Double?) {
    val absorbedMg: Double get() = Products.estimateAbsorbedMg(type, 1.0, strength)
}

object Products {
    const val DEFAULT_PATCH_HOURS = 24.0

    /** Common products for quick setup. Strengths are label values; check your pack. */
    val catalog: List<CatalogItem> = listOf(
        CatalogItem("Zyn 3 mg", ProductType.POUCH, 3.0),
        CatalogItem("Zyn 6 mg", ProductType.POUCH, 6.0),
        CatalogItem("Velo 2 mg", ProductType.POUCH, 2.0),
        CatalogItem("Velo 4 mg", ProductType.POUCH, 4.0),
        CatalogItem("Velo 7 mg", ProductType.POUCH, 7.0),
        CatalogItem("on! 2 mg", ProductType.POUCH, 2.0),
        CatalogItem("on! 4 mg", ProductType.POUCH, 4.0),
        CatalogItem("on! 8 mg", ProductType.POUCH, 8.0),
        CatalogItem("Rogue 3 mg", ProductType.POUCH, 3.0),
        CatalogItem("Rogue 6 mg", ProductType.POUCH, 6.0),
        CatalogItem("Nicotine gum 2 mg", ProductType.GUM, 2.0),
        CatalogItem("Nicotine gum 4 mg", ProductType.GUM, 4.0),
        CatalogItem("Nicotine lozenge 2 mg", ProductType.GUM, 2.0),
        CatalogItem("Nicotine lozenge 4 mg", ProductType.GUM, 4.0),
        CatalogItem("Patch 7 mg", ProductType.PATCH, 7.0),
        CatalogItem("Patch 14 mg", ProductType.PATCH, 14.0),
        CatalogItem("Patch 21 mg", ProductType.PATCH, 21.0),
        CatalogItem("Vape 20 mg/mL (salt)", ProductType.VAPE, 20.0),
        CatalogItem("Vape 50 mg/mL (salt)", ProductType.VAPE, 50.0),
        CatalogItem("Vape 3 mg/mL (freebase)", ProductType.VAPE, 3.0),
        CatalogItem("Vape 6 mg/mL (freebase)", ProductType.VAPE, 6.0),
        CatalogItem("Cigarette (regular)", ProductType.CIGARETTE, null),
        CatalogItem("Cigar / cigarillo (not inhaled)", ProductType.OTHER, null),
    )

    internal fun round3(value: Double): Double = (value * 1000).roundToLong() / 1000.0

    /** Rough absorbed nicotine (mg) for an entry. */
    fun estimateAbsorbedMg(type: ProductType, quantity: Double, strength: Double?): Double {
        val q = if (quantity > 0) quantity else 1.0
        var perUnit = type.estPerUnit
        if (strength != null && strength > 0) {
            perUnit = when (type) {
                ProductType.CIGARETTE -> strength        // yield is roughly what is absorbed
                ProductType.VAPE -> strength * 0.002     // one puff: ~0.004 mL aerosol, ~50% absorbed
                ProductType.POUCH -> strength * 0.45     // roughly half of labelled content
                ProductType.GUM -> strength * 0.6        // buccal bioavailability ~50-60%
                ProductType.PATCH -> strength            // label is the delivered dose
                ProductType.OTHER -> perUnit
            }
        }
        return round3(perUnit * q)
    }
}
