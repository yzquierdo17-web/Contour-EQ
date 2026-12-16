package com.contour.eq

import android.content.ContentValues
import android.graphics.Bitmap
import android.os.Build
import android.provider.MediaStore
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
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Takes Play Store screenshots of each main screen (Android 15 emulator only). They're saved
 * to Pictures/ContourScreens, which survives the test app being uninstalled, and CI pulls them.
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
                compose.onAllNodes(androidx.compose.ui.test.isRoot()).fetchSemanticsNodes().joinToString(" || ") { texts(it).take(30).joinToString(" / ") }
            }.getOrElse { "?" }
            throw AssertionError("SCREEN waiting for '$text': $screen", e)
        }
    }

    private fun texts(n: androidx.compose.ui.semantics.SemanticsNode): List<String> =
        listOfNotNull(n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.joinToString { it.text }) +
            n.children.flatMap { texts(it) }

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

    @Test
    fun captureStoreScreenshots() {
        assumeTrue(Build.VERSION.SDK_INT == 35)
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        // through the repository: it's already loaded in this process, so a file write alone wouldn't count
        com.contour.eq.data.Repository.get(ctx).importJson(
            """{"motionLighting":false,"onboarded":true,"defaultProfileId":"preset.vshape","favorites":["preset.vshape","preset.late_night"],"lastSeenVersion":2000000000}"""
        )
        ActivityScenario.launch(MainActivity::class.java).use {
            waitForText("Hold to compare")
            shot("1-eq")
            runCatching {
                compose.onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction())[0]
                    .performScrollToNode(androidx.compose.ui.test.hasText("Parametric"))
            }
            waitForText("Parametric")
            compose.onNodeWithText("Parametric").performClick()
            shot("2-parametric")
            runCatching {
                compose.onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction())[0]
                    .performScrollToNode(androidx.compose.ui.test.hasText("Hold to compare"))
            }
            compose.onNodeWithTag("nav_Effects").performClick()
            waitForText("Pro engine")
            shot("3-effects")
            compose.onNodeWithTag("nav_Devices").performClick()
            waitForText("Playing through")
            shot("4-devices")
            compose.onNodeWithTag("nav_Profiles").performClick()
            waitForText("Your sounds")
            shot("5-profiles")
        }
    }
}
