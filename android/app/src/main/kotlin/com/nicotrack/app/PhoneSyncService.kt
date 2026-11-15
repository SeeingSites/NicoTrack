package com.nicotrack.app

import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.WearableListenerService
import com.nicotrack.sync.DataLayer

/** Receives data published by the Wear OS app and merges it into the phone's data. */
class PhoneSyncService : WearableListenerService() {
    override fun onDataChanged(events: DataEventBuffer) {
        val remote = DataLayer.read(events) ?: return
        Store.init(this)
        Store.receive(remote)
    }
}
