package com.example.streamplayer

import android.os.SystemClock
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
    @Test fun filenameOpensCategoriesAndVideoKeepsItsOwnActions() {
        ActivityScenario.launch(PlayerActivity::class.java).use { scenario ->
            val readyBy = SystemClock.uptimeMillis() + 5_000
            var opened = false
            do {
                var ready = false
                scenario.onActivity { ready = it.controller != null }
                if (ready) {
                    val root = InstrumentationRegistry.getInstrumentation().uiAutomation.rootInActiveWindow
                    val title = root?.let(::accessibilityChildren)?.firstOrNull { node ->
                        node.isLongClickable && node.actionList.any {
                            it.id == AccessibilityNodeInfo.ACTION_LONG_CLICK
                        }
                    }
                    opened = title?.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK) == true
                }
                if (!opened) SystemClock.sleep(75)
            } while (!opened && SystemClock.uptimeMillis() < readyBy)
            assertTrue("The filename should open playback options", opened)
            awaitWindow(scenario, "Playback options")
            awaitWindow(scenario, "Audio")
            awaitWindow(scenario, "Subtitles")
            awaitWindow(scenario, "Extras")
            scenario.onActivity {
                val video = findLabel("Video")
                assertTrue("Video should open its category", click(video))
            }
            awaitWindow(scenario, "Video quality")
            awaitWindow(scenario, "Aspect ratio")
        }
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
