package com.nicotrack.core

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID

fun newEntryId(): String = UUID.randomUUID().toString().replace("-", "").take(16)

/** One logged dose. Times are epoch milliseconds. */
data class LogEntry(
    val id: String = newEntryId(),
    val type: ProductType,
    val label: String = "",
    val quantity: Double = 1.0,
    val strength: Double? = null,
    /** Estimated absorbed nicotine in mg. */
    val estimatedMg: Double,
    /** Patch wear time in hours (patches only). */
    val durationH: Double? = null,
    val cost: Double? = null,
    val craving: Int? = null,
    val mood: String = "",
    val notes: String = "",
    val timestamp: Long,
    /** Last edit time, used to resolve conflicts when merging. */
    val modified: Long? = null,
) {
    val displayName: String get() = label.ifEmpty { type.label }
}

/** A saved product for one-tap logging. */
data class Preset(
    val id: String = newEntryId(),
    val name: String,
    val type: ProductType,
    val strength: Double? = null,
    /** Absorbed nicotine per unit, in mg. */
    val mg: Double,
    val price: Double? = null,
)

/** Inputs to the blood-level model. */
data class Profile(
    val weightKg: Double = DEFAULT_WEIGHT_KG,
    val halfLifeH: Double = DEFAULT_HALF_LIFE_H,
    /** Personal calibration factor from a lab test (1 = population average). */
    val scale: Double = 1.0,
) {
    /** Elimination rate constant per minute. */
    internal val ke: Double get() = Math.log(2.0) / (halfLifeH * 60)

    companion object {
        const val DEFAULT_WEIGHT_KG = 70.0
        const val DEFAULT_HALF_LIFE_H = 2.0

        fun of(weightKg: Double?, halfLifeH: Double?, scale: Double?): Profile = Profile(
            weightKg = weightKg?.takeIf { it > 0 } ?: DEFAULT_WEIGHT_KG,
            halfLifeH = halfLifeH?.takeIf { it > 0 } ?: DEFAULT_HALF_LIFE_H,
            scale = scale?.takeIf { it > 0 } ?: 1.0,
        )
    }
}

/** User settings. Keys match the web app so backups move between the two. */
data class Settings(
    val dailyGoal: Double? = null,
    val trackStreak: Boolean = true,
    val weightKg: Double? = null,
    val weightUnit: String = "kg",
    val halfLifeH: Double? = null,
    val showCotinine: Boolean = true,
    val zoneMin: Double? = null,
    val zoneMax: Double? = null,
    /** Usual bedtime as "HH:mm", or empty. */
    val bedtime: String = "",
    val sleepLimit: Double? = null,
    val presets: List<Preset> = emptyList(),
    val chartHours: Int = 12,
    val scale: Double? = null,
    val alerts: Boolean = false,
) {
    val profile: Profile get() = Profile.of(weightKg, halfLifeH, scale)
    val hasZone: Boolean get() = (zoneMin ?: 0.0) > 0 || zoneMax != null
    val zoneFloor: Double get() = maxOf(0.0, zoneMin ?: 0.0)
    val zoneCeiling: Double get() = zoneMax ?: Double.POSITIVE_INFINITY

    /** Next occurrence of the configured bedtime after [now], in epoch ms. */
    fun nextBedtime(now: Long, zone: ZoneId = ZoneId.systemDefault()): Long? {
        val parts = bedtime.split(":").mapNotNull { it.toIntOrNull() }
        if (parts.size != 2 || parts[0] !in 0..23 || parts[1] !in 0..59) return null
        val current = ZonedDateTime.ofInstant(Instant.ofEpochMilli(now), zone)
        var bed = current.with(LocalTime.of(parts[0], parts[1]))
        if (!bed.isAfter(current)) bed = bed.plusDays(1)
        return bed.toInstant().toEpochMilli()
    }
}

/**
 * Everything the app stores: the same shape as the web app's full backup,
 * plus bookkeeping for merging copies.
 */
data class AppData(
    val settings: Settings = Settings(),
    val logs: List<LogEntry> = emptyList(),
    /** IDs of deleted entries, so deletions survive a merge. */
    val deletedIds: List<String> = emptyList(),
    val settingsModified: Long? = null,
)
