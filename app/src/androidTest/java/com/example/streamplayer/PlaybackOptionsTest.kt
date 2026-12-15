package com.example.streamplayer

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlaybackOptionsTest {
    @Test fun filenameOpensCategoriesAndVideoKeepsItsOwnActions() {
        ActivityScenario.launch(PlayerActivity::class.java).use { scenario ->
            val readyBy = SystemClock.uptimeMillis() + 5_000
            var opened = false
            do {
                scenario.onActivity { host ->
                    if (host.controller != null) {
                        val layer = host.findViewById<View>(R.id.player_chrome)
                        val title = children(layer).filterIsInstance<TextView>().first {
                            it.text.toString() == "StreamPlayer" && it.isLongClickable
                        }
                        opened = title.performLongClick()
                    }
                }
                if (!opened) SystemClock.sleep(75)
            } while (!opened && SystemClock.uptimeMillis() < readyBy)
            assertTrue("The filename should open playback options", opened)
            assertTrue(hasLabel("Playback options"))
            assertTrue(hasLabel("Audio"))
            assertTrue(hasLabel("Subtitles"))
            assertTrue(hasLabel("Extras"))
            val video = findLabel("Video")
            assertTrue("Video should open its category", click(video))
            assertTrue(hasLabel("Video quality"))
            assertTrue(hasLabel("Aspect ratio"))
        }
    }

    private fun hasLabel(text: String): Boolean = findLabel(text) != null

    private fun findLabel(text: String): AccessibilityNodeInfo? {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val deadline = SystemClock.uptimeMillis() + 4_000
        do {
            val nodes = automation.rootInActiveWindow?.findAccessibilityNodeInfosByText(text).orEmpty()
            nodes.firstOrNull { it.text?.toString() == text || it.contentDescription?.toString() == text }
                ?.let { return it }
            SystemClock.sleep(80)
        } while (SystemClock.uptimeMillis() < deadline)
        return null
    }

    private fun click(start: AccessibilityNodeInfo?): Boolean {
        var node = start
        while (node != null) {
            if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            node = node.parent
        }
        return false
    }

    private fun children(root: View): Sequence<View> = sequence {
        yield(root)
        if (root is ViewGroup) for (i in 0 until root.childCount) yieldAll(children(root.getChildAt(i)))
    }
}
