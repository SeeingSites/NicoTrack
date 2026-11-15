package com.nicotrack.wear

import android.content.Intent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WearAppTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private fun launch(seed: Boolean): ActivityScenario<WearActivity> {
        val intent = Intent(ApplicationProvider.getApplicationContext(), WearActivity::class.java)
            .putExtra(WearActivity.EXTRA_UI_TEST, true)
            .putExtra(WearActivity.EXTRA_SEED, seed)
        return ActivityScenario.launch(intent)
    }

    private fun exists(tag: String) = rule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun levelText(): String =
        rule.onNodeWithTag("levelValue").fetchSemanticsNode().config[SemanticsProperties.Text].first().text

    /** Swipe the list up until the tagged item is on screen. */
    private fun scrollTo(tag: String) {
        repeat(12) {
            if (exists(tag)) return
            rule.onNodeWithTag("wearList").performTouchInput { swipeUp() }
            rule.waitForIdle()
        }
        assertTrue("could not find $tag", exists(tag))
    }

    /** A new user starts at zero and can log a dose from the watch. */
    @Test
    fun freshStartAndLog() {
        launch(seed = false).use {
            rule.waitUntil(20_000) { exists("levelValue") }
            assertEquals("0.0", levelText())
            assertEquals(0, WearStore.data.value.logs.size)

            scrollTo("quick-pouch")
            rule.onNodeWithTag("quick-pouch").performClick()
            rule.waitUntil(5_000) { WearStore.data.value.logs.size == 1 }
            assertEquals("pouch", WearStore.data.value.logs.single().type.key)
            assertEquals(2.0, WearStore.data.value.logs.single().estimatedMg, 0.001)
        }
    }

    /** With recent doses and a target range, the level and range status are shown. */
    @Test
    fun seededLevel() {
        launch(seed = true).use {
            rule.waitUntil(20_000) { exists("levelValue") }
            val level = levelText().toDouble()
            println("NICOTRACK_WEAR_LEVEL $level")
            assertTrue("level $level", level > 5 && level < 60)
            assertTrue(exists("rangeStatus"))

            scrollTo("repeatLast")
            val before = WearStore.data.value.logs.size
            rule.onNodeWithTag("repeatLast").performClick()
            rule.waitUntil(5_000) { WearStore.data.value.logs.size == before + 1 }
        }
    }
}
