package com.example.streamplayer

import android.app.Activity
import android.content.Context
import android.media.AudioManager
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import dev.anilbeesetti.nextplayer.feature.player.PlayerActivity as NextPlayerActivity
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VolumeHudPaletteTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val runner = InstrumentationRegistry.getInstrumentation()

    @Test fun rightSideVolumeSwipeShowsActualMediaVolumeInBothFiloraXPalettes() {
        val context = runner.targetContext
        val store = StreamStore.get(context)
        compose.waitUntil(10_000) { store.ready.value }
        val initial = store.state.value.settings
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val originalVolume = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val file = File.createTempFile("filorax-volume-", ".mkv", context.cacheDir)
        val uri = Uri.fromFile(file).toString()
        try {
            runner.context.assets.open("track-timing-fixture.mkv").use { input ->
                file.outputStream().use { input.copyTo(it) }
            }
            val maxVolume = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            assertTrue("The emulator needs an adjustable media volume", maxVolume >= 3)
            for (palette in listOf("ocean", "forest")) {
                store.mutate { current -> current.copy(settings = current.settings.copy(
                    theme = "dark", palette = palette, volumeBoostEnabled = false, localWatchHistory = true,
                    playerOrientation = "portrait", playerInteraction = current.settings.playerInteraction.copy(volumeSwipe = true),
                ), history = current.history.filterNot { it.entry.url == uri }) }
                compose.waitUntil(10_000) {
                    val current = store.state.value
                    current.settings.theme == "dark" && current.settings.palette == palette &&
                        current.history.none { it.entry.url == uri }
                }
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, maxVolume / 3, 0)
                val startVolume = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    scenario.onActivity { it.playEntries(listOf(StreamEntry(url = uri)), offerResume = false) }
                    try {
                        compose.waitUntil(12_000) { currentPlayer() != null && store.state.value.history.any { it.entry.url == uri } }
                        val root = compose.onRoot()
                        try {
                            root.performTouchInput {
                                val start = Offset(width * .72f, height * .59f)
                                down(start)
                                moveTo(start.copy(y = start.y - height * .08f))
                                moveTo(start.copy(y = start.y - height * .17f))
                                moveTo(start.copy(y = start.y - height * .25f))
                            }
                            compose.waitUntil(4_000) { audio.getStreamVolume(AudioManager.STREAM_MUSIC) > startVolume }
                            val percentage = (audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVolume * 100).toInt()
                            assertTrue("$palette swipe should produce a nonzero normal volume", percentage in 1..100)
                            // PlaybackPaletteTest owns the exact colors and contrast. Here prove
                            // a held swipe updates the actual visible HUD for the media volume.
                            val label = hasText(percentage.toString()) and hasAnyAncestor(hasTestTag("playerVolumeHud"))
                            compose.waitUntil(4_000) {
                                compose.onAllNodes(label, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                            }
                            compose.onNode(label, useUnmergedTree = true).assertIsDisplayed()
                        } finally {
                            root.performTouchInput { cancel() }
                        }
                    } finally {
                        val player = currentPlayer()
                        runner.runOnMainSync { player?.finish() }
                    }
                }
            }
        } finally {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, originalVolume, 0)
            store.mutate { current -> current.copy(settings = initial, history = current.history.filterNot { it.entry.url == uri }) }
            file.delete()
        }
    }

    private fun currentPlayer(): Activity? {
        var player: Activity? = null
        runner.runOnMainSync {
            player = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<NextPlayerActivity>().firstOrNull()
        }
        return player
    }
}
