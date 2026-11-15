package com.nicotrack.core

import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull

class BackupFormatException(message: String) : Exception(message)

/** Reads and writes the JSON format shared with the web and iPhone apps. */
object Persistence {
    private val iso = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)
    private val compact = Json
    private val pretty = Json { prettyPrint = true }

    private fun isoString(time: Long): String = iso.format(Instant.ofEpochMilli(time))

    private fun parseTime(value: String?): Long? = try {
        value?.let { Instant.parse(it).toEpochMilli() }
    } catch (e: Exception) {
        null
    }

    // ---- Reading helpers: anything malformed becomes null ----

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.num(key: String): Double? =
        (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.takeIf { it.isFinite() }

    private fun JsonObject.bool(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

    private fun num(value: Double?): JsonElement = if (value == null) JsonNull else JsonPrimitive(value)

    // ---- Entries ----

    private fun entryObject(e: LogEntry): JsonObject = buildJsonObject {
        put("id", JsonPrimitive(e.id))
        put("type", JsonPrimitive(e.type.key))
        put("label", JsonPrimitive(e.label))
        put("quantity", JsonPrimitive(e.quantity))
        put("strength", num(e.strength))
        put("estimatedMg", JsonPrimitive(e.estimatedMg))
        put("durationH", num(e.durationH))
        put("cost", num(e.cost))
        put("craving", if (e.craving == null) JsonNull else JsonPrimitive(e.craving))
        put("mood", JsonPrimitive(e.mood))
        put("notes", JsonPrimitive(e.notes))
        put("timestamp", JsonPrimitive(isoString(e.timestamp)))
        if (e.modified != null) put("modified", JsonPrimitive(isoString(e.modified)))
    }

    private fun readEntry(o: JsonObject): LogEntry? {
        val timestamp = parseTime(o.str("timestamp")) ?: return null
        return LogEntry(
            id = o.str("id") ?: newEntryId(),
            type = ProductType.fromKey(o.str("type")),
            label = o.str("label") ?: "",
            quantity = o.num("quantity") ?: 1.0,
            strength = o.num("strength"),
            estimatedMg = o.num("estimatedMg") ?: 0.0,
            durationH = o.num("durationH"),
            cost = o.num("cost"),
            craving = o.num("craving")?.roundToInt()?.coerceIn(1, 10),
            mood = o.str("mood") ?: "",
            notes = o.str("notes") ?: "",
            timestamp = timestamp,
            modified = parseTime(o.str("modified")),
        )
    }

    // ---- Settings ----

    private fun settingsObject(s: Settings): JsonObject = buildJsonObject {
        put("dailyGoal", num(s.dailyGoal))
        put("trackStreak", JsonPrimitive(s.trackStreak))
        put("weightKg", num(s.weightKg))
        put("weightUnit", JsonPrimitive(s.weightUnit))
        put("halfLifeH", num(s.halfLifeH))
        put("showCotinine", JsonPrimitive(s.showCotinine))
        put("zoneMin", num(s.zoneMin))
        put("zoneMax", num(s.zoneMax))
        put("bedtime", JsonPrimitive(s.bedtime))
        put("sleepLimit", num(s.sleepLimit))
        put("presets", buildJsonArray {
            s.presets.forEach { p ->
                add(buildJsonObject {
                    put("id", JsonPrimitive(p.id))
                    put("name", JsonPrimitive(p.name))
                    put("type", JsonPrimitive(p.type.key))
                    put("strength", num(p.strength))
                    put("mg", JsonPrimitive(p.mg))
                    put("price", num(p.price))
                })
            }
        })
        put("chartHours", JsonPrimitive(s.chartHours))
        put("scale", num(s.scale))
        put("alerts", JsonPrimitive(s.alerts))
    }

    private fun readSettings(o: JsonObject): Settings {
        val presets = (o["presets"] as? JsonArray).orEmpty().mapNotNull { item ->
            val p = item as? JsonObject ?: return@mapNotNull null
            val name = p.str("name") ?: return@mapNotNull null
            val mg = p.num("mg")?.takeIf { it > 0 } ?: return@mapNotNull null
            Preset(
                id = p.str("id") ?: newEntryId(),
                name = name.take(40),
                type = ProductType.fromKey(p.str("type")),
                strength = p.num("strength"),
                mg = mg,
                price = p.num("price"),
            )
        }
        return Settings(
            dailyGoal = o.num("dailyGoal"),
            trackStreak = o.bool("trackStreak") ?: true,
            weightKg = o.num("weightKg"),
            weightUnit = if (o.str("weightUnit") == "lb") "lb" else "kg",
            halfLifeH = o.num("halfLifeH"),
            showCotinine = o.bool("showCotinine") ?: true,
            zoneMin = o.num("zoneMin"),
            zoneMax = o.num("zoneMax"),
            bedtime = o.str("bedtime") ?: "",
            sleepLimit = o.num("sleepLimit"),
            presets = presets,
            chartHours = o.num("chartHours")?.toInt()?.takeIf { it in listOf(12, 24, 48) } ?: 12,
            scale = o.num("scale"),
            alerts = o.bool("alerts") ?: false,
        )
    }

    internal fun entryJson(entry: LogEntry): String = compact.encodeToString(JsonObject.serializer(), entryObject(entry))

    internal fun settingsJson(settings: Settings): String =
        compact.encodeToString(JsonObject.serializer(), settingsObject(settings))

    // ---- Whole file ----

    fun encode(data: AppData, prettyPrint: Boolean = false): String {
        val root = buildJsonObject {
            put("app", JsonPrimitive("nicotrack"))
            put("version", JsonPrimitive(1))
            put("settings", settingsObject(data.settings))
            put("logs", buildJsonArray { data.logs.forEach { add(entryObject(it)) } })
            put("deletedIDs", buildJsonArray { data.deletedIds.forEach { add(JsonPrimitive(it)) } })
            if (data.settingsModified != null) put("settingsModified", JsonPrimitive(isoString(data.settingsModified)))
        }
        return (if (prettyPrint) pretty else compact).encodeToString(JsonObject.serializer(), root)
    }

    /** Decode stored data or a backup file, including backups made by the web and iPhone apps. */
    fun decode(text: String): AppData {
        val root = try {
            compact.parseToJsonElement(text) as? JsonObject
        } catch (e: Exception) {
            null
        }
        val logs = root?.get("logs") as? JsonArray
        if (root == null || root.str("app") != "nicotrack" || logs == null) {
            throw BackupFormatException("Not a NicoTrack file")
        }
        return AppData(
            settings = (root["settings"] as? JsonObject)?.let(::readSettings) ?: Settings(),
            logs = logs.mapNotNull { (it as? JsonObject)?.let(::readEntry) },
            deletedIds = (root["deletedIDs"] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content },
            settingsModified = parseTime(root.str("settingsModified")),
        ).normalized()
    }

    fun load(file: File): AppData = try {
        if (file.exists()) decode(file.readText()) else AppData()
    } catch (e: Exception) {
        AppData()
    }

    /** Write atomically, so a crash never leaves a half-written file. */
    fun save(data: AppData, file: File) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(encode(data))
        if (!tmp.renameTo(file)) {
            file.writeText(tmp.readText())
            tmp.delete()
        }
    }
}
