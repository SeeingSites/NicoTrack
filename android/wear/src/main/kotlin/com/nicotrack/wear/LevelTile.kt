package com.nicotrack.wear

import android.content.ComponentName
import android.content.Context
import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DeviceParametersBuilders.DeviceParameters
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.StateBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.protolayout.material.CompactChip
import androidx.wear.protolayout.material.Text
import androidx.wear.protolayout.material.Typography
import androidx.wear.protolayout.material.layouts.PrimaryLayout
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import com.google.common.util.concurrent.ListenableFuture
import com.nicotrack.core.AppData
import com.nicotrack.core.LevelGlance
import com.nicotrack.core.Trend
import com.nicotrack.core.repeatingLast

internal const val TEAL = 0xFF2DD4BF.toInt()
internal const val AMBER = 0xFFFBBF24.toInt()
private const val WHITE = 0xFFFFFFFF.toInt()
private const val MUTED = 0xFFB0BEC5.toInt()

private const val RESOURCES_VERSION = "1"
private const val STEP_MS = 10 * 60_000L

/** Four hours of levels, so the tile stays right while the app sleeps. */
private const val STEPS = 24

internal fun trendWord(trend: Trend): String = when (trend) {
    Trend.RISING -> "Rising"
    Trend.FALLING -> "Falling"
    Trend.STEADY -> "Steady"
}

internal fun nextLine(glance: LevelGlance): String? {
    val target = glance.dropTarget ?: return null
    val at = glance.dropsAt ?: return null
    return "Below ${mg(target)} at ${clock(at)}"
}

/** Builds the tile; apart from the service so tests can read what it shows. */
object LevelTile {
    const val LOG_AGAIN = "log-again"

    fun build(context: Context, data: AppData, device: DeviceParameters, now: Long): TileBuilders.Tile {
        val glances = LevelGlance.ahead(data, now, STEPS, STEP_MS)
        val timeline = TimelineBuilders.Timeline.Builder()
        glances.forEachIndexed { index, glance ->
            val validity = TimelineBuilders.TimeInterval.Builder().setStartMillis(if (index == 0) 0 else glance.time)
            // The last one stays up until the watch asks for a new tile.
            if (index < glances.lastIndex) validity.setEndMillis(glance.time + STEP_MS)
            timeline.addTimelineEntry(
                TimelineBuilders.TimelineEntry.Builder()
                    .setLayout(LayoutElementBuilders.Layout.Builder().setRoot(layout(context, glance, device)).build())
                    .setValidity(validity.build())
                    .build(),
            )
        }
        return TileBuilders.Tile.Builder()
            .setResourcesVersion(RESOURCES_VERSION)
            .setFreshnessIntervalMillis((STEPS - 1) * STEP_MS)
            .setTileTimeline(timeline.build())
            .build()
    }

    private fun layout(context: Context, glance: LevelGlance, device: DeviceParameters): LayoutElementBuilders.LayoutElement {
        fun line(text: String, typography: Int, color: Int) = Text.Builder(context, text)
            .setTypography(typography)
            .setColor(argb(color))
            .build()

        val column = LayoutElementBuilders.Column.Builder()
            .addContent(line(level(glance.level), Typography.TYPOGRAPHY_DISPLAY2, TEAL))
            .addContent(line("ng/mL · ${trendWord(glance.trend)}", Typography.TYPOGRAPHY_CAPTION2, MUTED))
        glance.status?.let {
            column.addContent(line(it.label, Typography.TYPOGRAPHY_CAPTION1, if (it.warning) AMBER else TEAL))
        }
        nextLine(glance)?.let { column.addContent(line(it, Typography.TYPOGRAPHY_CAPTION2, WHITE)) }

        val openApp = ModifiersBuilders.Clickable.Builder()
            .setId("open")
            .setOnClick(
                ActionBuilders.LaunchAction.Builder()
                    .setAndroidActivity(
                        ActionBuilders.AndroidActivity.Builder()
                            .setPackageName(context.packageName)
                            .setClassName(WearActivity::class.java.name)
                            .build(),
                    )
                    .build(),
            )
            .build()
        // With nothing logged yet there is nothing to repeat, so the button opens the app.
        val hasLast = glance.lastDose != null
        val chipAction = if (hasLast) {
            ModifiersBuilders.Clickable.Builder()
                .setId(LOG_AGAIN)
                .setOnClick(ActionBuilders.LoadAction.Builder().setRequestState(StateBuilders.State.Builder().build()).build())
                .build()
        } else {
            openApp
        }
        val body = PrimaryLayout.Builder(device)
            .setResponsiveContentInsetEnabled(true)
            .setPrimaryLabelTextContent(line("Nicotine (est.)", Typography.TYPOGRAPHY_CAPTION2, MUTED))
            .setContent(column.build())
            .setPrimaryChipContent(
                CompactChip.Builder(context, if (hasLast) "Log again" else "Log a dose", chipAction, device).build(),
            )
            .build()
        return LayoutElementBuilders.Box.Builder()
            .setWidth(expand())
            .setHeight(expand())
            .setModifiers(ModifiersBuilders.Modifiers.Builder().setClickable(openApp).build())
            .addContent(body)
            .build()
    }

    /** Redraw the tile and any complication after the data changes. */
    fun refresh(context: Context) {
        TileService.getUpdater(context).requestUpdate(LevelTileService::class.java)
        ComplicationDataSourceUpdateRequester
            .create(context, ComponentName(context, LevelComplicationService::class.java))
            .requestUpdateAll()
    }
}

class LevelTileService : TileService() {
    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        WearStore.init(this)
        val now = System.currentTimeMillis()
        if (requestParams.currentState.lastClickableId == LevelTile.LOG_AGAIN) WearStore.mutate { it.repeatingLast(now) }
        return done(LevelTile.build(this, WearStore.data.value, requestParams.deviceConfiguration, now))
    }

    override fun onTileResourcesRequest(
        requestParams: RequestBuilders.ResourcesRequest,
    ): ListenableFuture<ResourceBuilders.Resources> =
        done(ResourceBuilders.Resources.Builder().setVersion(RESOURCES_VERSION).build())

    private fun <T : Any> done(value: T): ListenableFuture<T> = CallbackToFutureAdapter.getFuture { completer ->
        completer.set(value)
        "NicoTrack tile"
    }
}
