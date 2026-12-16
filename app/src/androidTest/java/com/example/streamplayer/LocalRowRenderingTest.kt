package com.example.streamplayer

import android.content.ContentValues
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class LocalRowRenderingTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun portraitLongMkvFilenameHasVisibleGlyphsWithoutBadgesInFolderAndGrid() {
        assumeTrue(Build.VERSION.SDK_INT >= 33)
        val runner = InstrumentationRegistry.getInstrumentation()
        val context = runner.targetContext
        val resolver = context.contentResolver
        val uid = SystemClock.uptimeMillis()
        val folder = "FiloraX Rendering $uid"
        val filename = "FiloraX-Matroska-Rendering-" + "1080p.WEB-DL.DDP5.1.".repeat(9) + "Sample.mkv"
        val label = filename.substringBeforeLast('.')
        val originalScale = shell("settings get system font_scale").trim()
        val store = StreamStore.get(context)
        waitFor { store.ready.value }
        val old = store.state.value.settings
        val defaultFields = AppSettings().localFields
        val media = checkNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, filename)
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/$folder")
            put(MediaStore.Video.Media.MIME_TYPE, "video/x-matroska")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }))
        var publishedOnRefresh: android.net.Uri? = null
        try {
            checkNotNull(resolver.openOutputStream(media)).use { output ->
                runner.context.assets.open("track-timing-fixture.mkv").use { it.copyTo(output) }
            }
            assertEquals(1, resolver.update(media, ContentValues().apply {
                put(MediaStore.Video.Media.IS_PENDING, 0)
            }, null, null))
            runner.uiAutomation.grantRuntimePermission(context.packageName, "android.permission.READ_MEDIA_VIDEO")
            shell("settings put system font_scale 1.35")
            setLibrary(store, "dark", "folders", "list", defaultFields)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
                waitFor {
                    var correct = false
                    scenario.onActivity { host ->
                        val cfg = host.resources.configuration
                        correct = cfg.orientation == Configuration.ORIENTATION_PORTRAIT && cfg.fontScale >= 1.3f
                    }
                    correct
                }
                waitForText(folder)
                compose.onNodeWithText(folder, useUnmergedTree = true).performTouchInput { click() }
                compose.onNodeWithTag("localLibraryList").assertIsDisplayed()
                assertFilenamePixels(label)

                setLibrary(store, "dark", "folders", "list", emptySet())
                assertFilenamePixels(label)
                // Publish another real video as the gesture is dispatched. The pending row
                // must not be visible beforehand; the refresh must retain this folder and render
                // both its original long name and the newly available video.
                val newName = "zz-available-after-refresh"
                val pending = checkNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, "$newName.mkv")
                    put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/$folder")
                    put(MediaStore.Video.Media.MIME_TYPE, "video/x-matroska")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }))
                publishedOnRefresh = pending
                checkNotNull(resolver.openOutputStream(pending)).use { output ->
                    runner.context.assets.open("track-timing-fixture.mkv").use { it.copyTo(output) }
                }
                assertTrue(compose.onAllNodesWithText(newName, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
                fun assertLocal(host: MainActivity): LocalFragment = host.supportFragmentManager
                    .findFragmentById(R.id.tab_content) as? LocalFragment ?: error("Local library was not open")
                lateinit var beforePull: LocalFragment
                var completed = 0
                scenario.onActivity { host ->
                    beforePull = assertLocal(host)
                    completed = beforePull.completedPullRefreshes
                }
                compose.onNodeWithTag("localLibraryList").performTouchInput { swipeDown(durationMillis = 500) }
                assertEquals(1, resolver.update(pending, ContentValues().apply {
                    put(MediaStore.Video.Media.IS_PENDING, 0)
                }, null, null))
                waitFor {
                    var finished = false
                    scenario.onActivity { host ->
                        val library = assertLocal(host)
                        finished = library === beforePull && library.completedPullRefreshes > completed
                    }
                    finished
                }
                waitForText(newName)
                assertFolderHeader(scenario, folder)
                assertFilenamePixels(label)
                setLibrary(store, "dark", "folders", "list", setOf("extension"))
                assertFilenamePixels(filename)

                setLibrary(store, "dark", "folders", "list", defaultFields + "size")
                val size = android.text.format.Formatter.formatShortFileSize(context,
                    runner.context.assets.open("track-timing-fixture.mkv").use { it.readBytes().size.toLong() })
                waitForText(size)
                assertFilenamePixels(label)
                setLibrary(store, "light", "folders", "list", defaultFields)
                waitFor {
                    var light = false
                    scenario.onActivity { host ->
                        light = (host.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                            Configuration.UI_MODE_NIGHT_NO
                    }
                    light
                }
                // Theme recreation should retain the open folder, and the title must contrast
                // against the Light background just as it does against Dark.
                assertFolderHeader(scenario, folder)
                assertFilenamePixels(label)

                // Exercise the same Quick Settings buttons a user sees inside a folder.
                selectFolderLayout(scenario, "Grid")
                compose.onNodeWithTag("localLibraryGrid").assertIsDisplayed()
                assertFolderHeader(scenario, folder)
                assertFilenamePixels(label)
                selectFolderLayout(scenario, "List")
                compose.onNodeWithTag("localLibraryList").assertIsDisplayed()
                assertFolderHeader(scenario, folder)
                scenario.onActivity { it.findViewById<android.view.View>(R.id.toolbar_folder_back).performClick() }

                setLibrary(store, "light", "videos", "grid", emptySet())
                compose.onNodeWithTag("localLibraryGrid").assertIsDisplayed()
                assertFilenamePixels(label)
                setLibrary(store, "light", "videos", "list", emptySet())
                compose.onNodeWithTag("localLibraryList").assertIsDisplayed()
                assertFilenamePixels(label)
            }
        } finally {
            // The MediaStore ownership can be revoked after fixture publication on
            // a disposable emulator. Cleanup must not mask the assertion in the test.
            listOfNotNull(publishedOnRefresh, media).forEach { fixture ->
                try {
                    resolver.delete(fixture, null, null)
                } catch (error: SecurityException) {
                    android.util.Log.w("FiloraXTest", "Could not remove disposable media fixture", error)
                }
            }
            store.mutate { state -> state.copy(settings = state.settings.copy(
                theme = old.theme, localView = old.localView, localLayout = old.localLayout, localFields = old.localFields)) }
            waitFor {
                store.state.value.settings.let {
                    it.theme == old.theme && it.localView == old.localView &&
                        it.localLayout == old.localLayout && it.localFields == old.localFields
                }
            }
            if (originalScale.matches(Regex("[0-9]+(\\.[0-9]+)?"))) {
                shell("settings put system font_scale $originalScale")
            } else shell("settings delete system font_scale")
        }
    }

    private fun selectFolderLayout(scenario: ActivityScenario<MainActivity>, label: String) {
        fun views(view: android.view.View): Sequence<android.view.View> = sequence {
            yield(view)
            if (view is android.view.ViewGroup) for (i in 0 until view.childCount) yieldAll(views(view.getChildAt(i)))
        }
        fun action(text: String): android.widget.TextView = android.view.inspector.WindowInspector
            .getGlobalWindowViews().asSequence().flatMap(::views)
            .filterIsInstance<android.widget.TextView>()
            .first { it.isShown && it.text.toString() == text }
        scenario.onActivity { host ->
            assertTrue(host.findViewById<android.view.View>(R.id.toolbar_quick_settings).performClick())
        }
        scenario.onActivity {
            val choice = action(label) as com.google.android.material.button.MaterialButton
            choice.performClick()
            assertTrue("Selected $label in Quick Settings", choice.isChecked)
            assertTrue(action("Done").performClick())
        }
        val store = StreamStore.get(InstrumentationRegistry.getInstrumentation().targetContext)
        waitFor { store.state.value.settings.localLayout == label.lowercase(java.util.Locale.ROOT) }
        compose.waitForIdle()
    }

    private fun assertFolderHeader(scenario: ActivityScenario<MainActivity>, name: String) {
        waitFor {
            var correct = false
            scenario.onActivity { host ->
                correct = host.findViewById<android.widget.TextView>(R.id.screen_title).text.toString() == name
            }
            correct
        }
    }

    private fun setLibrary(store: StreamStore, theme: String, mode: String, layout: String, fields: Set<String>) {
        store.mutate { state ->
            state.copy(settings = state.settings.copy(theme = theme, localView = mode,
                localLayout = layout, localFields = fields))
        }
        waitFor { store.state.value.settings.let {
            it.theme == theme && it.localView == mode && it.localLayout == layout && it.localFields == fields
        } }
        compose.waitForIdle()
    }

    private fun assertFilenamePixels(name: String) {
        waitForText(name)
        val title = compose.onNodeWithText(name, useUnmergedTree = true).assertIsDisplayed()
        val results = mutableListOf<TextLayoutResult>()
        title.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(results)) }
        val layout = results.single()
        assertTrue("Filename has no measured lines or no visible characters",
            layout.lineCount > 0 && layout.getLineEnd(0, visibleEnd = true) > layout.getLineStart(0) &&
                layout.getLineRight(0) - layout.getLineLeft(0) > 16f)
        assertTrue("Long filename should ellipsize within its actual text column",
            layout.isLineEllipsized(layout.lineCount - 1))
        assertGlyphPixels(title.captureToImage())
    }

    private fun assertGlyphPixels(image: ImageBitmap) {
        assertTrue("Title crop is not a usable text-sized area", image.width > 16 && image.height > 12)
        val pixels = image.toPixelMap()
        fun luminance(x: Int, y: Int): Float = pixels[x, y].let { it.red * .2126f + it.green * .7152f + it.blue * .0722f }
        // The title bounds capture only the label. Use edges for background, and require
        // several columns of real high-contrast pixels rather than trusting semantics alone.
        val edge = (luminance(0, 0) + luminance(image.width - 1, image.height - 1)) / 2
        var ink = 0
        var inkColumns = 0
        for (x in 2 until image.width - 2) {
            var column = false
            for (y in 2 until image.height - 2) {
                if (abs(luminance(x, y) - edge) > .25f) {
                    ink++
                    column = true
                }
            }
            if (column) inkColumns++
        }
        assertTrue("Filename produced no visible glyphs in the actual emulator pixels", ink >= 40 && inkColumns >= 12)
    }

    private fun waitForText(value: String) {
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithText(value, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitFor(condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < end) {
            if (condition()) return
            SystemClock.sleep(50)
        }
        assertTrue(condition())
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command),
        ).bufferedReader().use { it.readText() }
}
