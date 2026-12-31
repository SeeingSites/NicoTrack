package com.nicotrack.app

import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ShotTest {
    @get:Rule
    val rule = createEmptyComposeRule()
    private fun shot(name: String) {
        rule.waitForIdle(); Thread.sleep(1500)
        val dir = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")!!
        File(dir).mkdirs()
        val b = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    @Test
    fun shots() {
        val intent = Intent(ApplicationProvider.getApplicationContext(), MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_UI_TEST, true).putExtra(MainActivity.EXTRA_SEED, true)
        ActivityScenario.launch<MainActivity>(intent).use {
            rule.waitUntil(15_000) { rule.onAllNodes(hasTestTag("levelValue")).fetchSemanticsNodes().isNotEmpty() }
            shot("1today"); rule.onNodeWithTag("tabHistory").performClick(); shot("3history"); rule.onNodeWithTag("tabStats").performClick(); shot("4stats"); rule.onNodeWithTag("tabSettings").performClick(); shot("5settings"); rule.onNodeWithTag("tabToday").performClick(); rule.onNodeWithTag("quickLogButton").performClick(); shot("6quick"); InstrumentationRegistry.getInstrumentation().uiAutomation.performGlobalAction(1); shot("7back")
        }
    }
}
