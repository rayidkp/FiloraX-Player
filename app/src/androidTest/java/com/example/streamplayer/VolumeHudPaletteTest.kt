package com.example.streamplayer

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import dev.anilbeesetti.nextplayer.feature.player.PlayerActivity as NextPlayerActivity
import java.io.File
import kotlin.math.ceil
import kotlin.math.floor
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VolumeHudPaletteTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val runner = InstrumentationRegistry.getInstrumentation()

    @Test fun rightSideVolumeSwipePaintsCurrentFiloraXAccent() {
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
            val primaryColors = mapOf("ocean" to 0xff99cbff.toInt(), "forest" to 0xff9bd7a7.toInt())
            for ((palette, primary) in primaryColors) {
                store.mutate { current -> current.copy(settings = current.settings.copy(
                    theme = "dark", palette = palette, volumeBoostEnabled = false, localWatchHistory = true,
                    playerOrientation = "portrait", playerInteraction = current.settings.playerInteraction.copy(volumeSwipe = true),
                ), history = current.history.filterNot { it.entry.url == uri }) }
                compose.waitUntil(10_000) {
                    val current = store.state.value
                    current.settings.theme == "dark" && current.settings.palette == palette &&
                        current.history.none { it.entry.url == uri }
                }
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) / 2, 0)
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    scenario.onActivity { it.playEntries(listOf(StreamEntry(url = uri)), offerResume = false) }
                    try {
                        compose.waitUntil(12_000) { currentPlayer() != null && store.state.value.history.any { it.entry.url == uri } }
                        val root = compose.onRoot()
                        try {
                            root.performTouchInput {
                                val start = Offset(width * .72f, height * .59f)
                                down(start)
                                moveTo(start.copy(y = start.y - height * .045f))
                                moveTo(start.copy(y = start.y - height * .09f))
                            }
                            // SurfaceView playback can make Compose's Window PixelCopy fail. Keep
                            // the real gesture held while sampling the composited display instead.
                            var accentPixels = 0
                            val deadline = SystemClock.uptimeMillis() + 4_000
                            do {
                                accentPixels = countHudAccentPixels(primary)
                                if (accentPixels >= 20) break
                                SystemClock.sleep(50)
                            } while (SystemClock.uptimeMillis() < deadline)
                            assertTrue("Volume HUD did not render $palette primary ($accentPixels pixels)", accentPixels >= 20)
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

    private fun countHudAccentPixels(primary: Int): Int {
        val player = currentPlayer() ?: return 0
        val offset = IntArray(2)
        runner.runOnMainSync {
            val decor = player.window.decorView
            val windowOrigin = IntArray(2)
            decor.getLocationOnScreen(offset)
            decor.getLocationInWindow(windowOrigin)
            offset[0] -= windowOrigin[0]
            offset[1] -= windowOrigin[1]
        }
        val bounds = compose.onAllNodesWithTag("playerVolumeHud").fetchSemanticsNodes()
            .singleOrNull()?.boundsInWindow ?: return 0
        val crop = Rect(
            floor(bounds.left).toInt() + offset[0],
            floor(bounds.top).toInt() + offset[1],
            ceil(bounds.right).toInt() + offset[0],
            ceil(bounds.bottom).toInt() + offset[1],
        )
        val screenshot = runner.uiAutomation.takeScreenshot() ?: return 0
        try {
            if (!crop.intersect(0, 0, screenshot.width, screenshot.height)) return 0
            val readable = if (Build.VERSION.SDK_INT >= 26 && screenshot.config == Bitmap.Config.HARDWARE)
                (screenshot.copy(Bitmap.Config.ARGB_8888, false) ?: return 0) else screenshot
            try {
                val pixels = IntArray(crop.width() * crop.height())
                readable.getPixels(pixels, 0, crop.width(), crop.left, crop.top, crop.width(), crop.height())
                return pixels.count { it == primary }
            } finally {
                if (readable !== screenshot) readable.recycle()
            }
        } finally {
            screenshot.recycle()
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
