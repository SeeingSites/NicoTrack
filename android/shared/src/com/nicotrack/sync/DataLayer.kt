package com.nicotrack.sync

import android.content.Context
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.PutDataRequest
import com.google.android.gms.wearable.Wearable
import com.nicotrack.core.AppData
import com.nicotrack.core.Persistence
import com.nicotrack.core.recentLogs

/**
 * Keeps the phone and watch copies of the data in step over the Wear OS Data Layer.
 * Each side publishes its recent entries and settings; the other side merges them.
 * This file is compiled into both the phone app and the watch app.
 */
object DataLayer {
    const val PATH = "/nicotrack/data"
    private const val SYNC_DAYS = 14.0

    @Volatile
    private var lastSent: String? = null

    /** The part of the data that is exchanged: recent entries, settings and deletions. */
    fun slice(data: AppData, now: Long = System.currentTimeMillis()): AppData =
        data.copy(logs = data.recentLogs(SYNC_DAYS, now))

    /** Publish the data for the other device. Does nothing where Wear OS services are unavailable. */
    fun send(context: Context, data: AppData) {
        val payload = Persistence.encode(slice(data))
        if (payload == lastSent) return
        try {
            val request = PutDataRequest.create(PATH)
            request.setData(payload.toByteArray(Charsets.UTF_8))
            request.setUrgent()
            Wearable.getDataClient(context.applicationContext).putDataItem(request)
                .addOnSuccessListener { lastSent = payload }
                .addOnFailureListener { /* No Wear OS services or no paired device. */ }
        } catch (e: Exception) {
            // Google Play services is missing on this device.
        }
    }

    /** The most recent data published by another device in these events, if any. */
    fun read(events: DataEventBuffer): AppData? {
        var result: AppData? = null
        for (event in events) {
            if (event.type != DataEvent.TYPE_CHANGED || event.dataItem.uri.path != PATH) continue
            val bytes = event.dataItem.data ?: continue
            try {
                result = Persistence.decode(String(bytes, Charsets.UTF_8))
            } catch (e: Exception) {
                // Not ours, or from an incompatible version.
            }
        }
        return result
    }
}
