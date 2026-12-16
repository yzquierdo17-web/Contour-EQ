package com.contour.eq

import android.content.ContentValues
import android.graphics.Bitmap
import android.os.Build
import android.provider.MediaStore
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.contour.eq.data.Repository
import com.contour.eq.ui.MainActivity
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Screenshots of every tab, in dark and light theme (Android 15 emulator only). Used for the
 * Play listing and for reviewing the design. Saved to Pictures/ContourScreens; CI pulls them
 * and attaches them to the release.
 */
@RunWith(AndroidJUnit4::class)
class StoreScreenshots {
    @get:Rule
    val compose = createEmptyComposeRule()

    private fun waitForText(text: String) {
        try {
            compose.waitUntil(20_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        } catch (e: Throwable) {
            val screen = runCatching {
                compose.onAllNodes(isRoot()).fetchSemanticsNodes().joinToString(" || ") { texts(it).take(30).joinToString(" / ") }
            }.getOrElse { "?" }
            throw AssertionError("SCREEN waiting for '$text': $screen", e)
        }
    }

    private fun texts(n: SemanticsNode): List<String> =
        listOfNotNull(n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }) + n.children.flatMap { texts(it) }

    private fun scrollTo(text: String) = runCatching {
        compose.onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(hasText(text))
    }

    private fun shot(name: String) {
        compose.waitForIdle()
        Thread.sleep(1200)
        val bmp = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "$name.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/ContourScreens")
        }
        val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return
        ctx.contentResolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** One shot that never fails the run: a missing element just means a missing picture. */
    private fun maybe(name: String, block: () -> Unit) {
        runCatching { block(); shot(name) }
    }

    private fun tour(theme: String) {
        val t = theme
        waitForText("Hold to compare")
        shot("$t-01-eq")
        maybe("$t-02-eq-parametric") { scrollTo("Parametric"); compose.onNodeWithText("Parametric").performClick() }
        maybe("$t-03-eq-bottom") { scrollTo("Add band") }
        compose.onNodeWithTag("nav_Music").performClick()
        maybe("$t-04-music") { waitForText("Contour Player") }
        compose.onNodeWithTag("nav_Effects").performClick()
        waitForText("Gain")
        shot("$t-05-effects-sound")
        maybe("$t-06-effects-pro") { compose.onNodeWithTag("fx_Pro").performClick(); waitForText("Pro engine") }
        maybe("$t-07-effects-dynamic") { scrollTo("Dynamic EQ") }
        maybe("$t-08-effects-automation") { compose.onNodeWithTag("fx_Automation").performClick(); waitForText("Smart switching") }
        maybe("$t-09-effects-app") { compose.onNodeWithTag("fx_App").performClick(); waitForText("Appearance") }
        compose.onNodeWithTag("nav_Devices").performClick()
        waitForText("Playing through")
        shot("$t-10-devices")
        maybe("$t-11-devices-apps") { scrollTo("Music apps") }
        compose.onNodeWithTag("nav_Profiles").performClick()
        waitForText("AutoEQ")
        shot("$t-12-profiles")
        maybe("$t-13-profiles-library") { scrollTo("Your sounds") }
        compose.onNodeWithTag("nav_EQ").performClick()
        maybe("$t-14-band-finder") { scrollTo("Find"); compose.onNodeWithText("Find").performClick(); waitForText("Band finder") }
        runCatching { compose.onNodeWithText("Close").performClick() }
    }

    @Test
    fun captureStoreScreenshots() {
        assumeTrue(Build.VERSION.SDK_INT == 35)
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val repo = Repository.get(ctx)
        // through the repository: it's already loaded in this process, so a file write alone wouldn't count
        repo.importJson(
            """{"motionLighting":false,"onboarded":true,"defaultProfileId":"preset.vshape","favorites":["preset.vshape","preset.late_night"],"lastSeenVersion":2000000000,"hideNowPlayingHint":true}"""
        )
        ActivityScenario.launch(MainActivity::class.java).use { tour("dark") }
        repo.setLook { it.copy(themeMode = "light") }
        ActivityScenario.launch(MainActivity::class.java).use { tour("light") }
        repo.setLook { it.copy(themeMode = "dark") }
    }
}
