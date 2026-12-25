package com.nicotrack.wear

import android.content.Intent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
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

    /**
     * The level on screen, when exactly one screen is showing it.
     *
     * Each test launches its own activity and `ActivityScenario.use` closes it, but closing is
     * asynchronous and `createEmptyComposeRule` reads whichever window is on screen. On
     * 25 December the seeded test's window was still up when the fresh-start test looked, which
     * read its 27.0 as the new activity's zero: "expected:<0.0> but was:<27.0>". Waiting for a
     * single matching node, with the value the test is about to assert, makes the order the two
     * tests run in irrelevant.
     */
    private fun theOnlyLevel(): String? {
        val nodes = rule.onAllNodes(hasTestTag("levelValue")).fetchSemanticsNodes()
        return if (nodes.size == 1) nodes.single().config[SemanticsProperties.Text].first().text else null
    }

    /** Scroll the list in small, slow steps until the tagged item is on screen. */
    private fun scrollTo(tag: String) {
        repeat(40) {
            if (exists(tag)) return
            // A short slow drag, so the list does not fling past the item.
            rule.onNodeWithTag("wearList").performTouchInput {
                swipe(start = center, end = center - Offset(0f, height * 0.2f), durationMillis = 400)
            }
            rule.waitForIdle()
        }
        assertTrue("could not find $tag", exists(tag))
    }

    /** A new user starts at zero and can log a dose from the watch. */
    @Test
    fun freshStartAndLog() {
        launch(seed = false).use {
            rule.waitUntil(20_000) { theOnlyLevel() == "0.0" }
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
            rule.waitUntil(20_000) { (theOnlyLevel()?.toDoubleOrNull() ?: 0.0) > 5 }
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
