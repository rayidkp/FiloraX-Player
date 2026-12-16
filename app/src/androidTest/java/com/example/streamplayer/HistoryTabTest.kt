package com.example.streamplayer

import android.view.View
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import dev.anilbeesetti.nextplayer.core.ui.R as NextR
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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

    private fun openMenu() = compose.onNodeWithTag("historyMenu").performClick()
}
