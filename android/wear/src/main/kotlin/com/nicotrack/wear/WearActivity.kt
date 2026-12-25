package com.nicotrack.wear

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.nicotrack.core.AppData
import com.nicotrack.core.BloodModel
import com.nicotrack.core.ProductType
import com.nicotrack.core.Products
import com.nicotrack.core.activeDoses
import com.nicotrack.core.deleting
import com.nicotrack.core.lastEntry
import com.nicotrack.core.loggingDose
import com.nicotrack.core.logsOnDay
import com.nicotrack.core.repeatingLast
import com.nicotrack.sync.DataLayer
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlinx.coroutines.delay

private val Teal = Color(0xFF2DD4BF)
private val Amber = Color(0xFFFBBF24)
private val Red = Color(0xFFF87171)

class WearActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // UI tests pass these extras to work on throwaway data.
        if (intent.getBooleanExtra(EXTRA_UI_TEST, false)) {
            WearStore.init(this, testFile = File(cacheDir, "nicotrack-uitest-${System.nanoTime()}.json"))
            if (intent.getBooleanExtra(EXTRA_SEED, false)) WearStore.replaceAll(WearStore.sampleData())
        } else {
            WearStore.init(this)
            // Let the phone know what the watch has, and prompt it to answer.
            DataLayer.send(this, WearStore.data.value)
        }
        setContent { MaterialTheme { WearApp() } }
    }

    companion object {
        const val EXTRA_UI_TEST = "uitest"
        const val EXTRA_SEED = "seed"
    }
}

internal fun level(value: Double) = String.format(Locale.US, "%.1f", value)

internal fun mg(value: Double): String {
    val text = String.format(Locale.US, "%.3f", value).trimEnd('0').trimEnd('.')
    return if (text == "-0" || text == "-") "0" else text
}

private fun ago(millis: Long, now: Long): String {
    val seconds = (now - millis) / 1000
    if (seconds < 45) return "just now"
    val minutes = seconds / 60
    if (minutes < 60) return "${maxOf(1, minutes)} min ago"
    val hours = minutes / 60
    if (hours < 24) return "$hours h ago"
    return clock(millis)
}

internal fun clock(millis: Long): String =
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))

@Composable
fun WearApp() {
    val data by WearStore.data.collectAsStateWithLifecycle()
    // Levels change with time even when nothing is logged.
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            tick++
        }
    }
    val now = remember(data, tick) { System.currentTimeMillis() }
    val today = data.logsOnDay(now)
    val last = data.lastEntry

    ScalingLazyColumn(modifier = Modifier.fillMaxSize().testTag("wearList")) {
        item { LevelSummary(data, now) }
        item {
            Text(
                "${mg(today.sumOf { it.estimatedMg })} mg today · ${today.size} ${if (today.size == 1) "entry" else "entries"}",
                style = MaterialTheme.typography.caption2,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().testTag("wearSummary"),
            )
        }
        if (last != null) {
            item {
                Chip(
                    label = { Text("${last.displayName} again", maxLines = 1) },
                    onClick = { WearStore.mutate { it.repeatingLast(System.currentTimeMillis()) } },
                    colors = ChipDefaults.primaryChipColors(),
                    modifier = Modifier.fillMaxWidth().testTag("repeatLast"),
                )
            }
        }
        items(data.settings.presets, key = { "preset-${it.id}" }) { preset ->
            Chip(
                label = { Text(preset.name, maxLines = 1) },
                secondaryLabel = { Text("~${mg(preset.mg)} mg") },
                onClick = { WearStore.mutate { it.loggingDose(preset.type, preset, time = System.currentTimeMillis()) } },
                colors = ChipDefaults.secondaryChipColors(),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        items(ProductType.entries, key = { "type-${it.key}" }) { type ->
            Chip(
                label = { Text(if (type == ProductType.GUM) "Gum" else type.label, maxLines = 1) },
                secondaryLabel = {
                    Text(if (type == ProductType.VAPE) "~${mg(type.estPerUnit)} mg per puff" else "~${mg(type.estPerUnit)} mg")
                },
                onClick = { WearStore.mutate { it.loggingDose(type, time = System.currentTimeMillis()) } },
                colors = ChipDefaults.secondaryChipColors(),
                modifier = Modifier.fillMaxWidth().testTag("quick-${type.key}"),
            )
        }
        item { Text("One puff / pouch", style = MaterialTheme.typography.caption2) }
        items(
            Products.catalog.filter { it.type == ProductType.VAPE || it.type == ProductType.POUCH },
            key = { "cat-${it.name}" },
        ) { item ->
            Chip(
                label = { Text(item.name, maxLines = 1) },
                secondaryLabel = { Text("~${mg(item.absorbedMg)} mg") },
                onClick = {
                    WearStore.mutate {
                        it.loggingDose(
                            item.type, time = System.currentTimeMillis(),
                            label = item.name, strength = item.strength,
                        )
                    }
                },
                colors = ChipDefaults.secondaryChipColors(),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (today.isNotEmpty()) {
            item { Text("Today — tap to delete", style = MaterialTheme.typography.caption2) }
            items(today, key = { "entry-${it.id}" }) { entry ->
                Chip(
                    label = { Text(entry.displayName, maxLines = 1) },
                    secondaryLabel = { Text("${mg(entry.estimatedMg)} mg · ${clock(entry.timestamp)}") },
                    onClick = { WearStore.mutate { it.deleting(entry.id) } },
                    colors = ChipDefaults.childChipColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        item {
            Text(
                "Weight, target range and saved products come from the phone app.",
                style = MaterialTheme.typography.caption3,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun LevelSummary(data: AppData, now: Long) {
    val doses = data.activeDoses(now)
    val profile = data.settings.profile
    val current = BloodModel.nicotineLevel(doses, now, profile)
    val floor = data.settings.zoneFloor

    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
        Text(level(current), fontSize = 36.sp, fontWeight = FontWeight.Bold, color = Teal, modifier = Modifier.testTag("levelValue"))
        Text("ng/mL in blood (est.)", style = MaterialTheme.typography.caption2)
        val soon = BloodModel.nicotineLevel(doses, now + 5 * 60_000L, profile)
        val trend = when {
            soon - current > 0.05 -> "Rising"
            current - soon > 0.05 -> "Falling"
            else -> "Steady"
        }
        Text(trend, style = MaterialTheme.typography.caption2)
        data.lastEntry?.let { Text("Last ${ago(it.timestamp, now)}", style = MaterialTheme.typography.caption2) }
        if (data.settings.hasZone) {
            val (text, color) = when {
                current > data.settings.zoneCeiling -> "Above ceiling — hold off" to Red
                current < floor -> "Below target range" to Amber
                else -> "In target range" to Teal
            }
            Text(text, color = color, style = MaterialTheme.typography.caption1, modifier = Modifier.testTag("rangeStatus"))
        }
        val next = if (floor > 0 && current >= floor) {
            BloodModel.dropsBelow(doses, floor, now, profile)?.let { "Below ${mg(floor)} at ${clock(it)}" }
        } else if (current >= 1) {
            BloodModel.dropsBelow(doses, 1.0, now, profile)?.let { "Below 1 at ${clock(it)}" }
        } else {
            null
        }
        if (next != null) Text(next, style = MaterialTheme.typography.caption2)
    }
}
