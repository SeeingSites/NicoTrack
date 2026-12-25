package com.nicotrack.wear

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.wear.protolayout.DeviceParametersBuilders.DeviceParameters
import androidx.wear.protolayout.DeviceParametersBuilders.SCREEN_SHAPE_ROUND
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import com.nicotrack.core.AppData
import com.nicotrack.core.LevelGlance
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** What the tile and the watch-face complication hand to the watch. */
@RunWith(AndroidJUnit4::class)
class LevelTileTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val round = DeviceParameters.Builder()
        .setScreenWidthDp(192).setScreenHeightDp(192).setScreenDensity(2f)
        .setScreenShape(SCREEN_SHAPE_ROUND).build()

    private fun tileText(data: AppData, now: Long): List<String> =
        LevelTile.build(context, data, round, now).tileTimeline!!.timelineEntries.map { it.toString() }

    @Test
    fun tileFollowsTheLevelDown() {
        val now = System.currentTimeMillis()
        val data = WearStore.sampleData(now)
        val tile = LevelTile.build(context, data, round, now)
        val entries = tile.tileTimeline!!.timelineEntries
        assertEquals(24, entries.size)
        // Each entry takes over where the one before it ends, so the tile is never blank.
        entries.zipWithNext { a, b -> assertEquals(a.validity!!.endMillis, b.validity!!.startMillis) }
        val first = tileText(data, now).first()
        assertTrue(first, first.contains(level(LevelGlance.from(data, now).level)))
        assertTrue(first, first.contains("Log again"))
        assertFalse(first == tileText(data, now).last())
    }

    @Test
    fun emptyTileOffersTheApp() {
        val text = tileText(AppData(), System.currentTimeMillis()).first()
        assertTrue(text, text.contains("0.0"))
        assertTrue(text, text.contains("Log a dose"))
        assertFalse(text, text.contains("Log again"))
    }

    @Test
    fun complicationShowsTheLevel() {
        val now = System.currentTimeMillis()
        val data = WearStore.sampleData(now)
        val glance = LevelGlance.from(data, now)
        val top = gaugeTop(data.settings)
        val short = complication(ComplicationType.SHORT_TEXT, glance, top, null) as ShortTextComplicationData
        assertEquals(level(glance.level), short.text.getTextAt(context.resources, Instant.ofEpochMilli(now)).toString())
        // Over the ceiling the gauge is full, not out of range.
        val gauge = complication(ComplicationType.RANGED_VALUE, glance.copy(level = top * 3.0), top, null) as RangedValueComplicationData
        assertEquals(top, gauge.value, 0f)
        assertNull(complication(ComplicationType.SMALL_IMAGE, glance, top, null))
    }
}
