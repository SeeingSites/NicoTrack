package com.nicotrack.app

import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private fun launch(seed: Boolean): ActivityScenario<MainActivity> {
        val intent = Intent(ApplicationProvider.getApplicationContext(), MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_UI_TEST, true)
            .putExtra(MainActivity.EXTRA_SEED, seed)
        return ActivityScenario.launch(intent)
    }


    private fun shown(label: String, node: SemanticsNodeInteraction) {
        try { node.assertIsDisplayed() } catch (e: AssertionError) {
            val b = runCatching { node.fetchSemanticsNode().boundsInRoot.toString() }.getOrElse { "missing" }
            val r = rule.onRoot().fetchSemanticsNode().boundsInRoot
            throw AssertionError("DIAG $label not displayed: bounds=$b root=$r")
        }
    }

    private fun levelText(): String =
        rule.onNodeWithTag("levelValue").fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsProperties.Text].first().text

    /** A new user starts at zero, can log a dose, and sees it listed. */
    @Test
    fun freshStartAndQuickLog() {
        launch(seed = false).use {
            rule.waitUntil(15_000) { rule.onAllNodes(hasTestTag("levelValue")).fetchSemanticsNodes().isNotEmpty() }
            assertEquals("0.0", levelText())
            assertTrue(rule.onAllNodes(hasTestTag("repeatLastButton")).fetchSemanticsNodes().isEmpty())

            rule.onNodeWithTag("quickLogButton").performClick()
            rule.onNodeWithTag("quickList").performScrollToNode(hasTestTag("quick-vape-50-mg-ml-salt"))
            rule.onNodeWithTag("quick-vape-50-mg-ml-salt").assertIsDisplayed()
            rule.onNodeWithTag("quickList").performScrollToNode(hasTestTag("quick-pouch"))
            rule.onNodeWithTag("quick-pouch").performClick()
            // The prediction sits at the top, so bring it back after scrolling to the pouch.
            rule.onNodeWithTag("quickList").performScrollToNode(hasTestTag("quickPrediction"))
            rule.onNodeWithTag("quickPrediction").assertIsDisplayed()
            rule.onNodeWithTag("quickSave").performClick()

            rule.onNodeWithTag("todayList").performScrollToNode(hasTestTag("todaySummary"))
            rule.onNodeWithText("1 entry", substring = true).assertIsDisplayed()
            rule.onNodeWithTag("todayList").performScrollToNode(hasTestTag("repeatLastButton"))
            rule.onNodeWithTag("repeatLastButton").performClick()
            rule.onNodeWithTag("todayList").performScrollToNode(hasTestTag("todaySummary"))
            rule.onNodeWithText("2 entries", substring = true).assertIsDisplayed()
        }
    }

    /** With a realistic history, every tab renders and shows sensible numbers. */
    @Test
    fun seededScreens() {
        launch(seed = true).use {
            rule.waitUntil(15_000) { rule.onAllNodes(hasTestTag("levelValue")).fetchSemanticsNodes().isNotEmpty() }
            val level = levelText().toDouble()
            println("NICOTRACK_LEVEL $level")
            assertTrue("level $level", level > 5 && level < 60)
            shown("rangeLines", rule.onNodeWithTag("rangeLines"))

            rule.onNodeWithTag("tabHistory").performClick()
            shown("historyList", rule.onNodeWithTag("historyList"))

            rule.onNodeWithTag("tabStats").performClick()
            rule.onNodeWithTag("statsList").performScrollToNode(hasTestTag("insights"))
            shown("averagePeak", rule.onNode(hasText("Average daily peak", substring = true)))

            rule.onNodeWithTag("tabSettings").performClick()
            shown("settingsList", rule.onNodeWithTag("settingsList"))
        }
    }
}
