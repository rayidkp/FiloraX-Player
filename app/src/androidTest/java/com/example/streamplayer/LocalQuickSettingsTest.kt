package com.example.streamplayer

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.TextView
import androidx.appcompat.app.AppCompatDelegate
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LocalQuickSettingsTest {
    @Test fun homeQuickSettingsExposeLibraryModesAndSaveGrid() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync { AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES) }
        val store = StreamStore.get(instrumentation.targetContext)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { host ->
                assertTrue(host.findViewById<View>(R.id.toolbar_quick_settings).performClick())
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity {
                listOf("Quick Settings", "Tree", "Folders", "Videos", "List", "Grid", "Fields").forEach { label ->
                    assertTrue("Missing Quick Settings control: $label", visibleText(label) != null)
                }
                val grid = visibleText("Grid") as? com.google.android.material.button.MaterialButton
                    ?: error("Missing Grid segment")
                grid.performClick()
                assertTrue("Grid segment should be checked after tapping it", grid.isChecked)
                assertTrue(visibleText("Done")?.performClick() == true)
            }
            val until = SystemClock.uptimeMillis() + 5_000
            while (store.state.value.settings.localLayout != "grid" && SystemClock.uptimeMillis() < until) SystemClock.sleep(50)
            try {
                assertTrue(store.state.value.settings.localLayout == "grid")
            } finally {
                store.mutate { it.copy(settings = it.settings.copy(localLayout = "list")) }
            }
        }
    }
    private fun visibleText(label: String): TextView? = WindowInspector.getGlobalWindowViews().asSequence()
        .flatMap(::views).filterIsInstance<TextView>().firstOrNull { it.isShown && it.text.toString() == label }
    private fun views(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(views(view.getChildAt(index)))
    }
}
