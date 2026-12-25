package com.nicotrack.wear

import android.content.Context
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.WearableListenerService
import com.nicotrack.core.AppData
import com.nicotrack.core.Persistence
import com.nicotrack.core.Preset
import com.nicotrack.core.ProductType
import com.nicotrack.core.Settings
import com.nicotrack.core.Sync
import com.nicotrack.core.loggingDose
import com.nicotrack.core.normalized
import com.nicotrack.core.recentLogs
import com.nicotrack.sync.DataLayer
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The watch's copy of the data: recent entries plus the settings from the phone. */
object WearStore {
    private val state = MutableStateFlow(AppData())
    private var file: File? = null
    private var appContext: Context? = null

    val data: StateFlow<AppData> get() = state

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
        val next = change(state.value).normalized()
        if (next == state.value) return
        state.value = next
        Persistence.save(next, target)
        appContext?.let {
            DataLayer.send(it, next)
            LevelTile.refresh(it)
        }
    }

    /** Merge data published by the phone. */
    @Synchronized
    fun receive(remote: AppData) {
        val target = file ?: return
        val now = System.currentTimeMillis()
        // The phone holds the full history; the watch only needs recent entries.
        val merged = Sync.merge(state.value, remote).let { it.copy(logs = it.recentLogs(30.0, now)) }
        if (merged != state.value) {
            state.value = merged
            Persistence.save(merged, target)
            appContext?.let { LevelTile.refresh(it) }
        }
        // Publish anything the phone is missing.
        if (DataLayer.slice(merged, now) != remote) appContext?.let { DataLayer.send(it, merged) }
    }

    /** Sample data for UI tests. */
    fun sampleData(now: Long = System.currentTimeMillis()): AppData {
        val hour = 3_600_000L
        val preset = Preset(name = "Zyn 6 mg", type = ProductType.POUCH, strength = 6.0, mg = 2.7)
        var data = AppData(
            settings = Settings(weightKg = 80.0, zoneMin = 8.0, zoneMax = 18.0, presets = listOf(preset)),
            settingsModified = now,
        )
        for (hoursAgo in listOf(11.0, 9.0, 7.0, 5.0, 3.2, 1.5, 0.4)) {
            data = data.loggingDose(ProductType.POUCH, preset, time = now - (hoursAgo * hour).toLong())
        }
        return data
    }

    fun replaceAll(newData: AppData) {
        val target = file ?: return
        state.value = newData.normalized()
        Persistence.save(state.value, target)
    }
}

/** Receives data published by the phone app. */
class WearSyncService : WearableListenerService() {
    override fun onDataChanged(events: DataEventBuffer) {
        val remote = DataLayer.read(events) ?: return
        WearStore.init(this)
        WearStore.receive(remote)
    }
}
