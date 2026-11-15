package com.nicotrack.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.nicotrack.core.AppData
import com.nicotrack.core.BloodModel
import com.nicotrack.core.LogEntry
import com.nicotrack.core.ProductType
import com.nicotrack.core.startOfDay
import java.time.Instant
import java.time.ZoneId

@Composable
fun HistoryScreen(data: AppData, onEdit: (LogEntry) -> Unit) {
    var days by rememberSaveable { mutableIntStateOf(7) }
    val cutoff = if (days == 0) Long.MIN_VALUE else System.currentTimeMillis() - days * 24 * 3_600_000L
    val groups = data.logs.filter { it.timestamp >= cutoff }
        .groupBy { startOfDay(it.timestamp) }
        .toSortedMap(compareByDescending<Long> { it })

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.testTag("historyList"),
    ) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((value, label) in listOf(7 to "7 days", 30 to "30 days", 0 to "All")) {
                    if (days == value) {
                        Button(onClick = {}) { Text(label) }
                    } else {
                        OutlinedButton(onClick = { days = value }) { Text(label) }
                    }
                }
            }
        }
        if (groups.isEmpty()) {
            item { Text("No entries in this period.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        groups.forEach { (day, entries) ->
            item(key = "day-$day") {
                Text(
                    "${Fmt.day(day)} · ~${Fmt.mg(entries.sumOf { it.estimatedMg })} mg",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            items(entries.sortedByDescending { it.timestamp }, key = { it.id }) { entry ->
                EntryRow(entry, showDate = false, onClick = { onEdit(entry) })
            }
        }
    }
}

/** Numbers behind the Stats screen. */
class Stats(data: AppData, now: Long) {
    val peaks: List<Double>
    val totals: List<Double>
    val hours: List<Double>
    val types: List<Pair<ProductType, Double>>
    val insights: List<String>

    init {
        val zone = ZoneId.systemDefault()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val dayStarts = (29 downTo 0).map { today.minusDays(it.toLong()).atStartOfDay(zone).toInstant().toEpochMilli() }
        val first = dayStarts.first()
        val profile = data.settings.profile
        val inRange = data.logs.filter { it.timestamp >= first }
        val doses = BloodModel.doses(data.logs.filter { it.timestamp > first - 3 * 24 * 3_600_000L })

        peaks = BloodModel.dailyPeaks(doses, dayStarts, profile)
        val byDay = inRange.groupBy { startOfDay(it.timestamp, zone) }.mapValues { e -> e.value.sumOf { it.estimatedMg } }
        totals = dayStarts.map { byDay[it] ?: 0.0 }
        types = inRange.groupBy { it.type }.map { it.key to it.value.sumOf { e -> e.estimatedMg } }
            .sortedByDescending { it.second }
        val pattern = BloodModel.dosingPattern(inRange, profile, zone)
        hours = pattern.byHour.map { it / 30 }

        val lines = ArrayList<String>()
        val activePeaks = peaks.filter { it > 0 }
        if (activePeaks.isNotEmpty()) {
            lines.add("Average daily peak: ${Fmt.level(activePeaks.average())} ng/mL; highest: ${Fmt.level(activePeaks.max())} ng/mL")
        }
        if (data.settings.hasZone) {
            val time = BloodModel.timeInRange(
                doses, now - 7 * 24 * 3_600_000L, now, data.settings.zoneFloor, data.settings.zoneCeiling, profile, 10.0,
            )
            lines.add(
                "Time in target range, last 7 days: ${Fmt.duration(time.inRange / 7)} per day" +
                    if (data.settings.zoneMax != null) "; above ceiling ${Fmt.duration(time.above / 7)} per day" else ""
            )
        }
        pattern.medianGapMin?.let { lines.add("Typical gap between doses: ${Fmt.duration(it)}") }
        pattern.avgLevelAtDose?.let { lines.add("Average level when you dose: ${Fmt.level(it)} ng/mL") }
        val spend = inRange.sumOf { it.cost ?: 0.0 }
        if (spend > 0) lines.add("Spent on logged products, last 30 days: ${Fmt.money(spend)}")
        lines.add("Average ~${Fmt.level(totals.sum() / 30)} mg per day over the last 30 days")
        lines.add("Days with any nicotine: ${totals.count { it > 0 }} of 30")
        lines.add("Total entries: ${data.logs.size}")
        insights = lines
    }
}

@Composable
fun StatsScreen(data: AppData, now: Long) {
    val stats = remember(data, now / 600_000) { Stats(data, now) }
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.testTag("statsList"),
    ) {
        item { ChartCard("Daily peak blood level (30 days), ng/mL") { SimpleChart(stats.peaks, line = true, guide = data.settings.zoneMax) } }
        item { ChartCard("Daily absorbed nicotine (30 days), mg") { SimpleChart(stats.totals, line = false) } }
        item { ChartCard("When you dose, by hour of day (mg per day)") { SimpleChart(stats.hours, line = false) } }
        if (stats.types.isNotEmpty()) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text("By product type (30 days)", style = MaterialTheme.typography.titleSmall)
                        for ((type, mg) in stats.types) {
                            Row {
                                Text(type.label, modifier = Modifier.weight(1f))
                                Text("${Fmt.mg(mg)} mg", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
        item {
            Card(Modifier.fillMaxWidth().testTag("insights")) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Insights", style = MaterialTheme.typography.titleSmall)
                    for (line in stats.insights) Text("• $line", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun ChartCard(title: String, chart: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            chart()
        }
    }
}

/** A minimal line or bar chart of evenly spaced values, with the maximum labelled. */
@Composable
private fun SimpleChart(values: List<Double>, line: Boolean, guide: Double? = null) {
    val color = MaterialTheme.colorScheme.primary
    val guideColor = MaterialTheme.colorScheme.tertiary
    val grid = MaterialTheme.colorScheme.outlineVariant
    val top = maxOf(values.maxOrNull() ?: 0.0, guide ?: 0.0, 0.1) * 1.1
    Text("max ${Fmt.level(values.maxOrNull() ?: 0.0)}", style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    Canvas(Modifier.fillMaxWidth().height(140.dp)) {
        val slot = size.width / values.size
        fun y(v: Double) = (size.height * (1 - v / top)).toFloat()
        drawLine(grid, Offset(0f, size.height), Offset(size.width, size.height), 2f)
        if (guide != null) {
            drawLine(guideColor, Offset(0f, y(guide)), Offset(size.width, y(guide)), 2f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
        }
        if (line) {
            val path = Path()
            values.forEachIndexed { i, v ->
                val x = slot * (i + 0.5f)
                if (i == 0) path.moveTo(x, y(v)) else path.lineTo(x, y(v))
            }
            drawPath(path, color, style = Stroke(width = 2.dp.toPx()))
        } else {
            values.forEachIndexed { i, v ->
                if (v > 0) drawRect(color, Offset(slot * i + slot * 0.15f, y(v)), Size(slot * 0.7f, size.height - y(v)))
            }
        }
    }
}
