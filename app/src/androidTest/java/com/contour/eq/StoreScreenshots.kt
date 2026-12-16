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
import androidx.compose.ui.test.onNodeWithContentDescription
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

    /** A few 25-second test tones in Music/, so the player has something to show. */
    private fun addTestSongs() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(
            ctx.packageName, if (Build.VERSION.SDK_INT >= 33) "android.permission.READ_MEDIA_AUDIO" else "android.permission.READ_EXTERNAL_STORAGE",
        )
        val songs = listOf(
            Triple("Midnight Drive", "Neon Coast", 220.0), Triple("Golden Hour", "Neon Coast", 330.0),
            Triple("Low Tide", "Harbor Lights", 440.0),
        )
        songs.forEach { (title, artist, hz) ->
            val rate = 22050; val secs = 25; val n = rate * secs
            val data = java.io.ByteArrayOutputStream()
            val hdr = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            hdr.put("RIFF".toByteArray()).putInt(36 + n * 2).put("WAVE".toByteArray()).put("fmt ".toByteArray()).putInt(16)
                .putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(n * 2)
            data.write(hdr.array())
            val pcm = java.nio.ByteBuffer.allocate(n * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until n) pcm.putShort((Math.sin(2 * Math.PI * hz * i / rate) * 3000).toInt().toShort())
            data.write(pcm.array())
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, "$title.wav")
                put(MediaStore.Audio.Media.MIME_TYPE, "audio/x-wav")
                put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/Contour test")
                put(MediaStore.Audio.Media.TITLE, title)
                put(MediaStore.Audio.Media.ARTIST, artist)
                put(MediaStore.Audio.Media.ALBUM, "Test Tones")
                put(MediaStore.Audio.Media.IS_MUSIC, 1)
            }
            val uri = ctx.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: return@forEach
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(data.toByteArray()) }
        }
        Thread.sleep(1500)
    }

    private fun playerTour(t: String) {
        compose.onNodeWithTag("nav_Music").performClick()
        maybe("$t-20-music-library") { waitForText("Midnight Drive") }
        maybe("$t-21-music-playing") {
            compose.waitUntil(10_000) { com.contour.eq.player.PlayerHub.player != null }
            compose.onNodeWithText("Midnight Drive").performClick()
            // the mini player shows the title a second time once it's playing
            compose.waitUntil(15_000) { compose.onAllNodesWithText("Midnight Drive").fetchSemanticsNodes().size >= 2 }
        }
        maybe("$t-22-full-player") {
            compose.onAllNodes(hasText("Midnight Drive"))[1].performClick(); waitForText("Volume match")
        }
        runCatching { compose.onNodeWithContentDescription("Close").performClick() }
        compose.onNodeWithTag("nav_EQ").performClick()
        maybe("$t-23-eq-now-playing") {
            compose.waitUntil(15_000) { compose.onAllNodes(hasText("Contour Player", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        }
        runCatching { com.contour.eq.player.PlayerHub.player?.let { p -> InstrumentationRegistry.getInstrumentation().runOnMainSync { p.pause() } } }
    }

    private fun tour(theme: String) {
        val t = theme
        waitForText("Hold to compare")
        shot("$t-01-eq")
        maybe("$t-02-eq-parametric") { scrollTo("Parametric"); compose.onNodeWithText("Parametric").performClick() }
        maybe("$t-03-eq-bottom") { scrollTo("Add band") }
        compose.onNodeWithTag("nav_Music").performClick()
        maybe("$t-04-music") { waitForText("Search your music") }
        compose.onNodeWithTag("nav_Effects").performClick()
        waitForText("Gain")
        shot("$t-05-effects-sound")
        maybe("$t-06-effects-pro") { compose.onNodeWithTag("fx_Pro").performClick(); waitForText("Pro engine") }
        maybe("$t-07-effects-dynamic") { scrollTo("Dynamic EQ") }
        maybe("$t-08-effects-automation") { compose.onNodeWithTag("fx_Smart").performClick(); waitForText("Smart switching") }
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
        addTestSongs()
        // first-run setup screen
        repo.importJson("""{"motionLighting":false,"onboarded":false}""")
        ActivityScenario.launch(MainActivity::class.java).use { Thread.sleep(2500); shot("dark-00-welcome") }
        repo.importJson(
            """{"motionLighting":false,"onboarded":true,"defaultProfileId":"preset.vshape","favorites":["preset.vshape","preset.late_night"],"lastSeenVersion":2000000000,"hideNowPlayingHint":true}"""
        )
        ActivityScenario.launch(MainActivity::class.java).use { tour("dark"); playerTour("dark") }
        repo.setLook { it.copy(themeMode = "light") }
        ActivityScenario.launch(MainActivity::class.java).use { tour("light"); playerTour("light") }
        repo.setLook { it.copy(themeMode = "dark") }
    }
}
