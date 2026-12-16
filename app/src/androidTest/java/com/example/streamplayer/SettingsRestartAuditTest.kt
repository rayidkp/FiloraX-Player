package com.example.streamplayer

import android.content.ContentValues
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import com.google.android.material.R as MaterialR
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.MaterialColors
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Opt-in. Run on a disposable emulator, using two instrumentation sessions with a force-stop. */
@RunWith(AndroidJUnit4::class)
class SettingsRestartAuditTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val runner get() = InstrumentationRegistry.getInstrumentation()
    private val store get() = StreamStore.get(runner.targetContext)

    private val expected = AppSettings(
        theme = "dark", palette = "ocean",
        localView = "videos", localLayout = "grid", localSort = "size", localDescending = true,
        localFields = setOf("duration", "folderDuration", "path", "size"),
        localExcludedFolders = setOf("primary:movies/filorax audit excluded"), localLastPlayed = false,
        localWatchHistory = true, networkWatchHistory = false, localGenerateThumbnails = false,
        resumeMode = "always", autoplayNext = false, defaultPlaybackSpeed = 1.25f, playerOrientation = "portrait",
        rememberTracks = true, autoPip = true, backgroundPlay = true, audioLanguage = "ml", subtitleLanguage = "en",
        subtitlePreferences = SubtitlePreferences(sizeSp = 32, background = true), volumeBoostEnabled = true,
        playerInteraction = PlayerInteractionSettings(volumeSwipe = false, brightnessSwipe = false,
            horizontalSeek = false, pinchZoom = false, doubleTap = "seek", seekSeconds = 15, seekBarPreview = false, material3Controls = true),
    )

    @Test fun writeFixture() {
        requirePhase("write")
        eventually("DataStore loaded") { store.ready.value }
        val seed = expected.copy(theme = "light", localLayout = "list", networkWatchHistory = true,
            playerInteraction = expected.playerInteraction.copy(material3Controls = false))
        store.mutate { current -> current.copy(settings = seed) }
        eventually("fixture seed committed") { store.state.value.settings == seed }
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            eventually("Seed Light applied") { hasNightMode(activity, Configuration.UI_MODE_NIGHT_NO) }
            openSettings(activity)
            openCategory(activity, "Appearance")
            onMainAfterIdle(activity) {
                assertTrue(findText("Theme").clickRow())
            }
            onMainAfterIdle(activity) { assertTrue(findText("Dark").clickRow()) }
            eventually("Theme UI wrote Dark") { store.state.value.settings.theme == "dark" }
            eventually("AppCompat applies Dark") { hasNightMode(activity, Configuration.UI_MODE_NIGHT_YES) }
            backInSettings(activity)
            openCategory(activity, "Media library")
            onMainAfterIdle(activity) {
                val control = switch("Include network media")
                assertTrue(control.isEnabled && control.isChecked)
                // CompoundButton toggles even when View.performClick() reports no OnClickListener.
                // Exercise the Settings row's explicit click path and check the actual new state.
                assertTrue((control.parent as View).performClick())
                assertFalse(control.isChecked)
            }
            eventually("Library history UI disabled network recording") { !store.state.value.settings.networkWatchHistory }

            backInSettings(activity)
            openCategory(activity, "Player")
            assertFalse(store.state.value.settings.playerInteraction.material3Controls)
            clickPlayerSetting("Material 3 player controls")
            eventually("Controller style UI enabled Material 3") { store.state.value.settings.playerInteraction.material3Controls }

            // Start a new ActivityScenario to return directly to Local without manipulating the
            // previous Settings back stack after the configuration-triggered Activity recreation.
        }
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            onMainAfterIdle(activity) { assertTrue(it.findViewById<View>(R.id.toolbar_quick_settings).performClick()) }
            onMainAfterIdle(activity) {
                val grid = findText("Grid") as MaterialButton
                assertFalse(grid.isChecked)
                grid.performClick()
                assertTrue(grid.isChecked)
                assertTrue(findText("Done").performClick())
            }
            eventually("Quick Settings UI committed Grid and all fixture settings") { store.state.value.settings == expected }
        }
    }

    @Test fun verifyAfterRestart() {
        requirePhase("verify")
        eventually("DataStore reloaded in a new process") { store.ready.value }
        assertEquals(expected, store.state.value.settings)
        withLocalVideos { fixtureNames ->
            ActivityScenario.launch(MainActivity::class.java).use { activity ->
                eventually("Restored Dark applies the Ocean theme after cold start") {
                    var match = false
                    activity.onActivity { host ->
                        val nav = host.findViewById<View>(R.id.bottom_nav)
                        val themePrimary = MaterialColors.getColor(nav, androidx.appcompat.R.attr.colorPrimary)
                        val oceanPrimary = MaterialColors.getColor(
                            android.view.ContextThemeWrapper(host, R.style.StreamPalette_Ocean),
                            androidx.appcompat.R.attr.colorPrimary, 0,
                        )
                        match = themePrimary == oceanPrimary
                    }
                    match && hasNightMode(activity, Configuration.UI_MODE_NIGHT_YES)
                }
                // Exercise the visible layout after process restart, rather than checking an XML
                // GridView that no longer owns this tab. A list would place these on different rows.
                compose.waitUntil(timeoutMillis = 10_000) {
                    fixtureNames.all { name ->
                        compose.onAllNodesWithText(name, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                    }
                }
                compose.onNodeWithTag("localLibraryGrid").assertIsDisplayed()
                val (first, second) = fixtureNames.map { name ->
                    compose.onNodeWithText(name, useUnmergedTree = true)
                        .assertIsDisplayed().getUnclippedBoundsInRoot()
                }
                assertEquals(first.top, second.top)
                assertTrue("Restored Grid places both videos side by side", first.left != second.left)
                openSettings(activity)
                openCategory(activity, "Appearance")
                onMainAfterIdle(activity) {
                    findText("Dark")
                    findText("Ocean")
                    assertFalse(windows().any { it.contentDescription == "AMOLED Black" })
                }
                if (DynamicColors.isDynamicColorAvailable()) {
                    onMainAfterIdle(activity) { assertTrue(findText("Color palette").clickRow()) }
                    onMainAfterIdle(activity) {
                        findText("Dynamic Color")
                        assertTrue(findText("Cancel").performClick())
                    }
                }
                backInSettings(activity)
                openCategory(activity, "Media library")
                onMainAfterIdle(activity) {
                    assertFalse(switch("Show last-played marker").isChecked)
                    assertFalse(switch("Include network media").isChecked)
                    assertFalse(switch("Generate thumbnails").isChecked)
                    assertFalse(windows().filterIsInstance<TextView>().any { it.isShown && it.text == "Mark newly added media" })
                }
                backInSettings(activity)
                openCategory(activity, "Player")
                playerSetting("Always")
                playerSetting("Material 3 player controls")
                clickPlayerSetting("Gestures")
                playerSetting("Seek swipe")
                backInSettings(activity)
                playerSetting("Always")
                playerSetting("1.25×")
                onMainAfterIdle(activity) {
                    val scroll = it.findViewById<androidx.core.widget.NestedScrollView>(R.id.settings_scroll)
                    scroll.scrollTo(0, scroll.getChildAt(0).height)
                }
                playerSetting("Portrait")
                playerSetting("Autoplay next")
                playerSetting("Automatic picture-in-picture")
                playerSetting("Background play")
                val playback = store.state.value.settings
                assertTrue(playback.playerInteraction.material3Controls)
                assertFalse(playback.autoplayNext)
                assertTrue(playback.autoPip)
                assertTrue(playback.backgroundPlay)
                backInSettings(activity)
                openCategory(activity, "Audio")
                onMainAfterIdle(activity) {
                    findText(preferredLanguageLabel("ml"))
                    assertTrue(switch("Volume boost").isChecked)
                }
                backInSettings(activity)
                openCategory(activity, "Subtitles")
                onMainAfterIdle(activity) {
                    findText(preferredLanguageLabel("en"))
                    findText("32 sp")
                    assertTrue(switch("Subtitle background").isChecked)
                }
            }
        }
        verifyPlayerEffects()
    }

    private fun withLocalVideos(block: (List<String>) -> Unit) {
        val context = runner.targetContext
        val permission = if (Build.VERSION.SDK_INT >= 33) "android.permission.READ_MEDIA_VIDEO"
            else "android.permission.READ_EXTERNAL_STORAGE"
        runner.uiAutomation.grantRuntimePermission(context.packageName, permission)
        val resolver = context.contentResolver
        val fixtures = mutableListOf<Uri>()
        val names = listOf("AuditA.mkv", "AuditB.mkv")
        try {
            names.forEach { name ->
                val uri = checkNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, name)
                    put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/FiloraX Restart Audit")
                    put(MediaStore.Video.Media.MIME_TYPE, "video/x-matroska")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }))
                fixtures.add(uri)
                checkNotNull(resolver.openOutputStream(uri)).use { output ->
                    runner.context.assets.open("track-timing-fixture.mkv").use { it.copyTo(output) }
                }
                assertEquals(1, resolver.update(uri, ContentValues().apply {
                    put(MediaStore.Video.Media.IS_PENDING, 0)
                }, null, null))
            }
            block(names.map { it.substringBeforeLast('.') })
        } finally {
            fixtures.forEach { resolver.delete(it, null, null) }
        }
    }

    @OptIn(UnstableApi::class)
    private fun verifyPlayerEffects() {
        val app = runner.targetContext.applicationContext as FiloraXApplication
        eventually("The actual Next Player preferences observe saved FiloraX settings after process restart") {
            val prefs = app.playerPreferences.playerPreferences.value
            prefs.defaultPlaybackSpeed == 1.25f &&
                prefs.useMaterialYouControls && prefs.preferredSubtitleLanguage == "en" &&
                prefs.preferredAudioLanguage == "ml" && prefs.subtitleTextSize == 32 &&
                prefs.subtitleBackground && prefs.seekIncrement == 15 &&
                !prefs.enableBrightnessSwipeGesture && !prefs.enableVolumeSwipeGesture &&
                !prefs.useSeekControls && !prefs.useZoomControls &&
                prefs.playerScreenOrientation == dev.anilbeesetti.nextplayer.core.model.ScreenOrientation.PORTRAIT
        }

        val context = runner.targetContext
        val file = File.createTempFile("restart-audit-", ".wav", context.cacheDir)
        try {
            val samples = 8_000 * 3
            file.writeBytes(ByteBuffer.allocate(44 + samples * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray()); putInt(36 + samples * 2)
                put("WAVEfmt ".toByteArray()); putInt(16)
                putShort(1); putShort(1); putInt(8_000); putInt(16_000); putShort(2); putShort(16)
                put("data".toByteArray()); putInt(samples * 2)
            }.array())
            val languages = TrackSelectionParameters.DEFAULT.buildUpon()
                .setPreferredAudioLanguage("ml").setPreferredTextLanguage("en").build()
            val fixture = StreamEntry(url = Uri.fromFile(file).toString(), title = "Restart audit silence")
            ActivityScenario.launch<PlayerActivity>(PlayerActivity.intent(context, listOf(fixture), 0, 0L, false, 0)).use { activity ->
                eventually("Fresh local player session applies saved speed, language preferences and orientation") {
                    var match = false
                    activity.onActivity { host ->
                        val player = host.controller
                        match = player != null &&
                            (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_ENDED) &&
                            player.playbackParameters.speed == 1.25f &&
                            player.trackSelectionParameters.preferredAudioLanguages == languages.preferredAudioLanguages &&
                            player.trackSelectionParameters.preferredTextLanguages == languages.preferredTextLanguages &&
                            host.requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                    }
                    match
                }
                activity.onActivity { it.controller?.pause() }
            }
        } finally {
            file.delete()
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

    private fun hasNightMode(activity: ActivityScenario<MainActivity>, mode: Int): Boolean {
        var matches = false
        activity.onActivity {
            matches = (it.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == mode
        }
        return matches
    }

    private fun playerSetting(label: String): android.view.accessibility.AccessibilityNodeInfo {
        var match: android.view.accessibility.AccessibilityNodeInfo? = null
        fun search(node: android.view.accessibility.AccessibilityNodeInfo?): android.view.accessibility.AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.isVisibleToUser && node.text?.lineSequence()?.any { it == label } == true) return node
            for (index in 0 until node.childCount) {
                search(node.getChild(index))?.let { return it }
            }
            return null
        }
        eventually("Player settings displays $label") {
            match = search(runner.uiAutomation.rootInActiveWindow)
            match != null
        }
        return requireNotNull(match)
    }

    private fun clickPlayerSetting(label: String) {
        val row = generateSequence(playerSetting(label)) { it.parent }.first { it.isEnabled && it.isClickable }
        assertTrue(row.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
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
        var parent: View? = this
        while (parent != null) {
            if (parent is android.widget.ListView) {
                val position = parent.getPositionForView(this)
                val row = parent.getChildAt(position - parent.firstVisiblePosition)
                if (position != android.widget.AdapterView.INVALID_POSITION && row != null) {
                    return parent.performItemClick(row, position, parent.adapter.getItemId(position))
                }
            }
            parent = parent.parent as? View
        }
        var view: View? = this
        while (view != null && !view.isClickable) view = view.parent as? View
        return view?.performClick() == true
    }

    private fun windows() = WindowInspector.getGlobalWindowViews().asSequence().flatMap(::walk)

    private fun findText(value: String): TextView = windows().filterIsInstance<TextView>()
        .first { it.isShown && it.text.toString() == value }

    private fun switch(label: String): MaterialSwitch = windows().filterIsInstance<MaterialSwitch>()
        .first { it.isShown && (it.contentDescription == label || it.contentDescription?.startsWith("$label, ") == true) }

    private fun walk(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(walk(view.getChildAt(index)))
    }
}
