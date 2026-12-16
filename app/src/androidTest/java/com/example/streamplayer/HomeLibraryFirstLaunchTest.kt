package com.example.streamplayer

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Base64
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.TextView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class HomeLibraryFirstLaunchTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun freshHomePromptsAndShowsActualFolderWithoutScanStrip() {
        assumeTrue(Build.VERSION.SDK_INT >= 33)
        val runner = InstrumentationRegistry.getInstrumentation()
        val context = runner.targetContext
        val resolver = context.contentResolver
        val folder = "FiloraX Camera"
        val videoName = "smoke-test.mp4"
        val videoLabel = videoName.substringBeforeLast('.')
        val soundFolder = "FiloraX Audio Only"
        val clip = checkNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, videoName)
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/$folder")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }))
        var audio: Uri? = null
        var original: AppSettings? = null
        try {
            audio = checkNotNull(resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, "smoke-audio.wav")
                put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/$soundFolder")
                put(MediaStore.Audio.Media.MIME_TYPE, "audio/wav")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }))
            checkNotNull(resolver.openOutputStream(audio)).use { it.write(silentWav()) }
            assertTrue(resolver.update(audio, ContentValues().apply {
                put(MediaStore.Audio.Media.IS_PENDING, 0)
            }, null, null) > 0)
            checkNotNull(resolver.openOutputStream(clip)).use { it.write(Base64.decode(VIDEO, Base64.DEFAULT)) }
            resolver.update(clip, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            runner.runOnMainSync { AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES) }
            val store = StreamStore.get(context)
            waitUntil { store.ready.value }
            original = store.state.value.settings
            val defaults = AppSettings().localFields
            store.mutate { it.copy(settings = it.settings.copy(localFields = defaults,
                localView = "folders", localLayout = "list")) }
            waitUntil { store.state.value.settings.let {
                it.localFields == defaults && it.localView == "folders" && it.localLayout == "list"
            } }

            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                waitForLabel(scenario, "Allow media access")
                assertFalse("Home must not show the old Scan/Select strip",
                    hasLabel(scenario, "Scan") || hasLabel(scenario, "Select"))
                scenario.onActivity { capture(it, "library-first-launch.png") }
                runner.uiAutomation.grantRuntimePermission(context.packageName, "android.permission.READ_MEDIA_VIDEO")
                scenario.recreate()
                waitForComposeText(folder)
                assertFalse("Home must hide folders containing only audio", hasLabel(scenario, soundFolder))
                assertFalse("Home must not show audio files", hasLabel(scenario, "smoke-audio.wav"))
                scenario.onActivity { host ->
                    assertTrue(host.findViewById<View>(R.id.tab_dock_container).isShown)
                    capture(host, "library-folders.png")
                }

                compose.onNodeWithText(folder, useUnmergedTree = true).performTouchInput {
                    down(center)
                    cancel()
                }
                scenario.onActivity { host ->
                    assertTrue("Cancelling a press must not open the folder",
                        host.findViewById<TextView>(R.id.screen_title).text == host.getString(R.string.library_title))
                }
                compose.onNodeWithText(folder, useUnmergedTree = true).performTouchInput { click() }
                waitForComposeText(videoLabel)
                compose.onNodeWithText(videoLabel, useUnmergedTree = true).assertIsDisplayed()
                scenario.onActivity { host ->
                    val toolbarTitle = host.findViewById<TextView>(R.id.screen_title)
                    assertTrue("Folder name must replace the Home title", toolbarTitle.text.toString() == folder)
                    assertTrue("Folder has a toolbar back action", host.findViewById<View>(R.id.toolbar_folder_back).isShown)
                    assertFalse("Folder hides the main navigation dock", host.findViewById<View>(R.id.tab_dock_container).isShown)
                    assertTrue("Folder shows its Play action", descendants(host.window.decorView)
                        .any { it.isShown && it.contentDescription == "Play folder" })
                    capture(host, "library-folder-detail.png")
                }

                compose.onNodeWithText(videoLabel, useUnmergedTree = true).performTouchInput { longClick() }
                waitForLabel(scenario, "1/1 Selected")
                for (label in listOf("Deselect all", "Play", "Add to playlist", "Rename", "Share", "Details")) {
                    assertTrue("Video selection action is missing: $label", hasLabel(scenario, label))
                }
                scenario.onActivity { host ->
                    assertFalse("Selection replaces the ordinary toolbar", host.findViewById<View>(R.id.toolbar_row).isShown)
                }
                clickLabel(scenario, "Rename")
                runner.waitForIdleSync()
                scenario.onActivity {
                    assertTrue("Rename opens an editable filename and requires confirmation",
                        WindowInspector.getGlobalWindowViews().asSequence().flatMap(::descendants)
                            .filterIsInstance<android.widget.EditText>().any { it.isShown && it.text.toString() == videoName })
                    val cancel = WindowInspector.getGlobalWindowViews().asSequence().flatMap(::descendants)
                        .filterIsInstance<TextView>().first { it.isShown && it.text.toString().equals("cancel", true) }
                    assertTrue(cancel.performClick())
                }
                clickLabel(scenario, "Deselect all")
                waitForLabel(scenario, "0/1 Selected")
                clickLabel(scenario, "Select all")
                waitForLabel(scenario, "1/1 Selected")
                clickLabel(scenario, "1/1 Selected")
                scenario.onActivity { host -> assertTrue(host.findViewById<View>(R.id.toolbar_row).isShown) }

                // Rename via MediaStore while the folder remains open. This catches broken
                // indexing without letting activity recreation force a fresh scan.
                val changedName = "smoke-test-renamed.mp4"
                val changedLabel = changedName.substringBeforeLast('.')
                assertTrue(resolver.update(clip, ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, changedName)
                }, null, null) > 0)
                waitForComposeText(changedLabel)
                assertFalse(hasLabel(scenario, videoLabel))
                scenario.onActivity { host ->
                    assertTrue(host.findViewById<TextView>(R.id.screen_title).text.toString() == folder)
                    assertTrue(host.findViewById<View>(R.id.toolbar_folder_back).performClick())
                    assertTrue(host.findViewById<View>(R.id.tab_dock_container).isShown)
                }

                // Test a real single press on the video row. The dedicated rendering test
                // independently checks that enabling Size does not determine title visibility.
                waitForComposeText(folder)
                compose.onNodeWithText(folder, useUnmergedTree = true).performTouchInput { click() }
                waitForComposeText(changedLabel)
                val monitor = runner.addMonitor(dev.anilbeesetti.nextplayer.feature.player.PlayerActivity::class.java.name, null, false)
                try {
                    compose.onNodeWithText(changedLabel, useUnmergedTree = true).performTouchInput { click() }
                    val player = runner.waitForMonitorWithTimeout(monitor, 8_000)
                    assertTrue("A single tap must open video playback", player is dev.anilbeesetti.nextplayer.feature.player.PlayerActivity)
                    runner.runOnMainSync { player?.finish() }
                } finally {
                    runner.removeMonitor(monitor)
                }
            }
        } finally {
            original?.let { saved ->
                val store = StreamStore.get(context)
                store.mutate { it.copy(settings = it.settings.copy(localFields = saved.localFields,
                    localView = saved.localView, localLayout = saved.localLayout)) }
                waitUntil { store.state.value.settings.let {
                    it.localFields == saved.localFields && it.localView == saved.localView && it.localLayout == saved.localLayout
                } }
            }
            audio?.let { resolver.delete(it, null, null) }
            resolver.delete(clip, null, null)
        }
    }

    private fun waitForComposeText(value: String) {
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithText(value, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun hasLabel(scenario: ActivityScenario<MainActivity>, value: String): Boolean {
        var native = false
        scenario.onActivity { native = value in text(it.window.decorView) }
        return native || runCatching {
            compose.onAllNodesWithText(value, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }.getOrDefault(false)
    }

    private fun waitForLabel(scenario: ActivityScenario<MainActivity>, value: String) =
        waitUntil { hasLabel(scenario, value) }

    private fun clickLabel(scenario: ActivityScenario<MainActivity>, value: String) {
        var native = false
        scenario.onActivity { host ->
            val button = descendants(host.window.decorView).filterIsInstance<TextView>()
                .firstOrNull { it.isShown && it.text.toString() == value }
            native = button?.performClick() == true
        }
        if (!native) compose.onNodeWithText(value, useUnmergedTree = true).performTouchInput { click() }
    }

    @Test
    @OptIn(UnstableApi::class)
    fun realPlaybackSwipeChangesBrightnessButLockBlocksIt() {
        val runner = InstrumentationRegistry.getInstrumentation()
        val context = runner.targetContext
        val fixture = File(context.cacheDir, "controller-smoke.mp4")
        fixture.writeBytes(Base64.decode(VIDEO, Base64.DEFAULT))
        val entry = StreamEntry(url = Uri.fromFile(fixture).toString(), title = "Controller smoke")
        try {
            ActivityScenario.launch<PlayerActivity>(PlayerActivity.intent(context, listOf(entry), 0, 0L, false, 0))
                .use { scenario ->
                    waitUntil {
                        var ready = false
                        scenario.onActivity { activity ->
                            ready = activity.controller?.let { player ->
                                player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_ENDED
                            } ?: false
                        }
                        ready
                    }
                    scenario.onActivity { host ->
                        host.applyGestureBrightness(.40f)
                        swipeUp(host)
                        assertTrue("Left swipe should raise window brightness", host.window.attributes.screenBrightness > .45f)
                        val brightness = host.window.attributes.screenBrightness
                        host.setScreenLock(true)
                        swipeUp(host)
                        assertTrue("Lock should block brightness gestures", host.window.attributes.screenBrightness == brightness)
                    }
                }
        } finally {
            fixture.delete()
        }
    }

    private fun swipeUp(host: PlayerActivity) {
        val root = host.findViewById<View>(R.id.player_root)
        val x = root.width * .14f
        val y = root.height * .57f
        val shift = root.height * .16f
        val now = SystemClock.uptimeMillis()
        val actions = intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP)
        val positions = floatArrayOf(y, y - shift * .46f, y - shift, y - shift)
        actions.forEachIndexed { index, action ->
            val event = MotionEvent.obtain(now, now + index * 32, action, x, positions[index], 0)
            try { host.dispatchTouchEvent(event) } finally { event.recycle() }
        }
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) {
            yieldAll(descendants(view.getChildAt(index)))
        }
    }

    private fun silentWav(): ByteArray {
        val samples = 800
        return ByteBuffer.allocate(44 + samples * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII)); putInt(36 + samples * 2)
            put("WAVEfmt ".toByteArray(Charsets.US_ASCII)); putInt(16)
            putShort(1); putShort(1); putInt(8_000); putInt(16_000); putShort(2); putShort(16)
            put("data".toByteArray(Charsets.US_ASCII)); putInt(samples * 2)
        }.array()
    }

    private fun waitUntil(where: () -> Boolean) {
        val limit = SystemClock.uptimeMillis() + 8_000
        while (SystemClock.uptimeMillis() < limit) {
            if (where()) return
            SystemClock.sleep(100)
        }
        assertTrue("Timed out waiting for first-launch library state", where())
    }

    private fun text(view: View): List<String> {
        if (!view.isShown) return emptyList()
        if (view is TextView) return listOf(view.text.toString())
        return if (view is ViewGroup) (0 until view.childCount).flatMap { text(view.getChildAt(it)) } else emptyList()
    }

    private fun capture(host: MainActivity, fileName: String) {
        val decor = host.findViewById<View>(android.R.id.content)
        check(decor.width > 0 && decor.height > 0)
        val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
        try {
            decor.draw(Canvas(bitmap))
            File(checkNotNull(host.getExternalFilesDir(null)), fileName).outputStream().use {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally {
            bitmap.recycle()
        }
    }

    // A generated two-second blue frame; not a user media file.
    private companion object {
        const val VIDEO = """
AAAAIGZ0eXBpc29tAAACAGlzb21pc28yYXZjMW1wNDEAAANBbW9vdgAAAGxtdmhkAAAAAAAAAAAAAAAAAAAD6AAAB9AAAQAAAQAA
AAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAABAAAAAAAAAAAAAAAAAABAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAgAA
Amx0cmFrAAAAXHRraGQAAAADAAAAAAAAAAAAAAABAAAAAAAAB9AAAAAAAAAAAAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAABAAAA
AAAAAAAAAAAAAABAAAAAAEAAAABAAAAAAAAkZWR0cwAAABxlbHN0AAAAAAAAAAEAAAfQAAAAAAABAAAAAAHkbWRpYQAAACBtZGhk
AAAAAAAAAAAAAAAAAABAAAAAgABVxAAAAAAALWhkbHIAAAAAAAAAAHZpZGUAAAAAAAAAAAAAAABWaWRlb0hhbmRsZXIAAAABj21p
bmYAAAAUdm1oZAAAAAEAAAAAAAAAAAAAACRkaW5mAAAAHGRyZWYAAAAAAAAAAQAAAAx1cmwgAAAAAQAAAU9zdGJsAAAAt3N0c2QA
AAAAAAAAAQAAAKdhdmMxAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAAAAEAAQABIAAAASAAAAAAAAAABFUxhdmM2MS4xOS4xMDEgbGli
eDI2NAAAAAAAAAAAAAAAGP//AAAALWF2Y0MBQsAK/+EAFmdCwAraEJsBEAAAAwAQAAADAIDxImoBAARozg/IAAAAEHBhc3AAAAAB
AAAAAQAAABRidHJ0AAAAAAAACwAAAAAAAAAAGHN0dHMAAAAAAAAAAQAAAAgAABAAAAAAFHN0c3MAAAAAAAAAAQAAAAEAAAAcc3Rz
YwAAAAAAAAABAAAAAQAAAAgAAAABAAAANHN0c3oAAAAAAAAAAAAAAAgAAAJ6AAAACgAAAAoAAAAKAAAACgAAAAoAAAAKAAAACgAA
ABRzdGNvAAAAAAAAAAEAAANxAAAAYXVkdGEAAABZbWV0YQAAAAAAAAAhaGRscgAAAAAAAAAAbWRpcmFwcGwAAAAAAAAAAAAAAAAs
aWxzdAAAACSpdG9vAAAAHGRhdGEAAAABAAAAAExhdmY2MS43LjEwMwAAAAhmcmVlAAACyG1kYXQAAAJTBgX//0/cRem95tlIt5Ys
2CDZI+7veDI2NCAtIGNvcmUgMTY0IHIzMTA4IDMxZTE5ZjkgLSBILjI2NC9NUEVHLTQgQVZDIGNvZGVjIC0gQ29weWxlZnQgMjAw
My0yMDIzIC0gaHR0cDovL3d3dy52aWRlb2xhbi5vcmcveDI2NC5odG1sIC0gb3B0aW9uczogY2FiYWM9MCByZWY9MSBkZWJsb2Nr
PTA6MDowIGFuYWx5c2U9MDowIG1lPWRpYSBzdWJtZT0wIHBzeT0xIHBzeV9yZD0xLjAwOjAuMDAgbWl4ZWRfcmVmPTAgbWVfcmFu
Z2U9MTYgY2hyb21hX21lPTEgdHJlbGxpcz0wIDh4OGRjdD0wIGNxbT0wIGRlYWR6b25lPTIxLDExIGZhc3RfcHNraXA9MSBjaHJv
bWFfcXBfb2Zmc2V0PTAgdGhyZWFkcz0yIGxvb2thaGVhZF90aHJlYWRzPTEgc2xpY2VkX3RocmVhZHM9MCBucj0wIGRlY2ltYXRl
PTEgaW50ZXJsYWNlZD0wIGJsdXJheV9jb21wYXQ9MCBjb25zdHJhaW5lZF9pbnRyYT0wIGJmcmFtZXM9MCB3ZWlnaHRwPTAga2V5
aW50PTI1MCBrZXlpbnRfbWluPTQgc2NlbmVjdXQ9MCBpbnRyYV9yZWZyZXNoPTAgcmM9Y3JmIG1idHJlZT0wIGNyZj0yMy4wIHFj
b21wPTAuNjAgcXBtaW49MCBxcG1heD02OSBxcHN0ZXA9NCBpcF9yYXRpbz0xLjQwIGFxPTAAgAAAAB9liIQ6EYoAAjFxwABDyjgA
CAXJycnXXXXXXXXXXXXgAAAABkGaIBSgjAAAAAZBmkAVoIwAAAAGQZpgFaCMAAAABkGagBWgjAAAAAZBmqAVoIwAAAAGQZrAFaCM
AAAABkGa4BagjA==
"""
    }
}
