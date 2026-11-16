package com.nicotrack.app

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.Button
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Column
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.nicotrack.core.AppData
import com.nicotrack.core.BloodModel
import com.nicotrack.core.Trend
import com.nicotrack.core.activeDoses
import com.nicotrack.core.lastEntry
import com.nicotrack.core.repeatingLast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** What the widget shows, worked out from the stored data. */
data class WidgetState(
    val level: Double,
    val status: String?,
    val warning: Boolean,
    val next: String?,
    val lastDose: String?,
    val trend: Trend,
) {
    companion object {
        fun from(data: AppData, now: Long): WidgetState {
            val doses = data.activeDoses(now)
            val profile = data.settings.profile
            val level = BloodModel.nicotineLevel(doses, now, profile)
            val soon = BloodModel.nicotineLevel(doses, now + 5 * 60_000L, profile)
            val trend = when {
                soon - level > 0.05 -> Trend.RISING
                level - soon > 0.05 -> Trend.FALLING
                else -> Trend.STEADY
            }
            val floor = data.settings.zoneFloor
            var status: String? = null
            var warning = false
            if (data.settings.hasZone) {
                when {
                    level > data.settings.zoneCeiling -> { status = "Above ceiling"; warning = true }
                    level < floor -> { status = "Below range"; warning = true }
                    else -> status = "In range"
                }
            }
            var next: String? = null
            if (floor > 0 && level >= floor) {
                BloodModel.dropsBelow(doses, floor, now, profile)?.let { next = "Below ${Fmt.mg(floor)} at ${Fmt.time(it)}" }
            } else if (level >= 1) {
                BloodModel.dropsBelow(doses, 1.0, now, profile)?.let { next = "Below 1 at ${Fmt.time(it)}" }
            }
            return WidgetState(level, status, warning, next, data.lastEntry?.displayName, trend)
        }
    }
}

class LevelWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        Store.init(context)
        val state = WidgetState.from(Store.data.value, System.currentTimeMillis())
        provideContent { Content(state) }
    }

    @Composable
    private fun Content(state: WidgetState) {
        val muted = ColorProvider(Color(0xFF64748B))
        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(Color.White)
                .padding(12.dp)
                .clickable(actionStartActivity<MainActivity>()),
        ) {
            Text("Nicotine", style = TextStyle(color = muted, fontSize = 12.sp))
            Text(
                "${Fmt.level(state.level)} ng/mL",
                style = TextStyle(color = ColorProvider(Color(0xFF0F766E)), fontSize = 22.sp, fontWeight = FontWeight.Bold),
            )
            Text(
                when (state.trend) {
                    Trend.RISING -> "Rising"
                    Trend.FALLING -> "Falling"
                    Trend.STEADY -> "Steady"
                },
                style = TextStyle(color = muted, fontSize = 12.sp),
            )
            if (state.status != null) {
                Text(
                    state.status,
                    style = TextStyle(
                        color = ColorProvider(if (state.warning) Color(0xFFB45309) else Color(0xFF0F766E)),
                        fontSize = 12.sp, fontWeight = FontWeight.Medium,
                    ),
                )
            }
            if (state.next != null) {
                Text(state.next, style = TextStyle(color = muted, fontSize = 11.sp))
            }
            if (state.lastDose != null) {
                Spacer(GlanceModifier.height(6.dp))
                Button(text = "Log ${state.lastDose} again", onClick = actionRunCallback<LogAgainAction>())
            }
        }
    }

    companion object {
        /** Redraw every placed widget after the data changes. */
        fun refresh(context: Context) {
            val app = context.applicationContext
            CoroutineScope(Dispatchers.Default).launch {
                try {
                    LevelWidget().updateAll(app)
                } catch (e: Exception) {
                    // No widgets placed, or the host is not ready.
                }
            }
        }
    }
}

class LogAgainAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        Store.init(context)
        Store.mutate { it.repeatingLast(System.currentTimeMillis()) }
        LevelWidget().updateAll(context)
    }
}

class LevelWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = LevelWidget()
}
