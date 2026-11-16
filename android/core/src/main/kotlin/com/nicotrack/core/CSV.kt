package com.nicotrack.core

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.round
import kotlin.math.roundToInt

private val CSV_HEADER = "id,timestamp,type,label,quantity,strength_mg,estimated_mg,duration_h,cost,craving,mood,notes"

private val TIMESTAMP_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)

private fun formatDouble(d: Double): String {
    if (d.isNaN() || d.isInfinite()) return ""
    if (d == d.toLong().toDouble()) {
        return d.toLong().toString()
    }
    return d.toString()
}

private fun formatInt(i: Int): String {
    return i.toString()
}

private fun quoteIfNeeded(s: String): String {
    if (s.contains(',') || s.contains('"') || s.contains('\n') || s.contains('\r')) {
        return "\"" + s.replace("\"", "\"\"") + "\""
    }
    return s
}

private fun formatCell(value: String?): String {
    if (value == null) return ""
    return quoteIfNeeded(value)
}

private fun formatCell(value: Double?): String {
    if (value == null) return ""
    return formatDouble(value)
}

private fun formatCell(value: Int?): String {
    if (value == null) return ""
    return formatInt(value)
}

private fun formatCell(value: Long?): String {
    if (value == null) return ""
    return formatDouble(value.toDouble())
}

private fun formatTimestamp(millis: Long): String {
    return TIMESTAMP_FORMATTER.format(Instant.ofEpochMilli(millis))
}

private fun parseDoubleOrNull(s: String): Double? {
    val trimmed = s.trim()
    if (trimmed.isEmpty()) return null
    return try {
        val d = trimmed.toDouble()
        if (d.isNaN() || d.isInfinite()) null else d
    } catch (e: Exception) {
        null
    }
}

private fun parseIntOrNull(s: String): Int? {
    val trimmed = s.trim()
    if (trimmed.isEmpty()) return null
    return try {
        val d = trimmed.toDouble()
        if (d.isNaN() || d.isInfinite()) null else round(d).toInt()
    } catch (e: Exception) {
        null
    }
}

private fun parseTimestamp(s: String): Long? {
    val trimmed = s.trim()
    if (trimmed.isEmpty()) return null
    return try {
        val instant = Instant.parse(trimmed)
        instant.toEpochMilli()
    } catch (e: Exception) {
        null
    }
}

private fun parseProductType(s: String): ProductType {
    val trimmed = s.trim()
    return ProductType.fromKey(trimmed)
}

private fun parseId(s: String): String {
    val trimmed = s.trim()
    if (trimmed.matches(Regex("^[A-Za-z0-9_-]{1,40}$"))) {
        return trimmed
    }
    return newEntryId()
}

private fun parseLabel(s: String): String {
    return s.trim().take(40)
}

private fun parseMood(s: String): String {
    return s.trim()
}

private fun parseNotes(s: String): String {
    return s.trim()
}

private fun parseQuantity(s: String): Double {
    val d = parseDoubleOrNull(s)
    // A blank or zero quantity is one dose. Negative quantities are kept.
    if (d == null || d == 0.0) return 1.0
    return d
}

private fun parseStrength(s: String): Double? {
    return parseDoubleOrNull(s)
}

private fun parseCost(s: String): Double? {
    return parseDoubleOrNull(s)
}

private fun parseCraving(s: String): Int? {
    val d = parseDoubleOrNull(s)
    if (d == null) return null
    // Same half-up rule as web Math.round. kotlin.math.round is half-to-even.
    val rounded = d.roundToInt()
    return when {
        rounded < 1 -> 1
        rounded > 10 -> 10
        else -> rounded
    }
}

private fun parseDurationH(s: String, type: ProductType): Double? {
    if (type != ProductType.PATCH) return null
    val d = parseDoubleOrNull(s)
    if (d == null || d == 0.0) return Products.DEFAULT_PATCH_HOURS
    return d
}

private fun parseEstimatedMg(s: String, type: ProductType, quantity: Double, strength: Double?): Double {
    val parsed = parseDoubleOrNull(s)
    if (parsed != null && parsed >= 0.0) {
        return parsed
    }
    return Products.estimateAbsorbedMg(type, quantity, strength)
}

private fun parseRow(cells: List<String>, headerMap: Map<String, Int>): LogEntry? {
    if (cells.all { it.trim().isEmpty() }) return null

    val idIdx = headerMap["id"]
    val timestampIdx = headerMap["timestamp"] ?: return null
    val typeIdx = headerMap["type"] ?: return null
    val labelIdx = headerMap["label"]
    val quantityIdx = headerMap["quantity"]
    val strengthIdx = headerMap["strength_mg"]
    val estimatedMgIdx = headerMap["estimated_mg"]
    val durationHIdx = headerMap["duration_h"]
    val costIdx = headerMap["cost"]
    val cravingIdx = headerMap["craving"]
    val moodIdx = headerMap["mood"]
    val notesIdx = headerMap["notes"]

    val timestampStr = cells.getOrNull(timestampIdx)?.trim() ?: return null
    val timestamp = parseTimestamp(timestampStr) ?: return null

    val typeStr = cells.getOrNull(typeIdx)?.trim() ?: ""
    val type = parseProductType(typeStr)

    val quantity = if (quantityIdx != null) parseQuantity(cells.getOrNull(quantityIdx)?.trim() ?: "") else 1.0
    val strength = if (strengthIdx != null) parseStrength(cells.getOrNull(strengthIdx)?.trim() ?: "") else null
    val estimatedMg = if (estimatedMgIdx != null) {
        parseEstimatedMg(cells.getOrNull(estimatedMgIdx)?.trim() ?: "", type, quantity, strength)
    } else {
        Products.estimateAbsorbedMg(type, quantity, strength)
    }
    val durationH = parseDurationH(if (durationHIdx != null) cells.getOrNull(durationHIdx)?.trim() ?: "" else "", type)
    val cost = if (costIdx != null) parseCost(cells.getOrNull(costIdx)?.trim() ?: "") else null
    val craving = if (cravingIdx != null) parseCraving(cells.getOrNull(cravingIdx)?.trim() ?: "") else null
    val label = if (labelIdx != null) parseLabel(cells.getOrNull(labelIdx)?.trim() ?: "") else ""
    val mood = if (moodIdx != null) parseMood(cells.getOrNull(moodIdx)?.trim() ?: "") else ""
    val notes = if (notesIdx != null) parseNotes(cells.getOrNull(notesIdx)?.trim() ?: "") else ""
    val id = if (idIdx != null) parseId(cells.getOrNull(idIdx) ?: "") else newEntryId()

    return LogEntry(
        id = id,
        type = type,
        label = label,
        quantity = quantity,
        strength = strength,
        estimatedMg = estimatedMg,
        durationH = durationH,
        cost = cost,
        craving = craving,
        mood = mood,
        notes = notes,
        timestamp = timestamp,
        modified = null
    )
}

private fun parseCsvCells(line: String): List<String> {
    val cells = mutableListOf<String>()
    var i = 0
    val len = line.length
    while (i < len) {
        if (line[i] == '"') {
            i++
            val sb = StringBuilder()
            while (i < len) {
                if (line[i] == '"') {
                    if (i + 1 < len && line[i + 1] == '"') {
                        sb.append('"')
                        i += 2
                    } else {
                        i++
                        break
                    }
                } else {
                    sb.append(line[i])
                    i++
                }
            }
            cells.add(sb.toString())
            if (i < len && line[i] == ',') {
                i++
            }
        } else {
            val start = i
            while (i < len && line[i] != ',') {
                i++
            }
            cells.add(line.substring(start, i))
            if (i < len && line[i] == ',') {
                i++
            }
        }
    }
    return cells
}

private fun splitLines(text: String): List<String> {
    val lines = mutableListOf<String>()
    var current = StringBuilder()
    var inQuotes = false
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (c == '"') {
            inQuotes = !inQuotes
            current.append(c)
            i++
        } else if (!inQuotes && (c == '\n' || c == '\r')) {
            if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') {
                i++
            }
            lines.add(current.toString())
            current = StringBuilder()
            i++
        } else {
            current.append(c)
            i++
        }
    }
    if (current.isNotEmpty()) {
        lines.add(current.toString())
    }
    return lines
}

data class CSVImport(val recognized: Boolean, val entries: List<LogEntry>)

object CSV {
    fun export(logs: List<LogEntry>): String {
        if (logs.isEmpty()) return CSV_HEADER

        val rows = mutableListOf<String>()
        rows.add(CSV_HEADER)

        for (log in logs) {
            val cells = mutableListOf<String>()
            cells.add(quoteIfNeeded(log.id))
            cells.add(quoteIfNeeded(formatTimestamp(log.timestamp)))
            cells.add(quoteIfNeeded(log.type.key))
            cells.add(quoteIfNeeded(log.label))
            cells.add(quoteIfNeeded(formatDouble(log.quantity)))
            cells.add(quoteIfNeeded(formatCell(log.strength)))
            cells.add(quoteIfNeeded(formatDouble(log.estimatedMg)))
            cells.add(quoteIfNeeded(formatCell(log.durationH)))
            cells.add(quoteIfNeeded(formatCell(log.cost)))
            cells.add(quoteIfNeeded(formatCell(log.craving)))
            cells.add(quoteIfNeeded(log.mood))
            cells.add(quoteIfNeeded(log.notes))
            rows.add(cells.joinToString(","))
        }

        return rows.joinToString("\n")
    }

    fun importLogs(text: String): CSVImport {
        var input = text
        if (input.startsWith("\uFEFF")) {
            input = input.substring(1)
        }

        val lines = splitLines(input)
        // Blank and comma-only rows are not a header. The web parser drops them.
        val headerIndex = lines.indexOfFirst { line ->
            line.isNotEmpty() && parseCsvCells(line).any { it.trim().isNotEmpty() }
        }
        if (headerIndex < 0) {
            return CSVImport(false, emptyList())
        }

        val headerLine = lines[headerIndex]
        val headerCells = parseCsvCells(headerLine)
        if (headerCells.isEmpty()) {
            return CSVImport(false, emptyList())
        }

        val headerMap = mutableMapOf<String, Int>()
        for ((idx, cell) in headerCells.withIndex()) {
            val key = cell.trim().lowercase()
            if (!headerMap.containsKey(key)) {
                headerMap[key] = idx
            }
        }

        if (!headerMap.containsKey("timestamp") || !headerMap.containsKey("type")) {
            return CSVImport(false, emptyList())
        }

        val entries = mutableListOf<LogEntry>()
        for (i in headerIndex + 1 until lines.size) {
            val line = lines[i]
            if (line.isEmpty()) continue
            val cells = parseCsvCells(line)
            if (cells.all { it.trim().isEmpty() }) continue

            val entry = parseRow(cells, headerMap)
            if (entry != null) {
                entries.add(entry)
            }
        }

        return CSVImport(true, entries)
    }

    fun merge(data: AppData, incoming: List<LogEntry>): Pair<AppData, Int> {
        val existingIds = data.logs.map { it.id }.toSet()
        val existingSignatures = data.logs.map { signature(it) }.toSet()

        val newEntries = mutableListOf<LogEntry>()
        val seenIds = mutableSetOf<String>()
        val seenSignatures = mutableSetOf<String>()

        for (entry in incoming) {
            val sig = signature(entry)
            if (entry.id in existingIds || entry.id in seenIds) continue
            if (sig in existingSignatures || sig in seenSignatures) continue

            seenIds.add(entry.id)
            seenSignatures.add(sig)
            newEntries.add(entry)
        }

        val addedIds = newEntries.map { it.id }.toSet()
        val newData = data.copy(
            logs = data.logs + newEntries,
            deletedIds = data.deletedIds.filter { it !in addedIds },
        )
        return Pair(newData, newEntries.size)
    }

    private fun signature(entry: LogEntry): String {
        return "${entry.timestamp}|${entry.type.key}|${entry.quantity}|${entry.estimatedMg}"
    }
}
