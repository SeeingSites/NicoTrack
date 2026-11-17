package com.nicotrack.app

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nicotrack.core.AppData
import com.nicotrack.core.BloodModel
import com.nicotrack.core.Dose
import com.nicotrack.core.LevelPoint
import com.nicotrack.core.LevelSummary
import com.nicotrack.core.LogEntry
import com.nicotrack.core.Products
import com.nicotrack.core.SleepForecast
import com.nicotrack.core.Trend
import com.nicotrack.core.activeDoses
import com.nicotrack.core.deleting
import com.nicotrack.core.lastEntry
import com.nicotrack.core.logsOnDay
import com.nicotrack.core.repeatingLast
import com.nicotrack.core.sleepForecast
import com.nicotrack.core.startOfDay
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

@Composable
fun TodayScreen(data: AppData, now: Long, onOverlay: (Overlay) -> Unit) {
    val settings = data.settings
    val profile = settings.profile
    val doses = data.activeDoses(now)
    val summary = BloodModel.summarize(doses, now, startOfDay(now), profile)
    val today = data.logsOnDay(now)
    val totalMg = today.sumOf { it.estimatedMg }
    val last = data.lastEntry

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.testTag("todayList"),
    ) {
        // Logging is the most common action, so these come first and need no scrolling.
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onOverlay(Overlay.QuickLog) }, modifier = Modifier.testTag("quickLogButton")) {
                        Text("+ Quick Log")
                    }
                    OutlinedButton(onClick = { onOverlay(Overlay.Entry(null)) }) { Text("Detailed Log") }
                }
                if (last != null) {
                    OutlinedButton(
                        onClick = { Store.mutate { it.repeatingLast(System.currentTimeMillis()) } },
                        modifier = Modifier.testTag("repeatLastButton"),
                    ) { Text("↻ ${last.displayName} × ${Fmt.mg(last.quantity)} again") }
                }
            }
        }

        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Estimated blood nicotine", style = MaterialTheme.typography.titleMedium)
                    LevelHeader(
                        summary, now,
                        if (settings.showCotinine) BloodModel.cotinineLevel(doses, now, profile) else null,
                        data.lastEntry,
                    )
                    if (settings.hasZone) RangeLines(data, doses, now, summary.now)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (hours in listOf(12, 24, 48)) {
                            if (settings.chartHours == hours) {
                                Button(onClick = {}, contentPadding = PaddingValues(horizontal = 12.dp)) { Text("$hours h") }
                            } else {
                                OutlinedButton(
                                    onClick = { Store.updateSettings { it.copy(chartHours = hours) } },
                                    contentPadding = PaddingValues(horizontal = 12.dp),
                                ) { Text("$hours h") }
                            }
                        }
                    }
                    LevelChart(
                        doses, now, settings.chartHours, profile,
                        floor = settings.zoneFloor.takeIf { it > 0 }, ceiling = settings.zoneMax,
                    )
                    data.sleepForecast(now)?.let { SleepLines(it, now) }
                    Text(
                        (settings.scale?.let { "Calibrated to your lab test (×${Fmt.money(it)}). " } ?: "") +
                            if (settings.weightKg == null) {
                                "Estimate assumes 70 kg body weight. Set your weight in Settings for a closer figure."
                            } else {
                                "Estimate from your logged doses — not a measurement."
                            },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item {
            Column {
                Text(
                    "Today · ${today.size} ${if (today.size == 1) "entry" else "entries"} · ~${Fmt.mg(totalMg)} mg absorbed",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.testTag("todaySummary"),
                )
                val goal = settings.dailyGoal
                if (goal != null && goal > 0) {
                    Text(
                        if (totalMg > goal) "Over your daily cap of ${Fmt.mg(goal)} mg" else "Daily cap: ${Fmt.mg(goal)} mg",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (totalMg > goal) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (today.isEmpty()) {
                    Text("No entries yet today.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        items(today, key = { it.id }) { entry ->
            EntryRow(entry, showDate = false, onClick = { onOverlay(Overlay.Entry(entry)) })
        }
    }
}

@Composable
fun LevelHeader(summary: LevelSummary, now: Long, cotinine: Double?, last: LogEntry?) {
    Row(verticalAlignment = Alignment.Bottom) {
        Text(
            Fmt.level(summary.now),
            fontSize = 48.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.testTag("levelValue"),
        )
        Spacer(Modifier.width(6.dp))
        Text("ng/mL", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 10.dp))
        Spacer(Modifier.weight(1f))
        if (summary.now >= 0.05 || summary.trend != Trend.STEADY) {
            Text(
                when (summary.trend) {
                    Trend.RISING -> "▲ rising"
                    Trend.FALLING -> "▼ falling"
                    Trend.STEADY -> "steady"
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 10.dp),
            )
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Stat("Peak today", if (summary.peak.level >= 0.05) "${Fmt.level(summary.peak.level)} at ${Fmt.time(summary.peak.time)}" else "—")
        Stat("Below 1 ng/mL", summary.clearAt?.let { "~" + Fmt.whenText(it, now) } ?: "now")
        if (cotinine != null) Stat("Est. cotinine", "${cotinine.roundToInt()} ng/mL")
    }
    Text(
        if (last != null) "Last dose ${Fmt.ago(last.timestamp, now)} · ${last.displayName}" else "No doses logged yet.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun Stat(title: String, value: String) {
    Column {
        Text(title.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun RangeLines(data: AppData, doses: List<Dose>, now: Long, level: Double) {
    val floor = data.settings.zoneFloor
    val ceiling = data.settings.zoneCeiling
    val profile = data.settings.profile
    val rangeText = if (ceiling.isFinite()) "${Fmt.mg(floor)}–${Fmt.mg(ceiling)} ng/mL" else "${Fmt.mg(floor)}+ ng/mL"
    val dayStart = startOfDay(now)
    val time = BloodModel.timeInRange(doses, dayStart, now, floor, ceiling, profile)
    val elapsed = max(1.0, (now - dayStart) / 60000.0)

    Column(Modifier.testTag("rangeLines")) {
        when {
            level > ceiling -> Text(
                "Above your ceiling ($rangeText) — hold off",
                color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold,
            )
            level < floor -> Text(
                "Below your target range ($rangeText)",
                color = MaterialTheme.colorScheme.tertiary, fontWeight = FontWeight.SemiBold,
            )
            else -> Text(
                "In your target range ($rangeText)",
                color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold,
            )
        }
        Text(
            "In range today: ${Fmt.duration(time.inRange)} (${(time.inRange / elapsed * 100).roundToInt()}% of the day so far)" +
                if (time.above >= 1) ", above for ${Fmt.duration(time.above)}" else "",
            style = MaterialTheme.typography.bodyMedium,
        )
        if (floor > 0 && level >= floor) {
            val drop = BloodModel.dropsBelow(doses, floor, now, profile)
            Text(
                if (drop != null) {
                    "Drops below ${Fmt.mg(floor)} ng/mL around ${Fmt.whenText(drop, now)}"
                } else {
                    "Stays above ${Fmt.mg(floor)} ng/mL for the next 48 hours"
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
fun SleepLines(forecast: SleepForecast, now: Long) {
    val limit = forecast.limit
    var text = "At bedtime (${Fmt.whenText(forecast.bedtime, now)}): ~${Fmt.level(forecast.levelAtBedtime)} ng/mL"
    if (limit != null) {
        text += if (forecast.underLimit) " — under your ${Fmt.mg(limit)} ng/mL limit" else " — above your ${Fmt.mg(limit)} ng/mL limit"
    }
    Column {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (limit == null) FontWeight.Normal else FontWeight.SemiBold,
            color = when {
                limit == null -> MaterialTheme.colorScheme.onSurface
                forecast.underLimit -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.error
            },
        )
        if (limit != null && forecast.underLimit) {
            val name = "${forecast.doseName} (~${Fmt.mg(forecast.doseMg)} mg)"
            val latest = forecast.latestDose
            if (latest != null) {
                Text("Latest time for another $name: ${Fmt.whenText(latest, now)}", style = MaterialTheme.typography.bodyMedium)
            } else {
                Text(
                    "Another $name now would leave you above the limit at bedtime",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.tertiary,
                )
            }
        }
    }
}

/** Level over time: solid for the past, dashed for the projection, with the target range marked. */
@Composable
fun LevelChart(
    doses: List<Dose>, now: Long, hours: Int, profile: com.nicotrack.core.Profile,
    floor: Double?, ceiling: Double?,
) {
    val hourMs = 3_600_000L
    val futureH = when (hours) { 12 -> 6; 24 -> 8; else -> 12 }
    val step = if (hours > 12) 10.0 else 5.0
    val start = now - hours * hourMs
    val end = now + futureH * hourMs
    val past = BloodModel.series(doses, start, now, step, profile)
    val projected = BloodModel.series(doses, now, end, step, profile)
    val top = ceil(max(5.0, max((past + projected).maxOf { it.level }, ceiling ?: 0.0)) * 1.1)

    val lineColor = MaterialTheme.colorScheme.primary
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val bandColor = MaterialTheme.colorScheme.tertiary
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant.toArgb()

    Canvas(Modifier.fillMaxWidth().height(200.dp).testTag("levelChart")) {
        val left = 36.dp.toPx()
        val bottom = 20.dp.toPx()
        val w = size.width - left
        val h = size.height - bottom
        fun x(time: Long) = left + w * (time - start).toFloat() / (end - start).toFloat()
        fun y(level: Double) = (h * (1 - level / top)).toFloat()
        val paint = Paint().apply {
            color = labelColor
            textSize = 10.sp.toPx()
            isAntiAlias = true
        }

        // Horizontal grid with level labels.
        for (i in 0..4) {
            val value = top * i / 4
            drawLine(gridColor, Offset(left, y(value)), Offset(size.width, y(value)), 1f)
            drawContext.canvas.nativeCanvas.drawText(Fmt.mg(value), 0f, y(value) + 4.dp.toPx(), paint)
        }
        // Time labels.
        val tickEvery = hours / 4 * hourMs
        var tick = start
        while (tick <= end) {
            val label = if (tick == now) "now" else Fmt.time(tick)
            drawContext.canvas.nativeCanvas.drawText(label, x(tick) - 14.dp.toPx(), size.height - 4.dp.toPx(), paint)
            tick += tickEvery
        }

        val dashed = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
        if (floor != null) drawLine(bandColor, Offset(left, y(floor)), Offset(size.width, y(floor)), 2f, pathEffect = dashed)
        if (ceiling != null) drawLine(bandColor, Offset(left, y(ceiling)), Offset(size.width, y(ceiling)), 2f, pathEffect = dashed)
        drawLine(gridColor, Offset(x(now), 0f), Offset(x(now), h), 2f)

        fun path(points: List<LevelPoint>) = Path().apply {
            points.forEachIndexed { i, p -> if (i == 0) moveTo(x(p.time), y(p.level)) else lineTo(x(p.time), y(p.level)) }
        }
        drawPath(path(past), lineColor, style = Stroke(width = 2.dp.toPx()))
        drawPath(path(projected), lineColor, style = Stroke(width = 2.dp.toPx(), pathEffect = dashed))
    }
}

@Composable
fun EntryRow(entry: LogEntry, showDate: Boolean, onClick: () -> Unit) {
    val parts = buildList {
        add(if (showDate) Fmt.dateTime(entry.timestamp) else Fmt.time(entry.timestamp))
        if (entry.label.isNotEmpty()) add(entry.type.label)
        if (entry.type.isPatch) add("${Fmt.mg(entry.durationH ?: Products.DEFAULT_PATCH_HOURS)} h wear")
        entry.craving?.let { add("craving $it/10") }
        if (entry.mood.isNotEmpty()) add(entry.mood)
    }
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            ProductMark(entry.type)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("${entry.displayName} × ${Fmt.mg(entry.quantity)}", fontWeight = FontWeight.SemiBold)
                Text(
                    parts.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (entry.notes.isNotEmpty()) {
                    Text(entry.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text("~${Fmt.mg(entry.estimatedMg)} mg", color = MaterialTheme.colorScheme.primary)
            IconButton(onClick = { Store.mutate { it.deleting(entry.id) } }) {
                Icon(Icons.Filled.Delete, contentDescription = "Delete entry", tint = MaterialTheme.colorScheme.error)
            }
        }
    }
}

/** A flat text button used for low-emphasis actions. */
@Composable
fun LinkButton(text: String, color: Color = MaterialTheme.colorScheme.primary, onClick: () -> Unit) {
    TextButton(onClick = onClick) { Text(text, color = color) }
}
