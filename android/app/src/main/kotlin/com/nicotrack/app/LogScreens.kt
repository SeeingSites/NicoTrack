package com.nicotrack.app

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nicotrack.core.AppData
import com.nicotrack.core.BloodModel
import com.nicotrack.core.LogEntry
import com.nicotrack.core.Preset
import com.nicotrack.core.ProductType
import com.nicotrack.core.Products
import com.nicotrack.core.activeDoses
import com.nicotrack.core.lastEntry
import com.nicotrack.core.loggingDose
import com.nicotrack.core.updating
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

/** "If taken now" prediction shared by the quick log and the detailed form. */
fun predictionText(data: AppData, type: ProductType, mg: Double, durationH: Double?, now: Long): String? {
    if (mg <= 0) return null
    val extra = BloodModel.makeDose(type, mg, now, durationH) ?: return null
    val horizon = if (type.isPatch) 30 else 3
    val peak = BloodModel.peak(
        data.activeDoses(now) + extra, now, now + horizon * 3_600_000L, data.settings.profile,
        if (type.isPatch) 10.0 else 2.0,
    )
    val ceiling = data.settings.zoneMax
    return "If taken now: peak ~${Fmt.level(peak.level)} ng/mL around ${Fmt.whenText(peak.time, now)}" +
        if (ceiling != null && peak.level > ceiling) " — above your ceiling" else ""
}

@Composable
private fun ChoiceRow(title: String, detail: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    Card(
        colors = if (selected) {
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        } else {
            CardDefaults.cardColors()
        },
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).testTag(tag),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(title, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun QuantityRow(quantity: Double, unit: String, onChange: (Double) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { onChange(maxOf(0.5, quantity - 0.5)) }) { Text("−") }
        Text("Quantity: ${Fmt.mg(quantity)} $unit", modifier = Modifier.weight(1f))
        OutlinedButton(onClick = { onChange(minOf(40.0, quantity + 0.5)) }) { Text("+") }
    }
}

@Composable
fun QuickLogScreen(data: AppData, onClose: () -> Unit) {
    val last = remember { data.lastEntry }
    var presetId by remember { mutableStateOf(data.settings.presets.firstOrNull { it.name == last?.label }?.id) }
    var type by remember { mutableStateOf(last?.type ?: ProductType.CIGARETTE) }
    var quantity by remember { mutableDoubleStateOf(1.0) }
    val preset: Preset? = data.settings.presets.firstOrNull { it.id == presetId }
    val selectedType = preset?.type ?: type
    val mgPerUnit = preset?.mg ?: type.estPerUnit

    OverlayScaffold(
        title = "Quick Log",
        onClose = onClose,
        actions = {
            TextButton(
                onClick = {
                    Store.mutate { it.loggingDose(type, preset, quantity, System.currentTimeMillis()) }
                    onClose()
                },
                modifier = Modifier.testTag("quickSave"),
            ) { Text("Save") }
        },
    ) { modifier ->
        LazyColumn(
            modifier = modifier,
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                QuantityRow(quantity, "") { quantity = it }
                val text = predictionText(
                    data, selectedType, mgPerUnit * quantity,
                    if (selectedType.isPatch) Products.DEFAULT_PATCH_HOURS else null, System.currentTimeMillis(),
                )
                if (text != null) {
                    Text(
                        text, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag("quickPrediction"),
                    )
                }
            }
            if (data.settings.presets.isNotEmpty()) {
                item { Text("My products", style = MaterialTheme.typography.titleSmall) }
                items(data.settings.presets, key = { it.id }) { item ->
                    ChoiceRow(
                        item.name, "${item.type.label} · ~${Fmt.mg(item.mg)} mg",
                        selected = presetId == item.id, tag = "preset-${item.name}",
                    ) { presetId = item.id }
                }
            }
            item { Text("Product type", style = MaterialTheme.typography.titleSmall) }
            items(ProductType.entries, key = { it.key }) { item ->
                ChoiceRow(
                    item.label, "~${Fmt.mg(item.estPerUnit)} mg",
                    selected = presetId == null && type == item, tag = "quick-${item.key}",
                ) {
                    presetId = null
                    type = item
                }
            }
        }
    }
}

/** Detailed entry form, for new entries and for editing. */
@Composable
fun EntryScreen(data: AppData, existing: LogEntry?, onClose: () -> Unit) {
    val context = LocalContext.current
    var type by remember { mutableStateOf(existing?.type ?: ProductType.CIGARETTE) }
    var quantity by remember { mutableDoubleStateOf(existing?.quantity ?: 1.0) }
    var strength by remember { mutableStateOf(existing?.strength) }
    var durationH by remember { mutableDoubleStateOf(if (existing?.durationH == 16.0) 16.0 else 24.0) }
    var estimatedMg by remember {
        mutableStateOf<Double?>(existing?.estimatedMg ?: ProductType.CIGARETTE.estPerUnit)
    }
    var craving by remember { mutableFloatStateOf((existing?.craving ?: 5).toFloat()) }
    var mood by remember { mutableStateOf(existing?.mood ?: "") }
    var notes by remember { mutableStateOf(existing?.notes ?: "") }
    var time by remember { mutableLongStateOf(existing?.timestamp ?: System.currentTimeMillis()) }
    val moods = listOf("", "calm", "stressed", "anxious", "focused", "tired", "good", "neutral")

    fun estimate() {
        estimatedMg = Products.estimateAbsorbedMg(type, quantity, strength)
    }

    fun save() {
        val base = existing ?: LogEntry(type = type, estimatedMg = 0.0, timestamp = time)
        val entry = base.copy(
            type = type,
            label = if (base.type == type) base.label else "",
            quantity = quantity,
            strength = strength,
            estimatedMg = maxOf(0.0, estimatedMg ?: 0.0),
            durationH = if (type.isPatch) durationH else null,
            craving = craving.roundToInt(),
            mood = mood,
            notes = notes.trim(),
            timestamp = time,
        )
        Store.mutate { it.updating(entry, System.currentTimeMillis()) }
        onClose()
    }

    OverlayScaffold(
        title = if (existing == null) "New Entry" else "Edit Entry",
        onClose = onClose,
        actions = { TextButton(onClick = { save() }, modifier = Modifier.testTag("entrySave")) { Text("Save") } },
    ) { modifier ->
        Column(
            modifier = modifier.verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Product", style = MaterialTheme.typography.titleSmall)
            for (row in ProductType.entries.chunked(3)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (item in row) {
                        if (item == type) {
                            Button(onClick = {}, modifier = Modifier.weight(1f), contentPadding = PaddingValues(4.dp)) {
                                Text(if (item == ProductType.GUM) "Gum" else item.label)
                            }
                        } else {
                            OutlinedButton(
                                onClick = { type = item; estimate() },
                                modifier = Modifier.weight(1f), contentPadding = PaddingValues(4.dp),
                            ) { Text(if (item == ProductType.GUM) "Gum" else item.label) }
                        }
                    }
                }
            }
            QuantityRow(quantity, type.unit) { quantity = it; estimate() }
            NumberField("Strength (optional)", strength, { strength = it; estimate() }, supporting = type.strengthHint)
            if (type.isPatch) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Wear time")
                    for (hours in listOf(24.0, 16.0)) {
                        if (durationH == hours) {
                            Button(onClick = {}) { Text("${hours.toInt()} hours") }
                        } else {
                            OutlinedButton(onClick = { durationH = hours }) { Text("${hours.toInt()} hours") }
                        }
                    }
                }
            }
            NumberField(
                "Absorbed nicotine (mg)", estimatedMg, { estimatedMg = it },
                supporting = "Rough estimate only — varies widely by person and product. Edit it if you know better.",
            )
            if (existing == null) {
                predictionText(data, type, estimatedMg ?: 0.0, if (type.isPatch) durationH else null, System.currentTimeMillis())
                    ?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
            }
            Text("Craving: ${craving.roundToInt()}/10")
            Slider(value = craving, onValueChange = { craving = it }, valueRange = 1f..10f, steps = 8)
            Text("Mood", style = MaterialTheme.typography.titleSmall)
            for (row in moods.chunked(4)) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (item in row) {
                        val label = if (item.isEmpty()) "—" else item
                        if (item == mood) {
                            Button(onClick = {}, modifier = Modifier.weight(1f), contentPadding = PaddingValues(2.dp)) { Text(label) }
                        } else {
                            OutlinedButton(
                                onClick = { mood = item }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(2.dp),
                            ) { Text(label) }
                        }
                    }
                }
            }
            OutlinedTextField(
                value = notes, onValueChange = { notes = it }, label = { Text("Notes") },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedButton(onClick = {
                // Date first, then time.
                val current = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault())
                DatePickerDialog(context, { _, year, month, day ->
                    TimePickerDialog(context, { _, hourOfDay, minute ->
                        time = current.withYear(year).withMonth(month + 1).withDayOfMonth(day)
                            .withHour(hourOfDay).withMinute(minute).withSecond(0).toInstant().toEpochMilli()
                    }, current.hour, current.minute, android.text.format.DateFormat.is24HourFormat(context)).show()
                }, current.year, current.monthValue - 1, current.dayOfMonth).show()
            }) { Text((if (type.isPatch) "Applied: " else "Time: ") + Fmt.dateTime(time)) }
        }
    }
}
