package com.example.streamplayer

import android.content.res.Configuration
import android.view.View
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import dev.anilbeesetti.nextplayer.core.ui.R as NextR
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.bottomnavigation.BottomNavigationView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HistoryTabTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun watchHistoryMenuClearsAndPausesWithoutChangingVaultOrNetworkPreference() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = StreamStore.get(context)
        compose.waitUntil(10_000) { store.ready.value }
        val initial = store.state.value
        val entry = HistoryEntry(StreamEntry(
            url = "https://example.test/samples/index.m3u8?token=not-for-display",
            title = "History fixture", referer = "https://example.test/secret-history-referer",
        ), playedAt = 1000L, positionMs = 23000L)
        try {
            store.mutate { current ->
                current.copy(settings = current.settings.copy(localWatchHistory = true, networkWatchHistory = false),
                    history = listOf(entry))
            }
            compose.waitUntil(10_000) { store.state.value.history == listOf(entry) }
            ActivityScenario.launch(MainActivity::class.java).use { activity ->
                activity.onActivity { host ->
                    host.findViewById<BottomNavigationView>(R.id.bottom_nav).selectedItemId = R.id.tab_history
                    assertTrue(host.findViewById<View>(R.id.historyLockedCard).isShown)
                    assertTrue(host.findViewById<View>(R.id.toolbar_action).isShown)
                }
                compose.onNodeWithTag("historyList").assertIsDisplayed()
                compose.onNodeWithText("History fixture").assertIsDisplayed()
                assertTrue(compose.onAllNodesWithText("secret-history-referer", substring = true).fetchSemanticsNodes().isEmpty())
                assertTrue(compose.onAllNodesWithText("not-for-display", substring = true).fetchSemanticsNodes().isEmpty())

                openMenu()
                compose.onNodeWithText(context.getString(NextR.string.clear_history)).performClick()
                compose.onNodeWithText(context.getString(NextR.string.cancel)).performClick()
                compose.onNodeWithText("History fixture").assertIsDisplayed()

                openMenu()
                compose.onNodeWithText(context.getString(NextR.string.turn_off_watch_history)).performClick()
                compose.onNode(hasText(context.getString(NextR.string.turn_off_watch_history)) and hasClickAction()).performClick()
                compose.waitUntil(10_000) { !store.state.value.settings.localWatchHistory && store.state.value.history.isEmpty() }
                compose.onNodeWithText(context.getString(NextR.string.watch_history_turned_off)).assertIsDisplayed()
                assertEquals(false, store.state.value.settings.networkWatchHistory)

                openMenu()
                compose.onNodeWithText(context.getString(NextR.string.turn_on_watch_history)).performClick()
                compose.onNode(hasText(context.getString(NextR.string.turn_on_watch_history)) and hasClickAction()).performClick()
                compose.waitUntil(10_000) { store.state.value.settings.localWatchHistory }
                compose.onNodeWithText(context.getString(NextR.string.no_watch_history)).assertIsDisplayed()
            }
        } finally {
            store.mutate { current -> current.copy(settings = current.settings.copy(
                localWatchHistory = initial.settings.localWatchHistory,
                networkWatchHistory = initial.settings.networkWatchHistory,
            ), history = initial.history) }
        }
    }

    @Test fun historyHeaderOverflowRowsAndEmptyStatesHaveRenderedContrastInDarkAndLight() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = StreamStore.get(context)
        compose.waitUntil(10_000) { store.ready.value }
        val initial = store.state.value
        val row = HistoryEntry(StreamEntry(url = "https://example.test/history.mp4",
            title = "History contrast fixture"), 1L, 0L)
        try {
            listOf("dark", "light").forEach { theme ->
                store.mutate { current -> current.copy(
                    settings = current.settings.copy(theme = theme, palette = "ocean", localWatchHistory = true),
                    history = listOf(row),
                ) }
                compose.waitUntil(10_000) { store.state.value.settings.theme == theme && store.state.value.history == listOf(row) }
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    val expected = if (theme == "dark") Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                    compose.waitUntil(10_000) {
                        var matches = false
                        scenario.onActivity { host ->
                            matches = (host.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == expected
                        }
                        matches
                    }
                    var historyBackground = 0
                    scenario.onActivity { host ->
                        host.findViewById<BottomNavigationView>(R.id.bottom_nav).selectedItemId = R.id.tab_history
                        historyBackground = filoraXColorScheme(host.findViewById<View>(R.id.historyContent)).background.toArgb()
                    }
                    assertContrast(theme, "header", compose.onNodeWithText(context.getString(NextR.string.history)))
                    assertContrast(theme, "overflow", compose.onNodeWithTag("historyMenu"), minRatio = 3f)
                    assertContrast(theme, "row", compose.onNodeWithText("History contrast fixture", useUnmergedTree = true))
                    val swipeRow = compose.onNodeWithTag("historyRow")
                    val rowPixels = swipeRow.captureToImage().toPixelMap()
                    listOf(1 to 1, rowPixels.width - 2 to 1, 1 to rowPixels.height - 2,
                        rowPixels.width - 2 to rowPixels.height - 2).forEach { (x, y) ->
                        assertEquals("$theme history card corner should show the screen background",
                            historyBackground, rowPixels[x, y].toArgb())
                    }
                    swipeRow.performTouchInput { swipeRight() }
                    compose.waitUntil(10_000) {
                        compose.onAllNodesWithText(context.getString(NextR.string.no_watch_history)).fetchSemanticsNodes().isNotEmpty()
                    }
                    assertContrast(theme, "empty label", compose.onNodeWithText(context.getString(NextR.string.no_watch_history)))
                    store.mutate { current -> current.copy(settings = current.settings.copy(localWatchHistory = false)) }
                    compose.waitUntil(10_000) {
                        compose.onAllNodesWithText(context.getString(NextR.string.watch_history_turned_off)).fetchSemanticsNodes().isNotEmpty()
                    }
                    assertContrast(theme, "paused label", compose.onNodeWithText(context.getString(NextR.string.watch_history_turned_off)))
                }
            }
        } finally {
            store.mutate { it.copy(settings = initial.settings, history = initial.history) }
            compose.waitUntil(10_000) { store.state.value.settings == initial.settings && store.state.value.history == initial.history }
        }
    }

    private fun assertContrast(theme: String, label: String, node: SemanticsNodeInteraction, minRatio: Float = 4.5f) {
        val pixels = node.assertIsDisplayed().captureToImage().toPixelMap()
        // The bounds are just text or an icon button. The most frequent color is the
        // actual painted background; require several solid, visible foreground pixels.
        val colors = mutableMapOf<Int, Pair<Float, Int>>()
        for (y in 1 until pixels.height - 1) for (x in 1 until pixels.width - 1) {
            val color = pixels[x, y]
            val argb = color.toArgb()
            val existing = colors[argb]
            colors[argb] = if (existing == null) color.luminance() to 1 else existing.first to existing.second + 1
        }
        val background = colors.values.maxBy { it.second }.first
        val lit = colors.values.sumOf { (foreground, count) ->
            val ratio = (maxOf(foreground, background) + .05f) / (minOf(foreground, background) + .05f)
            if (ratio >= minRatio) count else 0
        }
        assertTrue("$theme $label had fewer than 12 rendered pixels at ${minRatio}:1 contrast", lit >= 12)
    }

    private fun openMenu() = compose.onNodeWithTag("historyMenu").performClick()
}
