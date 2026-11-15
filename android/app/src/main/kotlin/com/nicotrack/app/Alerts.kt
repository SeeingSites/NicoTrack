package com.nicotrack.app

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.nicotrack.core.AppData
import com.nicotrack.core.BloodModel
import com.nicotrack.core.activeDoses
import com.nicotrack.core.sleepForecast

/** Schedules alerts ahead of time with alarms, so they arrive when the app is closed. */
object AlertScheduler {
    private const val CHANNEL = "alerts"
    private const val FLOOR = 1
    private const val CUTOFF = 2
    const val EXTRA_ID = "id"
    const val EXTRA_TITLE = "title"
    const val EXTRA_BODY = "body"

    private fun pendingIntent(context: Context, id: Int, title: String = "", body: String = ""): PendingIntent {
        val intent = Intent(context, AlertReceiver::class.java)
            .putExtra(EXTRA_ID, id)
            .putExtra(EXTRA_TITLE, title)
            .putExtra(EXTRA_BODY, body)
        return PendingIntent.getBroadcast(
            context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun reschedule(context: Context, data: AppData, now: Long = System.currentTimeMillis()) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        alarms.cancel(pendingIntent(context, FLOOR))
        alarms.cancel(pendingIntent(context, CUTOFF))
        if (!data.settings.alerts) return

        val doses = data.activeDoses(now)
        val profile = data.settings.profile
        val floor = data.settings.zoneFloor
        if (floor > 0 && BloodModel.nicotineLevel(doses, now, profile) >= floor) {
            val drop = BloodModel.dropsBelow(doses, floor, now, profile)
            if (drop != null) {
                schedule(context, alarms, FLOOR, "Below your target range",
                    "Your estimated level has dropped under ${Fmt.mg(floor)} ng/mL.", drop, now)
            }
        }

        val forecast = data.sleepForecast(now)
        val latest = forecast?.latestDose
        if (forecast != null && latest != null) {
            schedule(context, alarms, CUTOFF, "Last-dose time for sleep",
                "Latest time for another ${forecast.doseName} is ${Fmt.time(latest)}.", latest - 15 * 60_000, now)
        }
    }

    private fun schedule(
        context: Context, alarms: AlarmManager, id: Int, title: String, body: String, at: Long, now: Long,
    ) {
        if (at - now < 60_000) return
        // Inexact alarms need no special permission; a few minutes' slack is fine here.
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pendingIntent(context, id, title, body))
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Level alerts", NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    fun post(context: Context, id: Int, title: String, body: String) {
        ensureChannel(context)
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_level)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(id, notification)
        } catch (e: SecurityException) {
            // Notification permission was withdrawn; nothing to show.
        }
    }
}

class AlertReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val title = intent.getStringExtra(AlertScheduler.EXTRA_TITLE).orEmpty()
        if (title.isEmpty()) return
        AlertScheduler.post(
            context, intent.getIntExtra(AlertScheduler.EXTRA_ID, 0), title,
            intent.getStringExtra(AlertScheduler.EXTRA_BODY).orEmpty(),
        )
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        Store.init(context)
        AlertScheduler.reschedule(context, Store.data.value)
    }
}
