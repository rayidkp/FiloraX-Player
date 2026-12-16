package com.example.streamplayer

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.SystemClock
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class ControllerLayoutTest {
    @get:Rule val compose = createEmptyComposeRule()
    @Test fun onlySpecifiedControlsAreVisibleAndPlacedInOrder() {
        ActivityScenario.launch(PlayerActivity::class.java).use { scenario ->
            layout(scenario, ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, Configuration.ORIENTATION_PORTRAIT)
            capture(scenario, "portrait")
            layout(scenario, ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, Configuration.ORIENTATION_LANDSCAPE)
            capture(scenario, "landscape")
        }
    }

    @Test fun lockShowsOnlyUnlockAndControllerChoicesApply() {
        ActivityScenario.launch(PlayerActivity::class.java).use { scenario ->
            val store = StreamStore.get(InstrumentationRegistry.getInstrumentation().targetContext)
            store.mutate { it.copy(settings = it.settings.copy(hiddenPlayerShortcuts = setOf("audio", "rotate"))) }
            try {
                eventually(scenario) { host ->
                    val labels = visible(scenario).keys
                    "Subtitle track" in labels && "Audio track" !in labels && "Rotate video" !in labels
                }
                compose.onNode(hasContentDescription("Lock controls")).performClick()
                eventually(scenario) { visible(scenario).keys == setOf("Unlock controls") }
                scenario.onActivity { host ->
                    assertTrue(nativeControls(host).getValue("Unlock controls").performClick())
                }
                eventually(scenario) { "Play" in visible(scenario) && "Unlock controls" !in visible(scenario) }
            } finally {
                store.mutate { it.copy(settings = it.settings.copy(hiddenPlayerShortcuts = defaultHiddenPlayerShortcuts)) }
                eventually(scenario) { "Rotate video" in visible(scenario) }
            }
        }
    }

    @Test fun playerStyleSwitchPreservesFilenameAndTransportInBothOrientations() {
        val runner = InstrumentationRegistry.getInstrumentation()
        val ctx = runner.targetContext
        val store = StreamStore.get(ctx)
        val name = "A very long FiloraX filename that is ellipsized on narrow screens version sixteen final.mkv"
        val file = File(ctx.cacheDir, "controller-style-fixture.mkv")
        runner.context.assets.open("track-timing-fixture.mkv").use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        }
        val previous = store.state.value.settings
        val launch = PlayerActivity.intent(ctx, listOf(StreamEntry(url = android.net.Uri.fromFile(file).toString(), title = name)), 0, 0L, false, 0)
        try {
            ActivityScenario.launch<PlayerActivity>(launch).use { scenario ->
                eventually(scenario) { it.controller != null }
                for ((orientation, request, enabled) in listOf(
                    Triple(Configuration.ORIENTATION_PORTRAIT, ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, false),
                    Triple(Configuration.ORIENTATION_LANDSCAPE, ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, true),
                )) {
                    store.mutate { it.copy(settings = it.settings.copy(
                        playerInteraction = it.settings.playerInteraction.copy(material3Controls = enabled),
                    )) }
                    scenario.onActivity { host ->
                        host.controller?.pause()
                        host.requestedOrientation = request
                    }
                    val style = if (enabled) "material3PlayerButton" else "classicPlayerButton"
                    val paused = compose.onNode(hasContentDescription("Play") and hasTestTag(style), useUnmergedTree = true)
                    eventually(scenario) { host ->
                        host.resources.configuration.orientation == orientation && paused.isDisplayed()
                    }
                    val title = compose.onNode(hasText(name), useUnmergedTree = true)
                    assertTrue("The filename must be visible", title.isDisplayed())
                    assertTrue("The title has usable width", title.fetchSemanticsNode().boundsInWindow.width > 30f)
                    paused.performClick()
                    eventually(scenario) { isPlayingRequested(scenario, true) }
                    compose.onNode(hasContentDescription("Pause") and hasTestTag(style), useUnmergedTree = true).performClick()
                    eventually(scenario) { isPlayingRequested(scenario, false) }
                }
            }
        } finally {
            store.mutate { it.copy(settings = it.settings.copy(playerInteraction = previous.playerInteraction)) }
            file.delete()
        }
    }

    private fun isPlayingRequested(scenario: ActivityScenario<PlayerActivity>, playing: Boolean): Boolean {
        var matches = false
        scenario.onActivity { matches = it.controller?.playWhenReady == playing }
        return matches
    }

    private fun layout(scenario: ActivityScenario<PlayerActivity>, request: Int, orientation: Int) {
        scenario.onActivity { it.requestedOrientation = request }
        eventually(scenario) { host ->
            host.resources.configuration.orientation == orientation && visible(scenario).containsKey("Play")
        }
        val all = visible(scenario)
        scenario.onActivity { host ->
            val required = setOf("Back", "Play", "Playback position", "Rotate video", "Lock controls", "Fill screen", "More playback options")
            val allowed = required + setOf("Audio track", "Subtitle track", "Picture-in-picture", "Background playback",
                "Queue", "Playback speed", "Replay 10 seconds", "Forward 10 seconds", "Repeat off", "Enable shuffle")

            assertTrue("Missing required buttons: ${required - all.keys}", all.keys.containsAll(required))
            assertFalse("Unexpected main buttons: ${all.keys - allowed}", (all.keys - allowed).isNotEmpty())
            fun seekBar(view: android.view.View): android.widget.SeekBar? {
                if (view is android.widget.SeekBar) return view
                if (view !is android.view.ViewGroup) return null
                for (index in 0 until view.childCount) seekBar(view.getChildAt(index))?.let { return it }
                return null
            }
            val timeline = checkNotNull(seekBar(host.findViewById(R.id.player_chrome)))
            val themedAccent = com.google.android.material.color.MaterialColors.getColor(
                host, androidx.appcompat.R.attr.colorPrimary, 0,
            )
            assertEquals("Player and app must share the selected palette", themedAccent, timeline.progressTintList?.defaultColor)
            val track = all["Audio track"]
            if (track != null) assertTrue("Track buttons belong on the right", x(all.getValue("Back")) < x(track))
            assertTrue("Rotate must be above the seekbar", y(all.getValue("Rotate video")) < y(all.getValue("Playback position")))
            val bottom = listOf("Lock controls", "Picture-in-picture", "Background playback", "Mute").mapNotNull(all::get)
            assertTrue(bottom.all { y(it) > y(all.getValue("Playback position")) })
            assertEquals(bottom.map(::x).sorted(), bottom.map(::x))
        }
    }

    private fun nativeControls(host: PlayerActivity): Map<String, View> {
        fun descend(view: View): Sequence<View> = sequence {
            if (view.isShown && view.alpha > .5f) {
                yield(view)
                if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(descend(view.getChildAt(i)))
            }
        }
        return descend(host.findViewById(R.id.player_chrome))
            .filter { it.isClickable || it is android.widget.SeekBar }
            .mapNotNull { view -> view.contentDescription?.toString()?.let { it to view } }.toMap()
    }

    private fun visible(scenario: ActivityScenario<PlayerActivity>): Map<String, Rect> {
        val result = linkedMapOf<String, Rect>()
        scenario.onActivity { host ->
            nativeControls(host).forEach { (label, view) ->
                val xy = IntArray(2).also(view::getLocationInWindow)
                result[label] = Rect(xy[0], xy[1], xy[0] + view.width, xy[1] + view.height)
            }
        }
        val labels = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription))
            .fetchSemanticsNodes(atLeastOneRootRequired = false)
            .flatMap { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }.distinct()
        labels.forEach { label ->
            val node = compose.onNode(hasContentDescription(label))
            if (node.isDisplayed()) {
                val bounds = node.fetchSemanticsNode().boundsInWindow
                result[label] = Rect(bounds.left.toInt(), bounds.top.toInt(), bounds.right.toInt(), bounds.bottom.toInt())
            }
        }
        return result
    }

    private fun x(bounds: Rect): Int = bounds.centerX()
    private fun y(bounds: Rect): Int = bounds.centerY()

    private fun eventually(scenario: ActivityScenario<PlayerActivity>, check: (PlayerActivity) -> Boolean) {
        val end = SystemClock.uptimeMillis() + 5_000
        do {
            lateinit var host: PlayerActivity
            scenario.onActivity { host = it }
            if (check(host)) return
            SystemClock.sleep(70)
        } while (SystemClock.uptimeMillis() < end)
        assertTrue("Timed out waiting for the expected controller state", false)
    }

    private fun capture(scenario: ActivityScenario<PlayerActivity>, orientation: String) {
        scenario.onActivity { /* Wait for the main thread after configuration changes. */ }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.waitForIdleSync()
        val files = instrumentation.targetContext.getExternalFilesDir(null) ?: return
        val screenshot = instrumentation.uiAutomation.takeScreenshot() ?: return
        File(files, "controller-$orientation.png").outputStream().use {
            screenshot.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        screenshot.recycle()
    }
}
