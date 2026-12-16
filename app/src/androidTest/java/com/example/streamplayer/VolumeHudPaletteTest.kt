package com.example.streamplayer

import android.app.Activity
import android.content.Context
import android.view.ViewGroup
import android.media.AudioManager
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import dev.anilbeesetti.nextplayer.feature.player.PlayerActivity as NextPlayerActivity
import dev.anilbeesetti.nextplayer.feature.player.ui.VerticalProgressView
import dev.anilbeesetti.nextplayer.core.ui.R as NextR
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VolumeHudPaletteTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val runner = InstrumentationRegistry.getInstrumentation()

    @Test fun actualVolumeIndicatorPaintsAccentsAndRespondsToRealSwipe() {
        assertActualVolumeIndicatorPaintsBothResolvedFiloraXAccents()
        assertRightSideVolumeSwipeShowsNonzeroHudInBothFiloraXPalettes()
    }

    private fun assertRightSideVolumeSwipeShowsNonzeroHudInBothFiloraXPalettes() {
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
                            // Headless virtualization can keep AudioManager stream indices
                            // fixed even when the real right-side gesture and its HUD work.
                            val label = hasAnyAncestor(hasTestTag("playerVolumeHud")) and
                                SemanticsMatcher("positive normal-volume label") { node ->
                                    node.config.getOrNull(SemanticsProperties.Text).orEmpty().any {
                                        it.text.toIntOrNull()?.let { value -> value in 1..100 } == true
                                    }
                                }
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

    private fun assertActualVolumeIndicatorPaintsBothResolvedFiloraXAccents() {
        val context = runner.targetContext
        val palettes = mapOf("ocean" to 0xff99cbff.toInt(), "forest" to 0xff9bd7a7.toInt())
        for ((palette, primary) in palettes) {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { host ->
                    val shell = host.findViewById<ViewGroup>(android.R.id.content)
                    val colors = resolvePlaybackColors(
                        context, AppearanceSnapshot(androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES, palette),
                        host.resources.configuration,
                    )
                    shell.addView(ComposeView(host).apply {
                        setContent {
                            MaterialTheme(colorScheme = colors) {
                                Surface(Modifier.fillMaxSize()) {
                                    Box(contentAlignment = Alignment.Center) {
                                        VerticalProgressView(
                                            modifier = Modifier.height(240.dp).testTag("isolatedActualVolumeHud"),
                                            value = 60,
                                            icon = painterResource(NextR.drawable.ic_volume),
                                        )
                                    }
                                }
                            }
                        }
                    }, ViewGroup.LayoutParams(-1, -1))
                }
                val pixels = compose.onNodeWithTag("isolatedActualVolumeHud")
                    .assertIsDisplayed().captureToImage().toPixelMap()
                var accentPixels = 0
                for (y in 0 until pixels.height) for (x in 0 until pixels.width)
                    if (pixels[x, y].toArgb() == primary) accentPixels++
                assertTrue("$palette rendered only $accentPixels exact volume-fill pixels", accentPixels >= 20)
            }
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
