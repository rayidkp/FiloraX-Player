package com.example.streamplayer

import android.os.SystemClock
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertFalse
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inspector.WindowInspector
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlaybackOptionsTest {
    @Test fun moreButtonOpensCategoriesAndVideoKeepsItsOwnActions() {
        ActivityScenario.launch(PlayerActivity::class.java).use { scenario ->
            openMore(scenario)
            awaitWindow(scenario, "Playback options")
            awaitWindow(scenario, "Playback")
            awaitWindow(scenario, "Video & display")
            scenario.onActivity {
                assertTrue("Video & display should open its category", click(findLabel("Video & display")))
            }
            awaitWindow(scenario, "Aspect ratio")
        }
    }

    @Test fun currentInfoShowsMeasuredDurationWithoutShowingTheLocalUri() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, "private_fixture_path.wav")
        val samples = 16_000
        val pcm = ByteBuffer.allocate(44 + samples * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(capacity() - 8); put("WAVEfmt ".toByteArray())
            putInt(16); putShort(1); putShort(1); putInt(8_000); putInt(16_000)
            putShort(2); putShort(16); put("data".toByteArray()); putInt(samples * 2)
        }
        file.writeBytes(pcm.array())
        val request = PlayerActivity.intent(context,
            listOf(StreamEntry(url = Uri.fromFile(file).toString(), title = "Info fixture")),
            0, 0L, false, 0)
        try {
            ActivityScenario.launch<PlayerActivity>(request).use { scenario ->
                val end = SystemClock.uptimeMillis() + 6_000
                var ready = false
                do {
                    scenario.onActivity {
                        ready = it.controller?.duration == 2000L
                        if (ready) { it.controller?.pause() }
                    }
                    if (!ready) SystemClock.sleep(80)
                } while (!ready && SystemClock.uptimeMillis() < end)
                assertTrue("Fixture duration must be measured by Media3", ready)
                openMore(scenario)
                awaitWindow(scenario, "Current playback info")
                scenario.onActivity { assertTrue(click(findLabel("Current playback info"))) }
                awaitWindow(scenario, "Duration\n00:02")
                scenario.onActivity {
                    assertFalse(WindowInspector.getGlobalWindowViews().asSequence().flatMap(::children)
                        .filterIsInstance<TextView>().any { it.isShown && it.text.contains(file.absolutePath) })
                }
            }
        } finally {
            file.delete()
        }
    }

    private fun openMore(scenario: ActivityScenario<PlayerActivity>) {
        val readyBy = SystemClock.uptimeMillis() + 5_000
        var opened = false
        do {
            var ready = false
            scenario.onActivity { ready = it.controller != null }
            if (ready) {
                val root = InstrumentationRegistry.getInstrumentation().uiAutomation.rootInActiveWindow
                val more = root?.let(::accessibilityChildren)?.firstOrNull { node ->
                    node.contentDescription?.toString() == "More playback options" && node.isClickable
                }
                opened = more?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            }
            if (!opened) SystemClock.sleep(75)
        } while (!opened && SystemClock.uptimeMillis() < readyBy)
        assertTrue("The More button should open playback options", opened)
    }

    private fun awaitWindow(scenario: ActivityScenario<PlayerActivity>, label: String) {
        val deadline = SystemClock.uptimeMillis() + 4_000
        do {
            var matched = false
            scenario.onActivity { matched = findLabel(label) != null }
            if (matched) return
            SystemClock.sleep(80)
        } while (SystemClock.uptimeMillis() < deadline)
        assertTrue("Missing playback option: $label", false)
    }

    private fun findLabel(text: String): TextView? = WindowInspector.getGlobalWindowViews()
        .asSequence().flatMap(::children).filterIsInstance<TextView>()
        .firstOrNull { it.isShown && it.text.toString() == text }

    private fun click(start: View?): Boolean {
        var node = start
        while (node != null) {
            if (node.isClickable && node.performClick()) return true
            node = node.parent as? View
        }
        return false
    }

    private fun accessibilityChildren(node: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> = sequence {
        yield(node)
        for (i in 0 until node.childCount) node.getChild(i)?.let { yieldAll(accessibilityChildren(it)) }
    }

    private fun children(root: View): Sequence<View> = sequence {
        yield(root)
        if (root is ViewGroup) for (i in 0 until root.childCount) yieldAll(children(root.getChildAt(i)))
    }
}
