package com.nicotrack.core

import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.roundToLong

/** A dose as the model sees it. */
data class Dose(
    val time: Long,
    /** Absorbed nicotine in mg. */
    val mg: Double,
    /** Absorption rate constant per minute; null for constant-release patches. */
    val ka: Double?,
    /** Release time in minutes (patches only). */
    val durationMin: Double,
)

data class LevelPoint(val time: Long, val level: Double)

data class RangeTime(val below: Double = 0.0, val inRange: Double = 0.0, val above: Double = 0.0)

enum class Trend { RISING, FALLING, STEADY }

data class LevelSummary(
    val now: Double,
    val trend: Trend,
    val peak: LevelPoint,
    /** When the level is expected to be back under 1 ng/mL; null if it already is. */
    val clearAt: Long?,
)

data class DosingPattern(
    val count: Int,
    /** Absorbed mg by hour of day (0-23), summed over the entries given. */
    val byHour: List<Double>,
    val medianGapMin: Double?,
    val avgLevelAtDose: Double?,
)

sealed interface CalibrationResult {
    data class Factor(val factor: Double, val modelled: Double) : CalibrationResult
    data class Failure(val reason: String) : CalibrationResult
}

/**
 * One-compartment model of plasma nicotine with first-order elimination.
 * Inhaled and oral products are absorbed first-order; patches release at a
 * constant rate. The same maths as `web/core.js`. Population averages only.
 */
object BloodModel {
    const val NICOTINE_VD_L_PER_KG = 2.6
    const val COTININE_FRACTION = 0.72
    const val COTININE_MW_RATIO = 176.22 / 162.23
    const val COTININE_VD_L_PER_KG = 0.88
    const val COTININE_HALF_LIFE_MIN = 16.0 * 60
    const val CLEAR_THRESHOLD = 1.0

    private const val MIN = 60_000L
    private const val HOUR = 3_600_000L
    private val LN2 = ln(2.0)

    // ---- Doses ----

    fun doses(logs: List<LogEntry>): List<Dose> = logs.mapNotNull { entry ->
        if (entry.estimatedMg <= 0) return@mapNotNull null
        val half = entry.type.absorbHalfMin
        if (half != null) {
            Dose(entry.timestamp, entry.estimatedMg, LN2 / half, 0.0)
        } else {
            val hours = entry.durationH?.takeIf { it > 0 } ?: Products.DEFAULT_PATCH_HOURS
            Dose(entry.timestamp, entry.estimatedMg, null, hours * 60)
        }
    }

    /** A hypothetical dose, for "what if" predictions. */
    fun makeDose(type: ProductType, mg: Double, time: Long, durationH: Double? = null): Dose? =
        doses(listOf(LogEntry(type = type, estimatedMg = mg, durationH = durationH, timestamp = time))).firstOrNull()

    /** Nicotine in the body (mg) at [time] from a single dose. */
    fun amount(dose: Dose, time: Long, ke: Double): Double {
        val dt = (time - dose.time).toDouble() / MIN
        if (dt <= 0) return 0.0
        val ka = dose.ka
        if (ka == null) {
            val duration = dose.durationMin
            val rate = dose.mg / duration
            return if (dt <= duration) {
                rate / ke * (1 - exp(-ke * dt))
            } else {
                rate / ke * (1 - exp(-ke * duration)) * exp(-ke * (dt - duration))
            }
        }
        if (abs(ka - ke) < 1e-9) return dose.mg * ka * dt * exp(-ka * dt)
        return dose.mg * (ka / (ka - ke)) * (exp(-ke * dt) - exp(-ka * dt))
    }

    private fun totalAmount(doses: List<Dose>, time: Long, ke: Double): Double {
        // Ignore doses more than 14 half-lives past the end of their input.
        val tail = 14 * LN2 / ke * MIN
        var sum = 0.0
        for (dose in doses) {
            val elapsed = (time - dose.time).toDouble()
            if (elapsed <= 0 || elapsed > dose.durationMin * MIN + tail) continue
            sum += amount(dose, time, ke)
        }
        return sum
    }

    // ---- Levels ----

    /** Estimated plasma nicotine in ng/mL. */
    fun nicotineLevel(doses: List<Dose>, time: Long, profile: Profile): Double =
        totalAmount(doses, time, profile.ke) / (NICOTINE_VD_L_PER_KG * profile.weightKg) * 1000 * profile.scale

    fun series(doses: List<Dose>, from: Long, to: Long, stepMin: Double, profile: Profile): List<LevelPoint> {
        val out = ArrayList<LevelPoint>()
        val step = (stepMin * MIN).toLong()
        var t = from
        while (t <= to) {
            out.add(LevelPoint(t, nicotineLevel(doses, t, profile)))
            t += step
        }
        return out
    }

    /** Estimated plasma cotinine in ng/mL, by integrating formation from nicotine. */
    fun cotinineLevel(doses: List<Dose>, time: Long, profile: Profile): Double {
        val earliest = doses.minOfOrNull { it.time } ?: return 0.0
        val kc = LN2 / COTININE_HALF_LIFE_MIN
        val step = 5.0
        var t = maxOf(earliest, time - 10 * 24 * HOUR)
        if (t >= time) return 0.0
        val decay = exp(-kc * step)
        val gain = (1 - decay) / kc
        var cot = 0.0 // mg of cotinine in the body
        while (t < time) {
            val h = min(step, (time - t).toDouble() / MIN)
            val nic = totalAmount(doses, t + (h * MIN / 2).toLong(), profile.ke)
            val formation = COTININE_FRACTION * COTININE_MW_RATIO * profile.ke * nic // mg per minute
            cot = if (h == step) {
                cot * decay + formation * gain
            } else {
                cot * exp(-kc * h) + formation * (1 - exp(-kc * h)) / kc
            }
            t += (step * MIN).toLong()
        }
        return cot / (COTININE_VD_L_PER_KG * profile.weightKg) * 1000 * profile.scale
    }

    /** Highest level between two times, and when it happens. */
    fun peak(doses: List<Dose>, from: Long, to: Long, profile: Profile, stepMin: Double = 2.0): LevelPoint {
        var best = LevelPoint(from, 0.0)
        val step = (stepMin * MIN).toLong()
        var t = from
        while (t <= to) {
            val level = nicotineLevel(doses, t, profile)
            if (level > best.level) best = LevelPoint(t, level)
            t += step
        }
        return best
    }

    /** Headline numbers for the dashboard. */
    fun summarize(doses: List<Dose>, now: Long, dayStart: Long, profile: Profile): LevelSummary {
        val current = nicotineLevel(doses, now, profile)
        val soon = nicotineLevel(doses, now + 5 * MIN, profile)
        val trend = when {
            soon - current > 0.05 -> Trend.RISING
            current - soon > 0.05 -> Trend.FALLING
            else -> Trend.STEADY
        }
        var best = peak(doses, dayStart, now, profile)
        if (current >= best.level) best = LevelPoint(now, current)

        var clearAt: Long? = null
        var t = now
        while (t <= now + 72 * HOUR) {
            if (nicotineLevel(doses, t, profile) >= CLEAR_THRESHOLD) clearAt = t + 5 * MIN
            t += 5 * MIN
        }
        return LevelSummary(current, trend, best, clearAt)
    }

    // ---- Target range and planning ----

    /** Minutes spent below, inside and above a range between two times. */
    fun timeInRange(
        doses: List<Dose>, from: Long, to: Long, floor: Double, ceiling: Double,
        profile: Profile, stepMin: Double = 5.0,
    ): RangeTime {
        var below = 0.0
        var inside = 0.0
        var above = 0.0
        val step = (stepMin * MIN).toLong()
        var t = from
        while (t < to) {
            val level = nicotineLevel(doses, t, profile)
            val span = min(stepMin, (to - t).toDouble() / MIN)
            when {
                level < floor -> below += span
                level > ceiling -> above += span
                else -> inside += span
            }
            t += step
        }
        return RangeTime(below, inside, above)
    }

    /**
     * When the level next falls below [floor]. Returns [now] if already below,
     * or null if it stays at or above the floor for the next 48 hours.
     */
    fun dropsBelow(doses: List<Dose>, floor: Double, now: Long, profile: Profile): Long? {
        var t = now
        while (t <= now + 48 * HOUR) {
            if (nicotineLevel(doses, t, profile) < floor) return t
            t += 2 * MIN
        }
        return null
    }

    /**
     * Latest time at or after [now] that a dose can be taken while the level stays
     * under [limit] from bedtime through the following two hours. Null if no time works.
     */
    fun latestDoseTime(
        doses: List<Dose>, type: ProductType, mg: Double, now: Long, bedtime: Long,
        limit: Double, profile: Profile,
    ): Long? {
        fun peakAfterBed(list: List<Dose>) = peak(list, bedtime, bedtime + 2 * HOUR, profile, 10.0).level
        if (bedtime <= now || peakAfterBed(doses) >= limit) return null
        var t = bedtime
        while (t >= now) {
            val extra = makeDose(type, mg, t)
            if (extra != null && peakAfterBed(doses + extra) < limit) return t
            t -= 5 * MIN
        }
        return null
    }

    /** Peak estimated level for each day starting at the given times. */
    fun dailyPeaks(doses: List<Dose>, dayStarts: List<Long>, profile: Profile): List<Double> = dayStarts.map { start ->
        val end = start + 24 * HOUR
        val relevant = doses.filter { it.time < end && it.time > start - 72 * HOUR }
        if (relevant.isEmpty()) 0.0 else peak(relevant, start, end, profile, 10.0).level
    }

    // ---- Calibration and patterns ----

    /**
     * Personal calibration from a blood (serum/plasma) cotinine test: the ratio of the
     * measured value to what the uncalibrated model predicts for that moment.
     */
    fun calibration(doses: List<Dose>, testTime: Long, measuredNgMl: Double, profile: Profile): CalibrationResult {
        if (measuredNgMl <= 0) return CalibrationResult.Failure("Enter the measured cotinine value")
        val modelled = cotinineLevel(doses, testTime, profile.copy(scale = 1.0))
        if (modelled < 10) {
            return CalibrationResult.Failure("Not enough logged use in the days before that test to calibrate")
        }
        val factor = measuredNgMl / modelled
        if (factor < 0.25 || factor > 4) {
            return CalibrationResult.Failure(
                "That result is too far from the estimate to calibrate — check the value, unit and your logs"
            )
        }
        return CalibrationResult.Factor((factor * 100).roundToLong() / 100.0, modelled)
    }

    /**
     * Dosing pattern: absorbed mg by hour of day, gap between doses, and the
     * estimated level at the moment each dose was taken.
     */
    fun dosingPattern(logs: List<LogEntry>, profile: Profile, zone: ZoneId = ZoneId.systemDefault()): DosingPattern {
        val valid = logs.filter { it.estimatedMg > 0 }.sortedBy { it.timestamp }
        val byHour = DoubleArray(24)
        val all = doses(valid)
        val gaps = ArrayList<Double>()
        var levelSum = 0.0
        valid.forEachIndexed { i, entry ->
            byHour[Instant.ofEpochMilli(entry.timestamp).atZone(zone).hour] += entry.estimatedMg
            levelSum += nicotineLevel(all, entry.timestamp, profile)
            if (i > 0) {
                val gap = (entry.timestamp - valid[i - 1].timestamp).toDouble() / MIN
                if (gap < 12 * 60) gaps.add(gap) // ignore overnight breaks
            }
        }
        gaps.sort()
        return DosingPattern(
            count = valid.size,
            byHour = byHour.toList(),
            medianGapMin = if (gaps.isEmpty()) null else gaps[gaps.size / 2],
            avgLevelAtDose = if (valid.isEmpty()) null else levelSum / valid.size,
        )
    }
}
