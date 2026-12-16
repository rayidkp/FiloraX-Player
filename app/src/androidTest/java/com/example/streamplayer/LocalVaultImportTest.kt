package com.example.streamplayer

import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.HorizontalScrollView
import android.widget.TextView
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.anilbeesetti.nextplayer.core.data.repository.VaultPinRepository
import dev.anilbeesetti.nextplayer.core.data.repository.VaultRepository
import dev.anilbeesetti.nextplayer.core.database.dao.HiddenVideoDao
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import java.io.File

@RunWith(AndroidJUnit4::class)
class LocalVaultImportTest {
    @get:Rule val compose = createEmptyComposeRule()

    /** Uses only generated media and a dedicated emulator app profile, never a personal PIN. */
    @Test fun longPressImportsCopyOnlyAfterVaultPin() {
        assumeTrue(Build.VERSION.SDK_INT >= 33)
        val runner = InstrumentationRegistry.getInstrumentation()
        val context = runner.targetContext
        val resolver = context.contentResolver
        val dependencies = GlobalContext.get()
        val pins = dependencies.get<VaultPinRepository>()
        val vault = dependencies.get<VaultRepository>()
        val dao = dependencies.get<HiddenVideoDao>()
        val fixturePin = "6248"
        // Do not replace an existing PIN. Test installs may retain the same fixture PIN.
        val fresh = runBlocking { !pins.hasPinSet() }
        assumeTrue("Use an isolated app profile for vault tests", fresh || runBlocking { pins.verifyPin(fixturePin) })
        if (fresh) runBlocking { pins.setPin(fixturePin) }

        val store = StreamStore.get(context)
        waitFor { store.ready.value }
        val previous = store.state.value.settings
        val name = "A Local vault fixture ${System.nanoTime()}.mkv"
        val original = requireNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/x-matroska")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/FiloraX-local-vault-test")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }))
        val fixtureBytes = runner.context.assets.open("track-timing-fixture.mkv").use { it.readBytes() }
        try {
            requireNotNull(resolver.openOutputStream(original)).use { it.write(fixtureBytes) }
            assertEquals(1, resolver.update(original, ContentValues().apply {
                put(MediaStore.Video.Media.IS_PENDING, 0)
            }, null, null))
            runner.uiAutomation.grantRuntimePermission(context.packageName, "android.permission.READ_MEDIA_VIDEO")
            runBlocking {
                assertTrue(store.mutateAndAwait { state -> state.copy(settings = state.settings.copy(
                    localView = "videos", localLayout = "list", localFields = AppSettings().localFields,
                )) })
            }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                val video = name.substringBeforeLast('.')
                compose.waitUntil(10_000) { hasTextNode(video) }
                compose.onNodeWithText(video, useUnmergedTree = true).performTouchInput { longClick() }

                val monitor = runner.addMonitor(NextVaultActivity::class.java.name, null, false)
                var opened: android.app.Activity? = null
                try {
                    tapNativeAction(scenario, "Add to Locked Folder")
                    val activity = runner.waitForMonitorWithTimeout(monitor, 8_000)
                    opened = activity
                    assertTrue("Selection action must open the actual Next Vault activity", activity is NextVaultActivity)
                    runner.runOnMainSync {
                        assertTrue(requireNotNull(activity).window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
                    }

                    // The secure Compose view is available to this instrumentation, not to screenshots.
                    compose.waitUntil(8_000) { hasTextNode("Enter PIN") }
                    assertFalse("A locked vault must not render the selected filename", hasTextNode(name))
                    assertTrue("No file may be imported before PIN validation", runBlocking {
                        vault.observeHiddenVideos().first().none { it.nameWithExtension == name }
                    })
                    for (digit in fixturePin.dropLast(1)) {
                        compose.onNodeWithText(digit.toString(), useUnmergedTree = true).performTouchInput { click() }
                    }
                    assertTrue("A partial PIN must not start import", runBlocking {
                        vault.observeHiddenVideos().first().none { it.nameWithExtension == name }
                    })
                    compose.onNodeWithText(fixturePin.last().toString(), useUnmergedTree = true)
                        .performTouchInput { click() }

                    waitFor { runBlocking { vault.observeHiddenVideos().first().any { it.nameWithExtension == name } } }
                    val copied = runBlocking { vault.observeHiddenVideos().first().single { it.nameWithExtension == name } }
                    val vaultUri = Uri.parse(copied.uriString)
                    val vaultFile = requireNotNull(NextVaultStorage.playerFile(context, vaultUri))
                    assertTrue(File(requireNotNull(vaultFile.path)).readBytes().contentEquals(fixtureBytes))
                    assertTrue("Import must leave the original untouched",
                        requireNotNull(resolver.openInputStream(original)).use { it.readBytes() }.contentEquals(fixtureBytes))
                    assertTrue("Vault storage must remain inaccessible to ordinary playback",
                        StreamEntry(url = copied.uriString).referencesVault(context))
                } finally {
                    runner.runOnMainSync { opened?.finish() }
                    runner.removeMonitor(monitor)
                }
            }
        } finally {
            runBlocking {
                val matches = dao.getAll().first().filter { it.displayName == name }
                matches.forEach { File(it.vaultPath).delete() }
                if (matches.isNotEmpty()) dao.deleteByIds(matches.map { it.id })
                store.mutateAndAwait { state -> state.copy(settings = state.settings.copy(
                    localView = previous.localView, localLayout = previous.localLayout, localFields = previous.localFields,
                )) }
            }
            resolver.delete(original, null, null)
        }
    }

    private fun hasTextNode(value: String): Boolean = runCatching {
        compose.onAllNodes(hasText(value), useUnmergedTree = true)
            .fetchSemanticsNodes().any { it.boundsInWindow.width > 0f }
    }.getOrDefault(false)

    private fun tapNativeAction(scenario: ActivityScenario<MainActivity>, value: String) {
        waitFor {
            var found = false
            scenario.onActivity { host ->
                val button = findLabel(host, value)
                found = button?.isEnabled == true
                if (found && button != null) {
                    val strip = generateSequence(button as View) { it.parent as? View }
                        .filterIsInstance<HorizontalScrollView>().firstOrNull()
                    if (strip != null) {
                        val actionPosition = IntArray(2).also(button::getLocationOnScreen)
                        val stripPosition = IntArray(2).also(strip::getLocationOnScreen)
                        strip.scrollTo(strip.scrollX + actionPosition[0] + button.width / 2 -
                            stripPosition[0] - strip.width / 2, 0)
                    }
                }
            }
            found
        }
        val point = IntArray(2)
        scenario.onActivity { host ->
            val button = requireNotNull(findLabel(host, value))
            val rect = android.graphics.Rect()
            assertTrue("Action must be visible after scrolling its strip", button.getGlobalVisibleRect(rect))
            button.getLocationOnScreen(point)
            point[0] += button.width / 2
            point[1] += button.height / 2
        }
        val down = SystemClock.uptimeMillis()
        val runner = InstrumentationRegistry.getInstrumentation()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, point[0].toFloat(), point[1].toFloat(), 0)
                .apply { source = InputDevice.SOURCE_TOUCHSCREEN }
            try { assertTrue(runner.uiAutomation.injectInputEvent(event, true)) } finally { event.recycle() }
        }
    }

    private fun findLabel(host: MainActivity, value: String): TextView? =
        viewTree(host.window.decorView).filterIsInstance<TextView>()
            .firstOrNull { it.isShown && it.text.toString() == value }

    private fun viewTree(root: View): Sequence<View> = sequence {
        yield(root)
        if (root is ViewGroup) for (i in 0 until root.childCount) yieldAll(viewTree(root.getChildAt(i)))
    }

    private fun waitFor(predicate: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            if (predicate()) return
            SystemClock.sleep(50)
        }
        assertTrue(predicate())
    }
}
