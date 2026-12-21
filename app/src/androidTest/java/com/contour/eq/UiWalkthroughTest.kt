package com.contour.eq

import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.semantics.getOrNull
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

    private fun waitForText(text: String, timeoutMs: Long = 15_000) {
        compose.waitUntil(timeoutMs) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    /** Taps a text, naming the step so a failure says exactly where it happened. */
    private fun tap(step: String, text: String) {
        try {
            // scroll lists to it first, like a person would
            runCatching {
                compose.onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction())[0]
                    .performScrollToNode(androidx.compose.ui.test.hasText(text))
            }
            waitForText(text)
            compose.onNodeWithText(text).performClick()
        } catch (e: Throwable) {
            throw AssertionError("STEP '$step' failed tapping '$text': ${e.message} || ${context()}", e)
        }
    }

    /** What was going on: a crash report if the app died, otherwise the visible texts. */
    private fun context(): String {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val crash = File(ctx.filesDir, "last_crash.txt")
        if (crash.exists()) {
            return "CRASH: " + crash.readText().lines().filter { it.contains("Exception") || it.contains("at com.contour") || it.contains("Caused by") }
                .take(12).joinToString(" | ")
        }
        return try {
            "SCREEN: " + compose.onAllNodes(androidx.compose.ui.test.isRoot()).fetchSemanticsNodes().joinToString { root ->
                collectTexts(root).take(40).joinToString(" / ")
            }
        } catch (t: Throwable) {
            "no screen: ${t.message}"
        }
    }

    private fun collectTexts(n: androidx.compose.ui.semantics.SemanticsNode): List<String> {
        val own = n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.joinToString { it.text }
        return listOfNotNull(own) + n.children.flatMap { collectTexts(it) }
    }

    /** Taps a button in a dialog: no scrolling, which would move the screen behind it. */
    private fun tapInDialog(step: String, text: String) {
        try {
            waitForText(text)
            compose.onNodeWithText(text).performClick()
        } catch (e: Throwable) {
            throw AssertionError("STEP '$step' failed tapping '$text': ${e.message} || ${context()}", e)
        }
    }

    /** Scrolls to a text and checks it's there. */
    private fun see(step: String, text: String) {
        try {
            runCatching {
                compose.onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction())[0]
                    .performScrollToNode(androidx.compose.ui.test.hasText(text))
            }
            waitForText(text)
        } catch (e: Throwable) {
            throw AssertionError("STEP '$step' failed finding '$text': ${e.message} || ${context()}", e)
        }
    }

    private fun tapTag(step: String, tag: String) {
        try {
            compose.onNodeWithTag(tag).performClick()
        } catch (e: Throwable) {
            throw AssertionError("STEP '$step' failed tapping tag '$tag': ${e.message}", e)
        }
    }

    @Test
    fun freshInstallWalkthrough() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        // Fresh install, with motion lighting off so the emulator's sensor can't keep the UI busy
        File(ctx.filesDir, "contour_state.json").writeText("""{"motionLighting":false,"tourDone":true}""")
        com.contour.eq.data.Repository.get(ctx).importJson("""{"motionLighting":false,"tourDone":true}""")
        File(ctx.filesDir, "last_crash.txt").delete()

        ActivityScenario.launch(MainActivity::class.java).use {
            // --- first-run setup ---
            waitForText("Your sound, on every output")
            tap("welcome", "Continue")
            waitForText("A few permissions")
            tap("permissions", "Continue")
            waitForText("Your headphones")
            tap("headphones", "Continue")
            waitForText("Pick a starting sound")
            tap("starting sound", "V-Shape")
            tap("finish setup", "Start listening")

            // --- EQ tab ---
            waitForText("Hold to compare")
            tap("parametric tab", "Parametric")
            tap("graphic tab", "Graphic")
            tap("open band finder", "Find")
            waitForText("Band finder")
            tapInDialog("close band finder", "Close")
            tap("open boost", "Boost")
            waitForText("Louder than your phone's maximum, for quiet videos, weak speakers and low-volume headphones.")
            tapInDialog("close boost", "Done")
            tapTag("open help", "help")
            waitForText("Got it")
            tapInDialog("close help", "Got it")

            // --- Effects ---
            tapTag("open effects", "nav_Effects")
            waitForText("Gain")
            tap("open hearing test", "Start test")
            waitForText("Put on the headphones you want to tune and find a quiet room.")
            tap("close hearing test", "Cancel")
            tapTag("pro section", "fx_Pro")
            waitForText("Pro engine")
            waitForText("Install Shizuku") // emulator has no Shizuku: setup checklist shows
            tap("add dynamic band", "+ De-ess")
            see("dynamic band added", "Band 1 · 7 kHz")
            see("convolution card", "Load WAV")
            tapTag("automation section", "fx_Smart")
            tap("start sleep timer", "15 min")
            tap("cancel sleep timer", "Cancel")
            see("smart switching", "Add time rule")
            tapTag("app section", "fx_App")
            see("appearance", "Language")

            // --- Devices ---
            tapTag("open devices", "nav_Devices")
            waitForText("Playing through")
            tap("open app picker", "Add app")
            waitForText("Choose an app")
            tap("close app picker", "Close")
            see("music apps card", "Music apps")

            // --- Profiles ---
            tapTag("open profiles", "nav_Profiles")
            waitForText("AutoEQ")
            tapTag("music tab", "nav_Music")
            // the screenshot test may already have granted music access on this emulator
            compose.waitUntil(15_000) {
                listOf("Allow access to your music", "Search your music").any { compose.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() }
            }
            tapTag("back to profiles", "nav_Profiles")
            waitForText("AutoEQ")
            tap("open sync", "Show my code")
            waitForText("On the other phone: Profiles → Sync → Enter a code.")
            tapInDialog("close sync", "Cancel")

            // --- back to EQ, still alive ---
            tapTag("back to EQ", "nav_EQ")
            waitForText("Hold to compare")

            // --- leave the app and come back (like pressing Home), EQ keeps running ---
            it.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
            Thread.sleep(3000)
            assertTrue("EQ service stopped in the background", com.contour.eq.service.EqService.running)
            it.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
            waitForText("Hold to compare")
        }

        assertTrue("App crashed during the walkthrough", !File(ctx.filesDir, "last_crash.txt").exists())
    }

    @Test
    fun proEngineWithRefusedCaptureDoesNotCrash() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        File(ctx.filesDir, "last_crash.txt").delete()
        ActivityScenario.launch(MainActivity::class.java).use {
            // as if the person tapped "Cancel" on Android's capture prompt
            com.contour.eq.pro.ProEngineService.start(ctx, android.app.Activity.RESULT_CANCELED, android.content.Intent())
            Thread.sleep(5000)
            assertTrue("Pro engine should not be running", !com.contour.eq.pro.ProEngineService.running)
        }
        val crash = File(ctx.filesDir, "last_crash.txt")
        assertTrue("App crashed: " + (if (crash.exists()) crash.readText().take(1500) else ""), !crash.exists())
    }
}
