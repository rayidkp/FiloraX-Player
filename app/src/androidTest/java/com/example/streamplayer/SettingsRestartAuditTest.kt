package com.example.streamplayer

import android.content.res.Configuration
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.GridView
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in. Run on a disposable emulator, using two instrumentation sessions with a force-stop. */
@RunWith(AndroidJUnit4::class)
class SettingsRestartAuditTest {
    private val runner get() = InstrumentationRegistry.getInstrumentation()
    private val store get() = StreamStore.get(runner.targetContext)

    private val expected = AppSettings(
        theme = "light", palette = "ocean", highContrastDark = true,
        localView = "videos", localLayout = "grid", localSort = "size", localDescending = true,
        localFields = setOf("duration", "folderDuration", "path", "size"),
        localExcludedFolders = setOf("Movies/FiloraX Audit Excluded"), localLastPlayed = false,
        localNewMediaDays = 7, localWatchHistory = true, networkWatchHistory = false,
        localGenerateThumbnails = true, localThumbnailMode = "hybrid", localThumbnailPositionPercent = 42,
    )

    @Test fun writeFixture() {
        requirePhase("write")
        eventually("DataStore loaded") { store.ready.value }
        val seed = expected.copy(theme = "dark", localLayout = "list", networkWatchHistory = true)
        store.mutate { current -> current.copy(settings = seed) }
        eventually("fixture seed committed") { store.state.value.settings == seed }
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            openSettings(activity)
            openCategory(activity, "Appearance")
            onMainAfterIdle(activity) {
                assertTrue(findText("Theme").clickRow())
            }
            onMainAfterIdle(activity) { assertTrue(findText("Light").clickRow()) }
            eventually("Theme UI wrote Light") { store.state.value.settings.theme == "light" }
            eventually("AppCompat applies Light") { isLight(activity) }
            backInSettings(activity)
            openCategory(activity, "Media library")
            onMainAfterIdle(activity) {
                val control = switch("Include network media")
                assertTrue(control.isChecked)
                assertTrue(control.performClick())
            }
            eventually("Library history UI disabled network recording") { !store.state.value.settings.networkWatchHistory }

            // Start a new ActivityScenario to return directly to Local without manipulating the
            // previous Settings back stack after the configuration-triggered Activity recreation.
        }
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            onMainAfterIdle(activity) { assertTrue(it.findViewById<View>(R.id.toolbar_quick_settings).performClick()) }
            onMainAfterIdle(activity) {
                assertTrue((findText("Grid") as MaterialButton).performClick())
                assertTrue(findText("Done").performClick())
            }
            eventually("Quick Settings UI committed Grid and all fixture settings") { store.state.value.settings == expected }
        }
    }

    @Test fun verifyAfterRestart() {
        requirePhase("verify")
        eventually("DataStore reloaded in a new process") { store.ready.value }
        assertEquals(expected, store.state.value.settings)
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            eventually("Restored theme applies Light after cold start") { isLight(activity) }
            eventually("Restored Grid drives actual column count") {
                var match = false
                activity.onActivity { host ->
                    val grid = walk(host.window.decorView).filterIsInstance<GridView>().firstOrNull { it.isShown }
                    match = grid?.numColumns == if (host.resources.configuration.screenWidthDp >= 600) 3 else 2
                }
                match
            }
            openSettings(activity)
            openCategory(activity, "Appearance")
            onMainAfterIdle(activity) {
                findText("Light")
                findText("Ocean")
                assertTrue(switch("High-contrast dark theme").isChecked)
            }
            backInSettings(activity)
            openCategory(activity, "Media library")
            onMainAfterIdle(activity) {
                findText("7 days")
                findText("Smart · 42% fallback")
                assertFalse(switch("Show last-played marker").isChecked)
                assertFalse(switch("Include network media").isChecked)
            }
        }
    }

    private fun requirePhase(expected: String) {
        assumeTrue("Opt-in restart audit phase", InstrumentationRegistry.getArguments().getString("restartAuditPhase") == expected)
        assumeTrue("WindowInspector requires API 29", Build.VERSION.SDK_INT >= 29)
    }

    private fun openSettings(activity: ActivityScenario<MainActivity>) = onMainAfterIdle(activity) {
        assertTrue(it.findViewById<View>(R.id.toolbar_action).performClick())
        it.supportFragmentManager.executePendingTransactions()
    }

    private fun backInSettings(activity: ActivityScenario<MainActivity>) = onMainAfterIdle(activity) {
        assertTrue(it.findViewById<View>(R.id.toolbar_folder_back).performClick())
    }

    private fun openCategory(activity: ActivityScenario<MainActivity>, label: String) = onMainAfterIdle(activity) { host ->
        val settings = host.findViewById<View>(R.id.settings_cards)
        val card = walk(settings).first { it.contentDescription?.startsWith("$label,") == true }
        assertTrue(card.performClick())
    }

    private fun isLight(activity: ActivityScenario<MainActivity>): Boolean {
        var light = false
        activity.onActivity {
            light = (it.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_NO
        }
        return light
    }

    private fun onMainAfterIdle(activity: ActivityScenario<MainActivity>, block: (MainActivity) -> Unit) {
        runner.waitForIdleSync()
        activity.onActivity { block(it) }
    }

    private fun eventually(description: String, condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < end) {
            if (condition()) return
            SystemClock.sleep(50)
        }
        assertTrue(description, condition())
    }

    private fun View.clickRow(): Boolean {
        var view: View? = this
        while (view != null && !view.isClickable) view = view.parent as? View
        return view?.performClick() == true
    }

    private fun windows() = WindowInspector.getGlobalWindowViews().asSequence().flatMap(::walk)

    private fun findText(value: String): TextView = windows().filterIsInstance<TextView>()
        .first { it.isShown && it.text.toString() == value }

    private fun switch(label: String): MaterialSwitch = windows().filterIsInstance<MaterialSwitch>()
        .first { it.isShown && it.contentDescription == label }

    private fun walk(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(walk(view.getChildAt(index)))
    }
}
