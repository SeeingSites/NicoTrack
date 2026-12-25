package com.nicotrack.core

/** Where a level stands against the target range. */
enum class RangeStatus(val label: String, val warning: Boolean) {
    ABOVE("Above ceiling", true),
    INSIDE("In range", false),
    BELOW("Below range", true),
}

/** What a widget, watch tile or complication shows: the level at one moment and what happens next. */
data class LevelGlance(
    val time: Long,
    val level: Double,
    val trend: Trend,
    /** Null when no target range is set. */
    val status: RangeStatus?,
    /** The level the estimate is heading down to, the target floor or 1 ng/mL, and when it gets there. */
    val dropTarget: Double?,
    val dropsAt: Long?,
    val lastDose: String?,
) {
    companion object {
        fun from(data: AppData, now: Long): LevelGlance {
            val doses = data.activeDoses(now)
            val profile = data.settings.profile
            val level = BloodModel.nicotineLevel(doses, now, profile)
            val soon = BloodModel.nicotineLevel(doses, now + 5 * 60_000L, profile)
            val floor = data.settings.zoneFloor
            val target = when {
                floor > 0 && level >= floor -> floor
                level >= 1 -> 1.0
                else -> null
            }
            val dropsAt = target?.let { BloodModel.dropsBelow(doses, it, now, profile) }
            return LevelGlance(
                time = now,
                level = level,
                trend = when {
                    soon - level > 0.05 -> Trend.RISING
                    level - soon > 0.05 -> Trend.FALLING
                    else -> Trend.STEADY
                },
                status = when {
                    !data.settings.hasZone -> null
                    level > data.settings.zoneCeiling -> RangeStatus.ABOVE
                    level < floor -> RangeStatus.BELOW
                    else -> RangeStatus.INSIDE
                },
                dropTarget = target.takeIf { dropsAt != null },
                dropsAt = dropsAt,
                lastDose = data.lastEntry?.displayName,
            )
        }

        /** Glances worked out ahead of time, since the level moves while nothing is logged. */
        fun ahead(data: AppData, now: Long, count: Int, stepMs: Long): List<LevelGlance> =
            (0 until count).map { from(data, now + it * stepMs) }
    }
}
