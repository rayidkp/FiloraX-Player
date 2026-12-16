package com.example.streamplayer

import android.content.res.Configuration
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.AdapterView
import android.widget.TextView
import androidx.appcompat.app.AppCompatDelegate
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.color.MaterialColors
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppearanceRegressionTest {
    @Test fun realSettingsStayResponsiveThroughPaletteAndThemeChanges() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = StreamStore.get(context)
        await("settings loaded") { store.ready.value }
        val original = store.state.value.settings
        try {
            assertTrue(runBlocking { store.mutateAndAwait { it.copy(settings = original.copy(theme = "system", palette = "classic")) } })
            ActivityScenario.launch(MainActivity::class.java).use { activity ->
                await("system mode and main UI") { activity.matches {
                    it.delegate.localNightMode == AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM &&
                        it.findViewById<View>(R.id.bottom_nav).isShown
                } }
                activity.onActivity { assertTrue(it.findViewById<View>(R.id.toolbar_action).performClick()) }
                tap(activity, "Appearance")
                tap(activity, "Color palette")
                tap(activity, "Ocean")
                await("new Activity applies Ocean without leaving Settings") {
                    store.state.value.settings.palette == "ocean" &&
                        activity.matches { matchesPalette(it, R.style.StreamPalette_Ocean) && hasLabel("Color palette") }
                }
                tap(activity, "Theme")
                tap(activity, "Dark")
                await("Dark and Ocean coexist") {
                    store.state.value.settings.theme == "dark" && activity.matches {
                        night(it) == Configuration.UI_MODE_NIGHT_YES && matchesPalette(it, R.style.StreamPalette_Ocean)
                    }
                }
                tap(activity, "Color palette")
                tap(activity, "Lavender")
                await("palette can be switched again inside Settings") {
                    store.state.value.settings.palette == "lavender" &&
                        activity.matches { matchesPalette(it, R.style.StreamPalette_Lavender) && hasLabel("Color palette") }
                }
                tap(activity, "Theme")
                tap(activity, "System")
                await("returns to Follow System without losing Lavender") {
                    store.state.value.settings.theme == "system" && activity.matches {
                        it.delegate.localNightMode == AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM &&
                            matchesPalette(it, R.style.StreamPalette_Lavender)
                    }
                }
            }
            ActivityScenario.launch(MainActivity::class.java).use { reopened ->
                await("reopened app uses the saved appearance") {
                    reopened.matches {
                        it.delegate.localNightMode == AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM &&
                            matchesPalette(it, R.style.StreamPalette_Lavender)
                    }
                }
            }
        } finally {
            assertTrue(runBlocking { store.mutateAndAwait { it.copy(settings = original) } })
        }
    }

    private fun night(host: MainActivity) = host.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK

    private fun matchesPalette(host: MainActivity, style: Int): Boolean {
        val nav = host.findViewById<View>(R.id.bottom_nav)
        val attr = androidx.appcompat.R.attr.colorPrimary
        val expected = MaterialColors.getColor(ContextThemeWrapper(host, style), attr, 0)
        return expected != 0 && MaterialColors.getColor(nav, attr) == expected
    }

    private fun tap(activity: ActivityScenario<MainActivity>, label: String) {
        await("UI exposes $label") { activity.matches { hasLabel(label) } }
        var clicked = false
        activity.onActivity {
            var candidate: View? = textViews().firstOrNull { it.text.toString() == label }
            while (candidate != null && !clicked) {
                val parent = candidate.parent as? View
                if (parent is AdapterView<*>) {
                    val position = parent.getPositionForView(candidate)
                    if (position != AdapterView.INVALID_POSITION) {
                        clicked = parent.performItemClick(candidate, position, parent.getItemIdAtPosition(position))
                    }
                } else if (candidate.isClickable) clicked = candidate.performClick()
                candidate = parent
            }
        }
        assertTrue("Could not activate $label", clicked)
    }

    private fun hasLabel(text: String) = textViews().any { it.text.toString() == text }
    private fun textViews() = WindowInspector.getGlobalWindowViews().asSequence().flatMap(::walk)
        .filterIsInstance<TextView>().filter { it.isShown && it.width > 0 }

    private fun walk(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(walk(view.getChildAt(i)))
    }

    private fun ActivityScenario<MainActivity>.matches(check: (MainActivity) -> Boolean): Boolean {
        var result = false
        runCatching { onActivity { result = check(it) } }
        return result
    }

    private fun await(message: String, predicate: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 8_000L
        do {
            if (predicate()) return
            SystemClock.sleep(75)
        } while (SystemClock.uptimeMillis() < deadline)
        assertTrue(message, false)
    }
}
