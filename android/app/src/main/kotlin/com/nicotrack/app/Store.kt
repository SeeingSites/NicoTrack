package com.nicotrack.app

import android.content.Context
import com.nicotrack.core.AppData
import com.nicotrack.core.Persistence
import com.nicotrack.core.Preset
import com.nicotrack.core.ProductType
import com.nicotrack.core.Settings
import com.nicotrack.core.Sync
import com.nicotrack.core.loggingDose
import com.nicotrack.core.normalized
import com.nicotrack.core.withSettings
import com.nicotrack.sync.DataLayer
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The app's data, shared by the screens, the widget and the alert receivers.
 * The file uses the same JSON format as the web and iPhone apps.
 */
object Store {
    private val state = MutableStateFlow(AppData())
    private var file: File? = null
    private var appContext: Context? = null

    val data: StateFlow<AppData> get() = state

    /** Load the data once per process. Safe to call from any entry point. */
    @Synchronized
    fun init(context: Context, testFile: File? = null) {
        if (file != null && testFile == null) return
        appContext = context.applicationContext
        file = testFile ?: File(context.applicationContext.filesDir, "nicotrack.json")
        state.value = Persistence.load(file!!)
    }

    @Synchronized
    fun mutate(change: (AppData) -> AppData) {
        val target = file ?: return
        // Another entry point (widget, receiver) may have written since we loaded.
        val current = Sync.merge(state.value, Persistence.load(target))
        val next = change(current).normalized()
        if (next == state.value) return
        state.value = next
        Persistence.save(next, target)
        appContext?.let { context ->
            AlertScheduler.reschedule(context, next)
            LevelWidget.refresh(context)
            DataLayer.send(context, next)
        }
    }

    /** Merge data published by the watch app. */
    @Synchronized
    fun receive(remote: AppData) {
        val target = file ?: return
        val merged = Sync.merge(state.value, remote)
        if (merged != state.value) {
            state.value = merged
            Persistence.save(merged, target)
            appContext?.let { context ->
                AlertScheduler.reschedule(context, merged)
                LevelWidget.refresh(context)
            }
        }
        // Publish anything the watch is missing.
        if (DataLayer.slice(merged) != remote) appContext?.let { DataLayer.send(it, merged) }
    }

    fun updateSettings(change: (Settings) -> Settings) =
        mutate { it.withSettings(System.currentTimeMillis(), change) }

    /** Replace everything, for restore and clear. */
    fun replaceAll(newData: AppData) {
        val target = file ?: return
        val next = newData.copy(settingsModified = System.currentTimeMillis()).normalized()
        synchronized(this) {
            state.value = next
            Persistence.save(next, target)
        }
        appContext?.let { context ->
            AlertScheduler.reschedule(context, next)
            LevelWidget.refresh(context)
            DataLayer.send(context, next)
        }
    }

    /** Sample data for UI tests and screenshots. */
    fun sampleData(now: Long = System.currentTimeMillis()): AppData {
        val hour = 3_600_000L
        val preset = Preset(name = "Zyn 6 mg", type = ProductType.POUCH, strength = 6.0, mg = 2.7, price = 0.5)
        val bedHour = Instant.ofEpochMilli(now + 5 * hour).atZone(ZoneId.systemDefault()).hour
        var data = AppData(
            settings = Settings(
                weightKg = 80.0, zoneMin = 8.0, zoneMax = 18.0, sleepLimit = 5.0,
                bedtime = String.format(Locale.US, "%02d:00", bedHour), presets = listOf(preset),
            ),
            settingsModified = now,
        )
        for (hoursAgo in listOf(11.0, 9.0, 7.0, 5.0, 3.2, 1.5, 0.4)) {
            data = data.loggingDose(ProductType.POUCH, preset, time = now - (hoursAgo * hour).toLong())
        }
        for (day in 1 until 25) {
            for (k in 0 until 3 + day % 4) {
                data = data.loggingDose(ProductType.POUCH, preset, time = now - ((day * 24 + k * 2.5) * hour).toLong())
            }
        }
        return data
    }
}

object Fmt {
    private val timeFormat = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
    private val dateTimeFormat = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
    private val dayFormat = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)

    private fun zoned(millis: Long) = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())

    fun level(value: Double): String = String.format(Locale.US, "%.1f", value)

    /** Up to three decimal places, so a single puff (0.006–0.1 mg) does not display as 0. */
    fun mg(value: Double): String {
        val text = String.format(Locale.US, "%.3f", value).trimEnd('0').trimEnd('.')
        return if (text == "-0" || text == "-") "0" else text
    }

    /** A number for an input field: up to two decimals, no trailing zeros. */
    fun plain(value: Double): String =
        String.format(Locale.US, "%.2f", value).trimEnd('0').trimEnd('.')

    fun money(value: Double): String = String.format(Locale.US, "%.2f", value)

    fun time(millis: Long): String = zoned(millis).format(timeFormat)

    fun dateTime(millis: Long): String = zoned(millis).format(dateTimeFormat)

    fun day(millis: Long): String = zoned(millis).format(dayFormat)

    /** Clock time, with the weekday when it is not today. */
    fun whenText(millis: Long, now: Long = System.currentTimeMillis()): String {
        val date = zoned(millis)
        if (date.toLocalDate() == zoned(now).toLocalDate()) return time(millis)
        return date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()) + " " + time(millis)
    }

    /** "puffs" at 2, "puff" at exactly 1. The stored unit stays plural. */
    fun units(unit: String, quantity: Double): String {
        if (kotlin.math.abs(quantity - 1.0) < 0.000_001 && unit.length > 1 && unit.endsWith("s")) {
            return unit.dropLast(1)
        }
        return unit
    }

    /** Short age of a dose: "just now", "12 min ago", "3 h ago", otherwise a clock time. */
    fun ago(millis: Long, now: Long = System.currentTimeMillis()): String {
        val seconds = (now - millis) / 1000
        if (seconds < 45) return "just now"
        val minutes = seconds / 60
        if (minutes < 60) return "${maxOf(1, minutes)} min ago"
        val hours = minutes / 60
        if (hours < 24) return "$hours h ago"
        return whenText(millis, now)
    }

    fun duration(minutes: Double): String {
        val m = minutes.roundToInt()
        return when {
            m < 60 -> "$m min"
            m % 60 == 0 -> "${m / 60} h"
            else -> "${m / 60} h ${m % 60} min"
        }
    }
}
