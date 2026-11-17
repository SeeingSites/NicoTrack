package com.nicotrack.core

import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToLong

private const val DAY_MS = 24 * 3_600_000L

/** Entries from the last [days] days (plus anything in the future). */
fun AppData.recentLogs(days: Double, now: Long): List<LogEntry> {
    val cutoff = now - (days * DAY_MS).toLong()
    return logs.filter { it.timestamp > cutoff }
}

/** Doses that can still affect nicotine or cotinine estimates. */
fun AppData.activeDoses(now: Long): List<Dose> = BloodModel.doses(recentLogs(11.0, now))

val AppData.lastEntry: LogEntry? get() = logs.maxByOrNull { it.timestamp }

fun startOfDay(time: Long, zone: ZoneId = ZoneId.systemDefault()): Long =
    Instant.ofEpochMilli(time).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()

/** Entries on the same local day as [time], newest first. */
fun AppData.logsOnDay(time: Long, zone: ZoneId = ZoneId.systemDefault()): List<LogEntry> {
    val start = startOfDay(time, zone)
    val end = startOfDay(start + 36 * 3_600_000L, zone)
    return logs.filter { it.timestamp in start until end }.sortedByDescending { it.timestamp }
}

/** Keep a stable order so equal data encodes identically everywhere. */
fun AppData.normalized(): AppData = copy(
    logs = logs.sortedWith(compareBy<LogEntry> { it.timestamp }.thenBy { it.id }),
    deletedIds = deletedIds.distinct().sorted().takeLast(500),
)

fun AppData.adding(entry: LogEntry, now: Long): AppData =
    copy(logs = logs + entry.copy(modified = now)).normalized()

fun AppData.updating(entry: LogEntry, now: Long): AppData =
    copy(logs = logs.filter { it.id != entry.id } + entry.copy(modified = now)).normalized()

fun AppData.deleting(id: String): AppData =
    copy(logs = logs.filter { it.id != id }, deletedIds = deletedIds + id).normalized()

fun AppData.withSettings(now: Long, change: (Settings) -> Settings): AppData =
    copy(settings = change(settings), settingsModified = now)

/**
 * Build an entry for a product type, a saved product, or a named catalog strength.
 * [strength] is the label value (mg/mL for a vape puff, labelled mg for a pouch).
 */
fun makeEntry(
    type: ProductType,
    preset: Preset? = null,
    quantity: Double = 1.0,
    time: Long,
    label: String = "",
    strength: Double? = null,
): LogEntry {
    val q = if (quantity > 0) quantity else 1.0
    val kind = preset?.type ?: type
    val absorbed = if (preset != null) {
        Products.round3(preset.mg * q)
    } else {
        Products.estimateAbsorbedMg(kind, q, strength)
    }
    return LogEntry(
        type = kind,
        label = preset?.name ?: label,
        quantity = q,
        strength = preset?.strength ?: strength,
        estimatedMg = absorbed,
        durationH = if (kind.isPatch) Products.DEFAULT_PATCH_HOURS else null,
        cost = preset?.price?.takeIf { it > 0 }?.let { (it * q * 100).roundToLong() / 100.0 },
        timestamp = time,
    )
}

fun AppData.loggingDose(
    type: ProductType,
    preset: Preset? = null,
    quantity: Double = 1.0,
    time: Long,
    label: String = "",
    strength: Double? = null,
): AppData = adding(makeEntry(type, preset, quantity, time, label, strength), time)

/** Log another of the most recent entry. Returns the data unchanged when there is nothing to repeat. */
fun AppData.repeatingLast(time: Long): AppData {
    val last = lastEntry ?: return this
    return adding(last.copy(id = newEntryId(), notes = "", mood = "", timestamp = time), time)
}

/** What the level will be at bedtime, and the latest time for another usual dose. */
data class SleepForecast(
    val bedtime: Long,
    val levelAtBedtime: Double,
    val limit: Double?,
    /** Name and size of the dose used for the "latest time" estimate. */
    val doseName: String,
    val doseMg: Double,
    /** Latest time for another usual dose that stays under the limit; null if none fits. */
    val latestDose: Long?,
) {
    val underLimit: Boolean get() = limit == null || levelAtBedtime < limit
}

fun AppData.sleepForecast(now: Long, zone: ZoneId = ZoneId.systemDefault()): SleepForecast? {
    val bed = settings.nextBedtime(now, zone) ?: return null
    val doses = activeDoses(now)
    val profile = settings.profile
    val atBed = BloodModel.nicotineLevel(doses, bed, profile)
    // The most recent non-patch entry stands in for the "usual dose".
    val usual = logs.filter { !it.type.isPatch && it.estimatedMg > 0 }.maxByOrNull { it.timestamp }
    val type = usual?.type ?: ProductType.CIGARETTE
    val mg = usual?.estimatedMg ?: ProductType.CIGARETTE.estPerUnit
    val limit = settings.sleepLimit
    val latest = if (limit != null && limit > 0 && atBed < limit) {
        BloodModel.latestDoseTime(doses, type, mg, now, bed, limit, profile)
    } else {
        null
    }
    return SleepForecast(bed, atBed, limit, usual?.displayName ?: type.label, mg, latest)
}

object Sync {
    /**
     * Combine two copies of the data. Entries are matched by id (the most recently
     * edited wins), deletions on either side win, and the most recently changed
     * settings win. Entries missing from one side are kept.
     */
    fun merge(local: AppData, remote: AppData): AppData {
        val deleted = (local.deletedIds + remote.deletedIds).toSet()
        val byId = LinkedHashMap<String, LogEntry>()
        local.logs.forEach { byId[it.id] = it }
        for (entry in remote.logs) {
            val existing = byId[entry.id]
            if (existing == null) {
                byId[entry.id] = entry
                continue
            }
            val a = existing.modified ?: existing.timestamp
            val b = entry.modified ?: entry.timestamp
            // Ties are broken the same way on every device so merging converges.
            if (b > a || (b == a && entry != existing && Persistence.entryJson(entry) > Persistence.entryJson(existing))) {
                byId[entry.id] = entry
            }
        }
        val localStamp = local.settingsModified ?: Long.MIN_VALUE
        val remoteStamp = remote.settingsModified ?: Long.MIN_VALUE
        val takeRemote = remoteStamp > localStamp || (
            remoteStamp == localStamp && remote.settings != local.settings &&
                Persistence.settingsJson(remote.settings) > Persistence.settingsJson(local.settings)
            )
        return AppData(
            settings = if (takeRemote) remote.settings else local.settings,
            logs = byId.values.filter { it.id !in deleted },
            deletedIds = deleted.toList(),
            settingsModified = if (takeRemote) remote.settingsModified else local.settingsModified,
        ).normalized()
    }
}
