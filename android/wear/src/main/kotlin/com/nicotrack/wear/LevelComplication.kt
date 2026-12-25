package com.nicotrack.wear

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import com.nicotrack.core.LevelGlance
import com.nicotrack.core.Settings
import com.nicotrack.core.Trend

/** The current level on a watch face; tapping it opens the app. */
class LevelComplicationService : SuspendingComplicationDataSourceService() {
    override fun getPreviewData(type: ComplicationType): ComplicationData? =
        complication(type, LevelGlance(0, 12.4, Trend.FALLING, null, null, null, null), 20f, null)

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        WearStore.init(this)
        val data = WearStore.data.value
        val glance = LevelGlance.from(data, System.currentTimeMillis())
        return complication(request.complicationType, glance, gaugeTop(data.settings), openApp(this))
    }

    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0, Intent(context, WearActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

/** The gauge runs to the ceiling of the target range, or to a typical smoker's peak without one. */
internal fun gaugeTop(settings: Settings): Float =
    settings.zoneMax?.takeIf { it > 0 }?.toFloat() ?: 30f

internal fun complication(type: ComplicationType, glance: LevelGlance, top: Float, tap: PendingIntent?): ComplicationData? {
    fun text(value: String) = PlainComplicationText.Builder(value).build()
    val number = text(level(glance.level))
    val spoken = text("Nicotine about ${level(glance.level)} nanograms per millilitre, ${trendWord(glance.trend).lowercase()}")
    return when (type) {
        ComplicationType.SHORT_TEXT ->
            ShortTextComplicationData.Builder(number, spoken).setTitle(text("ng/mL")).setTapAction(tap).build()
        ComplicationType.LONG_TEXT ->
            LongTextComplicationData.Builder(text(nextLine(glance) ?: trendWord(glance.trend)), spoken)
                .setTitle(text("${level(glance.level)} ng/mL")).setTapAction(tap).build()
        ComplicationType.RANGED_VALUE ->
            RangedValueComplicationData.Builder(glance.level.toFloat().coerceIn(0f, top), 0f, top, spoken)
                .setText(number).setTapAction(tap).build()
        else -> null
    }
}
