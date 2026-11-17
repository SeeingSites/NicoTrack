package com.nicotrack.app

import android.Manifest
import android.app.TimePickerDialog
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.nicotrack.core.AppData
import com.nicotrack.core.BloodModel
import com.nicotrack.core.CSV
import com.nicotrack.core.CalibrationResult
import com.nicotrack.core.Persistence
import com.nicotrack.core.Preset
import com.nicotrack.core.ProductType
import com.nicotrack.core.Products
import com.nicotrack.core.Sync
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.Locale
import kotlin.math.roundToInt

private const val LB_PER_KG = 2.20462

@Composable
private fun Section(title: String, footer: String? = null, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
            if (footer != null) {
                Text(footer, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
fun SettingsScreen(data: AppData, onProducts: () -> Unit) {
    val context = LocalContext.current
    val settings = data.settings
    var message by remember { mutableStateOf<String?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var calTime by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var calValue by remember { mutableStateOf<Double?>(null) }

    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        Store.updateSettings { it.copy(alerts = granted) }
        if (!granted) message = "Notifications are turned off for NicoTrack in system settings."
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.openOutputStream(uri)?.use {
                    it.write(Persistence.encode(Store.data.value, prettyPrint = true).toByteArray())
                }
                message = "Backup saved."
            } catch (e: Exception) {
                message = "Could not save the backup."
            }
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                val incoming = Persistence.decode(text ?: "")
                val before = Store.data.value.logs.size
                // Entries are merged; settings and saved products come from the backup.
                val merged = Sync.merge(Store.data.value, incoming.copy(deletedIds = emptyList()))
                Store.replaceAll(merged.copy(settings = incoming.settings))
                message = "Backup restored: ${Store.data.value.logs.size - before} new entries."
            } catch (e: Exception) {
                message = "That is not a NicoTrack backup file."
            }
        }
    }
    val csvExporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.openOutputStream(uri)?.use {
                    it.write(CSV.export(Store.data.value.logs).toByteArray(Charsets.UTF_8))
                }
                message = "CSV saved."
            } catch (e: Exception) {
                message = "Could not save the CSV."
            }
        }
    }
    val csvImporter = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
                val text = Charsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString()
                val parsed = CSV.importLogs(text)
                if (!parsed.recognized) {
                    message = "That is not a NicoTrack CSV file."
                    return@rememberLauncherForActivityResult
                }
                var added = 0
                Store.mutate { current ->
                    val merged = CSV.merge(current, parsed.entries)
                    added = merged.second
                    merged.first
                }
                message = "CSV imported: $added new entries."
            } catch (e: Exception) {
                message = "That is not a NicoTrack CSV file."
            }
        }
    }

    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp).testTag("settingsList"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Section(
            "Blood level estimate",
            "70 kg and a 2 hour half-life are assumed if left empty. Half-life is typically 1–4 hours depending on the person.",
        ) {
            val shown = settings.weightKg?.let { if (settings.weightUnit == "lb") it * LB_PER_KG else it }
            NumberField("Body weight (${settings.weightUnit})", shown?.let { (it * 10).roundToInt() / 10.0 }, { value ->
                Store.updateSettings { s ->
                    val kg = value?.takeIf { it > 0 }?.let { if (s.weightUnit == "lb") it / LB_PER_KG else it }
                    when {
                        kg == null -> s.copy(weightKg = null)
                        kg in 20.0..400.0 -> s.copy(weightKg = kg)
                        else -> s
                    }
                }
            })
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (unit in listOf("kg", "lb")) {
                    if (settings.weightUnit == unit) {
                        Button(onClick = {}) { Text(unit) }
                    } else {
                        OutlinedButton(onClick = { Store.updateSettings { it.copy(weightUnit = unit) } }) { Text(unit) }
                    }
                }
            }
            NumberField("Half-life (hours)", settings.halfLifeH, { value ->
                Store.updateSettings { s ->
                    if (value == null) s.copy(halfLifeH = null) else if (value in 0.5..6.0) s.copy(halfLifeH = value) else s
                }
            })
            SwitchRow("Show estimated cotinine", settings.showCotinine) { on -> Store.updateSettings { it.copy(showCotinine = on) } }
        }

        Section(
            "Target range",
            "Optional. Shown on the chart, with time in range and when you will drop below the floor. The app does not suggest values; choose your own.",
        ) {
            NumberField("Floor (ng/mL)", settings.zoneMin, { v -> Store.updateSettings { it.copy(zoneMin = v?.takeIf { x -> x > 0 }) } })
            NumberField("Ceiling (ng/mL)", settings.zoneMax, { v -> Store.updateSettings { it.copy(zoneMax = v?.takeIf { x -> x > 0 }) } })
        }

        Section(
            "Sleep",
            "Nicotine is a stimulant. With a limit set, the app forecasts your bedtime level and the latest time for another dose.",
        ) {
            SwitchRow("Set a bedtime", settings.bedtime.isNotEmpty()) { on ->
                Store.updateSettings { it.copy(bedtime = if (on) "23:00" else "") }
            }
            if (settings.bedtime.isNotEmpty()) {
                OutlinedButton(onClick = {
                    val parts = settings.bedtime.split(":").mapNotNull { it.toIntOrNull() }
                    TimePickerDialog(context, { _, hourOfDay, minute ->
                        Store.updateSettings { it.copy(bedtime = String.format(Locale.US, "%02d:%02d", hourOfDay, minute)) }
                    }, parts.getOrElse(0) { 23 }, parts.getOrElse(1) { 0 }, android.text.format.DateFormat.is24HourFormat(context)).show()
                }) { Text("Bedtime: ${settings.bedtime}") }
                NumberField("Limit at bedtime (ng/mL)", settings.sleepLimit, { v ->
                    Store.updateSettings { it.copy(sleepLimit = v?.takeIf { x -> x > 0 }) }
                })
            }
        }

        Section(
            "Alerts and cap",
            "Alerts notify you when you drop below your range floor and 15 minutes before your last-dose time for sleep.",
        ) {
            SwitchRow("Alerts", settings.alerts) { on ->
                val needsPermission = Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
                    context, Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
                if (on && needsPermission) {
                    notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    Store.updateSettings { it.copy(alerts = on) }
                }
            }
            NumberField("Daily cap (mg absorbed)", settings.dailyGoal, { v ->
                Store.updateSettings { it.copy(dailyGoal = v?.takeIf { x -> x > 0 }) }
            })
        }

        Section("Products") {
            OutlinedButton(onClick = onProducts, modifier = Modifier.testTag("productsButton")) {
                Text("My products (${settings.presets.size})")
            }
        }

        Section(
            "Calibrate with a lab test",
            "Enter a blood (serum or plasma) cotinine result to scale the estimates to your body. It works best when the 3–4 days before the test are fully logged. Do not enter urine or saliva results.",
        ) {
            OutlinedButton(onClick = {
                val current = java.time.Instant.ofEpochMilli(calTime).atZone(java.time.ZoneId.systemDefault())
                android.app.DatePickerDialog(context, { _, year, month, day ->
                    TimePickerDialog(context, { _, hourOfDay, minute ->
                        calTime = current.withYear(year).withMonth(month + 1).withDayOfMonth(day)
                            .withHour(hourOfDay).withMinute(minute).toInstant().toEpochMilli()
                    }, current.hour, current.minute, android.text.format.DateFormat.is24HourFormat(context)).show()
                }, current.year, current.monthValue - 1, current.dayOfMonth).show()
            }) { Text("Sample taken: ${Fmt.dateTime(calTime)}") }
            NumberField("Cotinine (ng/mL)", calValue, { calValue = it })
            Button(onClick = {
                val result = BloodModel.calibration(
                    BloodModel.doses(data.logs), calTime, calValue ?: 0.0, settings.profile,
                )
                message = when (result) {
                    is CalibrationResult.Factor -> {
                        Store.updateSettings { it.copy(scale = result.factor.takeIf { f -> f != 1.0 }) }
                        "Calibrated: the model said ${result.modelled.roundToInt()} ng/mL, so estimates are now multiplied by ${Fmt.money(result.factor)}."
                    }
                    is CalibrationResult.Failure -> result.reason
                }
            }) { Text("Calibrate") }
            val scale = settings.scale
            if (scale != null) {
                LinkButton("Remove calibration (×${Fmt.money(scale)})", MaterialTheme.colorScheme.error) {
                    Store.updateSettings { it.copy(scale = null) }
                }
            }
        }

        Section(
            "Data",
            "Backups use the same file format as the NicoTrack web and iPhone apps, so data can move between them. CSV files contain log entries only, in the web app's CSV format. Everything is stored on this device only.",
        ) {
            OutlinedButton(onClick = { exporter.launch("nicotrack-backup.json") }) { Text("Export backup") }
            OutlinedButton(onClick = { importer.launch(arrayOf("application/json", "text/plain", "*/*")) }) { Text("Restore backup") }
            OutlinedButton(onClick = { csvExporter.launch("nicotrack.csv") }, modifier = Modifier.testTag("exportCSV")) { Text("Export CSV") }
            OutlinedButton(
                onClick = { csvImporter.launch(arrayOf("text/csv", "text/comma-separated-values", "text/plain", "*/*")) },
                modifier = Modifier.testTag("importCSV"),
            ) { Text("Import CSV") }
            LinkButton("Clear all data", MaterialTheme.colorScheme.error) { confirmClear = true }
        }

        Text(
            "Blood levels are calculated from your logged doses with a standard one-compartment model and population averages. They are estimates, not measurements, and real levels differ several-fold between people. For personal tracking only, not medical advice.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    message?.let { text ->
        AlertDialog(
            onDismissRequest = { message = null },
            confirmButton = { TextButton(onClick = { message = null }) { Text("OK") } },
            text = { Text(text) },
        )
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            confirmButton = {
                TextButton(onClick = {
                    Store.replaceAll(AppData(deletedIds = data.deletedIds + data.logs.map { it.id }))
                    confirmClear = false
                }) { Text("Clear all data", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
            text = { Text("Delete all entries and settings on this device?") },
        )
    }
}

@Composable
fun ProductsScreen(data: AppData, onClose: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(ProductType.POUCH) }
    var strength by remember { mutableStateOf<Double?>(null) }
    var mg by remember { mutableStateOf<Double?>(ProductType.POUCH.estPerUnit) }
    var price by remember { mutableStateOf<Double?>(null) }
    var catalogOpen by remember { mutableStateOf(false) }

    fun estimate() {
        mg = Products.estimateAbsorbedMg(type, 1.0, strength)
    }

    OverlayScaffold(title = "My products", onClose = onClose) { modifier ->
        LazyColumn(
            modifier = modifier,
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (data.settings.presets.isEmpty()) {
                item { Text("No saved products yet.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            items(data.settings.presets, key = { it.id }) { preset ->
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(preset.name)
                            Text(
                                "${preset.type.label} · ~${Fmt.mg(preset.mg)} mg absorbed" +
                                    (preset.price?.let { " · ${Fmt.money(it)} each" } ?: ""),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        LinkButton("Remove", MaterialTheme.colorScheme.error) {
                            Store.updateSettings { s -> s.copy(presets = s.presets.filter { it.id != preset.id }) }
                        }
                    }
                }
            }
            item {
                OutlinedButton(onClick = { catalogOpen = true }, modifier = Modifier.testTag("catalogButton")) {
                    Text("Add a common product")
                }
                DropdownMenu(expanded = catalogOpen, onDismissRequest = { catalogOpen = false }) {
                    for (item in Products.catalog) {
                        DropdownMenuItem(
                            text = { Text("${item.name} (~${Fmt.mg(item.absorbedMg)} mg)") },
                            onClick = {
                                catalogOpen = false
                                Store.updateSettings { s ->
                                    if (s.presets.any { it.name == item.name }) s
                                    else s.copy(presets = s.presets + Preset(name = item.name, type = item.type, strength = item.strength, mg = item.absorbedMg))
                                }
                            },
                        )
                    }
                }
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Add your own", style = MaterialTheme.typography.titleSmall)
                        OutlinedTextField(
                            value = name, onValueChange = { name = it.take(40) }, singleLine = true,
                            label = { Text("Name, e.g. Zyn Cool Mint 6") }, modifier = Modifier.fillMaxWidth(),
                        )
                        for (row in ProductType.entries.chunked(3)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                for (item in row) {
                                    val label = if (item == ProductType.GUM) "Gum" else item.label
                                    if (item == type) {
                                        Button(onClick = {}, modifier = Modifier.weight(1f), contentPadding = PaddingValues(4.dp)) { Text(label) }
                                    } else {
                                        OutlinedButton(
                                            onClick = { type = item; estimate() },
                                            modifier = Modifier.weight(1f), contentPadding = PaddingValues(4.dp),
                                        ) { Text(label) }
                                    }
                                }
                            }
                        }
                        NumberField("Strength (optional)", strength, { strength = it; estimate() }, supporting = type.strengthHint)
                        NumberField("Absorbed per unit (mg)", mg, { mg = it })
                        NumberField("Price per unit (optional)", price, { price = it })
                        Button(
                            enabled = name.isNotBlank() && (mg ?: 0.0) > 0,
                            onClick = {
                                val preset = Preset(
                                    name = name.trim(), type = type, strength = strength, mg = mg ?: 0.0,
                                    price = price?.takeIf { it > 0 },
                                )
                                Store.updateSettings { it.copy(presets = it.presets + preset) }
                                name = ""
                                strength = null
                                price = null
                            },
                        ) { Text("Add product") }
                    }
                }
            }
        }
    }
}
