package com.nicotrack.app

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.graphics.Color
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
private fun ChoiceRow(title: String, detail: String, type: ProductType, selected: Boolean, tag: String, onClick: () -> Unit) {
    val fill = if (selected) {
        if (isSystemInDarkTheme()) Color(0xFF12332F) else Color(0xFFF0FDFA)
    } else {
        MaterialTheme.colorScheme.surfaceContainerLowest
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = fill),
        border = if (selected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).testTag(tag),
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ProductMark(type)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun QuantityRow(
    quantity: Double,
    unit: String,
    step: Double,
    min: Double,
    max: Double,
    onChange: (Double) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { onChange((quantity - step).coerceIn(min, max)) }) { Text("−") }
        Text("Quantity: ${Fmt.mg(quantity)} ${Fmt.units(unit, quantity)}", modifier = Modifier.weight(1f))
        OutlinedButton(onClick = { onChange((quantity + step).coerceIn(min, max)) }) { Text("+") }
    }
}

private fun puffQuantity(quantity: Double) = kotlin.math.ceil(quantity).coerceIn(1.0, 40.0)

@Composable
private fun PuffCounts(quantity: Double, onPick: (Double) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (n in listOf(1.0, 5.0, 10.0)) {
            if (quantity == n) {
                Button(onClick = { onPick(n) }, modifier = Modifier.weight(1f)) { Text("${n.toInt()}") }
            } else {
                OutlinedButton(onClick = { onPick(n) }, modifier = Modifier.weight(1f)) { Text("${n.toInt()}") }
            }
        }
    }
}

@Composable
private fun catalogTag(name: String): String =
    "quick-" + name.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }.joinToString("-")

@Composable
fun QuickLogScreen(data: AppData, onClose: () -> Unit) {
    val last = remember { data.lastEntry }
    val presetMatch = data.settings.presets.firstOrNull { it.name == last?.label }
    var presetId by remember { mutableStateOf(presetMatch?.id) }
    var catalogName by remember {
        mutableStateOf(if (presetMatch != null) null else Products.catalog.firstOrNull { it.name == last?.label }?.name)
    }
    var type by remember { mutableStateOf(last?.type ?: ProductType.CIGARETTE) }
    var quantity by remember { mutableDoubleStateOf(1.0) }
    val preset: Preset? = data.settings.presets.firstOrNull { it.id == presetId }
    val catalog = Products.catalog.firstOrNull { it.name == catalogName }
    val selectedType = preset?.type ?: catalog?.type ?: type
    val doseMg = if (preset != null) {
        kotlin.math.round(preset.mg * quantity * 1000) / 1000.0
    } else {
        Products.estimateAbsorbedMg(selectedType, quantity, catalog?.strength)
    }
    val vapes = Products.catalog.filter { it.type == ProductType.VAPE }
    val pouches = Products.catalog.filter { it.type == ProductType.POUCH }

    OverlayScaffold(
        title = "Quick Log",
        onClose = onClose,
        actions = {
            TextButton(
                onClick = {
                    val amount = quantity
                    val chosen = preset
                    val item = catalog
                    val kind = type
                    Store.mutate {
                        when {
                            chosen != null -> it.loggingDose(chosen.type, chosen, amount, System.currentTimeMillis())
                            item != null -> it.loggingDose(
                                item.type, quantity = amount, time = System.currentTimeMillis(),
                                label = item.name, strength = item.strength,
                            )
                            else -> it.loggingDose(kind, quantity = amount, time = System.currentTimeMillis())
                        }
                    }
                    onClose()
                },
                modifier = Modifier.testTag("quickSave"),
            ) { Text("Save") }
        },
    ) { modifier ->
        LazyColumn(
            modifier = modifier.testTag("quickList"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                val vape = selectedType == ProductType.VAPE
                QuantityRow(
                    quantity, selectedType.unit,
                    step = if (vape) 1.0 else 0.5,
                    min = if (vape) 1.0 else 0.5,
                    max = 40.0,
                ) { quantity = it }
                if (vape) PuffCounts(quantity) { quantity = it }
                val text = predictionText(
                    data, selectedType, doseMg,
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
                        type = item.type, selected = presetId == item.id, tag = "preset-${item.name}",
                    ) {
                        presetId = item.id
                        catalogName = null
                        if (item.type == ProductType.VAPE) quantity = puffQuantity(quantity)
                    }
                }
            }
            item { Text("One puff", style = MaterialTheme.typography.titleSmall) }
            item {
                Text(
                    "Each row is a single puff at that liquid strength.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(vapes, key = { "vape-${it.name}" }) { item ->
                ChoiceRow(
                    item.name, "~${Fmt.mg(item.absorbedMg)} mg",
                    type = item.type, selected = presetId == null && catalogName == item.name, tag = catalogTag(item.name),
                ) {
                    presetId = null
                    catalogName = item.name
                    type = item.type
                    quantity = puffQuantity(quantity)
                }
            }
            item { Text("Pouches", style = MaterialTheme.typography.titleSmall) }
            item {
                Text(
                    "About 45% of the labelled milligrams.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(pouches, key = { "pouch-${it.name}" }) { item ->
                ChoiceRow(
                    item.name, "~${Fmt.mg(item.absorbedMg)} mg",
                    type = item.type, selected = presetId == null && catalogName == item.name, tag = catalogTag(item.name),
                ) {
                    presetId = null
                    catalogName = item.name
                    type = item.type
                }
            }
            item { Text("Product type", style = MaterialTheme.typography.titleSmall) }
            items(ProductType.entries, key = { it.key }) { item ->
                ChoiceRow(
                    item.label,
                    if (item == ProductType.VAPE) "~${Fmt.mg(item.estPerUnit)} mg per puff" else "~${Fmt.mg(item.estPerUnit)} mg",
                    type = item, selected = presetId == null && catalogName == null && type == item, tag = "quick-${item.key}",
                ) {
                    presetId = null
                    catalogName = null
                    type = item
                    if (item == ProductType.VAPE) quantity = puffQuantity(quantity)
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
                                onClick = {
                                    type = item
                                    if (item == ProductType.VAPE) quantity = puffQuantity(quantity)
                                    estimate()
                                },
                                modifier = Modifier.weight(1f), contentPadding = PaddingValues(4.dp),
                            ) { Text(if (item == ProductType.GUM) "Gum" else item.label) }
                        }
                    }
                }
            }
            val vape = type == ProductType.VAPE
            QuantityRow(
                quantity, type.unit,
                step = if (vape) 1.0 else 0.5,
                min = if (vape) 1.0 else 0.5,
                max = 40.0,
            ) { quantity = it; estimate() }
            if (vape) PuffCounts(quantity) { quantity = it; estimate() }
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
