package com.contour.eq

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.contour.eq.ui.MainActivity
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Walks a brand-new install through setup and every tab, opening the main dialogs.
 * Catches crashes and missing screens before a build ever reaches a phone.
 */
@RunWith(AndroidJUnit4::class)
class UiWalkthroughTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private fun waitForText(text: String, timeoutMs: Long = 10_000) {
        compose.waitUntil(timeoutMs) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun freshInstallWalkthrough() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        // Fresh install, with motion lighting off so the emulator's sensor can't keep the UI busy
        File(ctx.filesDir, "contour_state.json").writeText("""{"motionLighting":false}""")
        File(ctx.filesDir, "last_crash.txt").delete()

        ActivityScenario.launch(MainActivity::class.java).use {
            // --- first-run setup ---
            waitForText("Your sound, on every output")
            compose.onNodeWithText("Continue").performClick()
            waitForText("A few permissions")
            compose.onNodeWithText("Continue").performClick()
            waitForText("Your headphones")
            compose.onNodeWithText("Continue").performClick()
            waitForText("Pick a starting sound")
            compose.onNodeWithText("V-Shape").performClick()
            compose.onNodeWithText("Start listening").performClick()

            // --- EQ tab ---
            waitForText("Hold to compare")
            compose.onNodeWithText("Hold to compare").assertIsDisplayed()
            compose.onNodeWithText("Parametric").performClick()
            compose.onNodeWithText("Graphic").performClick()

            // --- Effects ---
            compose.onNodeWithTag("nav_Effects").performClick()
            waitForText("Sleep timer")
            compose.onNodeWithText("15 min").performClick()
            waitForText("Cancel")
            compose.onNodeWithText("Cancel").performClick()

            // --- Devices ---
            compose.onNodeWithTag("nav_Devices").performClick()
            waitForText("Playing through")

            // --- Profiles: open the share dialog for the first profile ---
            compose.onNodeWithTag("nav_Profiles").performClick()
            waitForText("AutoEQ")

            // --- back to EQ, still alive ---
            compose.onNodeWithTag("nav_EQ").performClick()
            waitForText("Hold to compare")
        }

        assertTrue("App crashed during the walkthrough", !File(ctx.filesDir, "last_crash.txt").exists())
    }
}
