package com.example.streamplayer

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.SystemClock
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class ControllerLayoutTest {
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
                    val labels = visible().keys
                    "Subtitle track" in labels && "Audio track" !in labels && "Rotate video" !in labels
                }
                assertTrue(visible().getValue("Lock controls").performAction(AccessibilityNodeInfo.ACTION_CLICK))
                eventually(scenario) { host -> visible().keys == setOf("Unlock controls") }
                assertTrue(visible().getValue("Unlock controls").performAction(AccessibilityNodeInfo.ACTION_CLICK))
                eventually(scenario) { host -> "Play" in visible() && "Unlock controls" !in visible() }
            } finally {
                store.mutate { it.copy(settings = it.settings.copy(hiddenPlayerShortcuts = defaultHiddenPlayerShortcuts)) }
                eventually(scenario) { "Rotate video" in visible() }
            }
        }
    }

    private fun layout(scenario: ActivityScenario<PlayerActivity>, request: Int, orientation: Int) {
        scenario.onActivity { it.requestedOrientation = request }
        eventually(scenario) { host ->
            host.resources.configuration.orientation == orientation && visible().containsKey("Play")
        }
        val all = visible()
        scenario.onActivity { host ->
            val required = setOf("Back", "Play", "Playback position", "Rotate video", "Lock controls", "Fill screen")
            val allowed = required + setOf("Audio track", "Subtitle track", "Picture-in-picture", "Background playback",
                "More playback options", "Queue", "Playback speed", "Replay 10 seconds", "Forward 10 seconds", "Repeat off", "Enable shuffle")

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

    private fun visible(): Map<String, AccessibilityNodeInfo> {
        fun descend(node: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> = sequence {
            if (!node.isVisibleToUser) return@sequence
            yield(node)
            for (i in 0 until node.childCount) node.getChild(i)?.let { yieldAll(descend(it)) }
        }
        val tree = InstrumentationRegistry.getInstrumentation().uiAutomation.rootInActiveWindow ?: return emptyMap()
        return descend(tree).mapNotNull { node ->
            node.contentDescription?.toString()?.let { it to node }
        }.toMap()
    }

    private fun x(v: AccessibilityNodeInfo): Int = Rect().also(v::getBoundsInScreen).centerX()
    private fun y(v: AccessibilityNodeInfo): Int = Rect().also(v::getBoundsInScreen).centerY()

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
