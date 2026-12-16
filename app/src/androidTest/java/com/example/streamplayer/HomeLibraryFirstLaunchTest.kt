package com.example.streamplayer

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Base64
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.TextView
import com.google.android.material.card.MaterialCardView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatDelegate
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class HomeLibraryFirstLaunchTest {
    @Test fun freshHomePromptsAndShowsActualFolderWithoutScanStrip() {
        assumeTrue(Build.VERSION.SDK_INT >= 33)
        val runner = InstrumentationRegistry.getInstrumentation()
        val context = runner.targetContext
        val resolver = context.contentResolver
        val folder = "FiloraX Camera"
        val videoName = "smoke-test.mp4"
        val soundFolder = "FiloraX Audio Only"
        val soundName = "smoke-audio.wav"
        val clip = checkNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, videoName)
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/$folder")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }))
        var audio: Uri? = null
        var originalLibrarySettings: AppSettings? = null
        try {
            audio = checkNotNull(resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, soundName)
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
            originalLibrarySettings = store.state.value.settings
            val defaults = AppSettings()
            store.mutate { it.copy(settings = it.settings.copy(localFields = defaults.localFields,
                localView = "folders", localLayout = "list")) }
            waitUntil { store.state.value.settings.let {
                it.localFields == defaults.localFields && it.localView == "folders" && it.localLayout == "list"
            } }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                waitUntil {
                    var visible = false
                    scenario.onActivity { visible = "Allow media access" in text(it.window.decorView) }
                    visible
                }
                scenario.onActivity { host ->
                    val labels = text(host.window.decorView)
                    assertFalse("Home must not show the old Scan/Select strip", "Scan" in labels || "Select" in labels)
                    capture(host, "library-first-launch.png")
                }
                val automation = runner.uiAutomation
                automation.grantRuntimePermission(context.packageName, "android.permission.READ_MEDIA_VIDEO")
                scenario.recreate()
                waitUntil {
                    var ready = false
                    scenario.onActivity { host ->
                        val labels = text(host.window.decorView)
                        ready = folder in labels && "1 video" in labels && "Allow media access" !in labels
                    }
                    ready
                }
                scenario.onActivity { host ->
                    val decor = host.window.decorView
                    val labels = text(decor)
                    assertFalse("Home must hide folders containing only audio", soundFolder in labels)
                    assertFalse("Home must not show audio files", soundName in labels)
                    assertTrue(host.findViewById<View>(R.id.tab_dock_container).isShown)
                    capture(host, "library-folders.png")
                }
                tapVisibleLabel(scenario, folder, cancelled = true)
                scenario.onActivity { host ->
                    assertTrue("Cancelling a press must not open the folder",
                        host.findViewById<TextView>(R.id.screen_title).text == host.getString(R.string.library_title))
                }
                val oldFolderCard = tapVisibleLabel(scenario, folder)
                waitUntil {
                    var opened = false
                    scenario.onActivity { host -> opened = videoName in text(host.window.decorView) }
                    opened
                }
                val badge = android.text.format.Formatter.formatShortFileSize(context,
                    Base64.decode(VIDEO, Base64.DEFAULT).size.toLong())
                runner.waitForIdleSync()
                scenario.onActivity { host ->
                    assertFilenameRendered(host, videoName)
                    assertFalse("Size is off by default", badge in text(host.window.decorView))
                }
                for (fields in listOf(emptySet(), setOf("resolution", "extension", "path"),
                    defaults.localFields + "size", defaults.localFields)) {
                    store.mutate { it.copy(settings = it.settings.copy(localFields = fields)) }
                    waitUntil { store.state.value.settings.localFields == fields }
                    waitUntil {
                        var matches = false
                        scenario.onActivity { host ->
                            val label = descendants(host.window.decorView).filterIsInstance<TextView>()
                                .firstOrNull { it.isShown && it.text.toString() == videoName }
                            matches = label != null && (badge in text(host.window.decorView)) == ("size" in fields)
                        }
                        matches
                    }
                    runner.waitForIdleSync()
                    scenario.onActivity { host -> assertFilenameRendered(host, videoName) }
                }
                longPressLabel(scenario, videoName)
                scenario.onActivity { host ->
                    val labels = text(host.window.decorView)
                    listOf("1/1 Selected", "Deselect all", "Play", "Add to playlist", "Rename", "Share", "Details").forEach { label ->
                        assertTrue("Video selection action is missing: $label", label in labels)
                    }
                    assertTrue("Selection replaces the ordinary toolbar", !host.findViewById<View>(R.id.toolbar_row).isShown)
                    val rename = descendants(host.window.decorView).filterIsInstance<TextView>().first { it.text.toString() == "Rename" }
                    assertTrue(rename.performClick())
                }
                runner.waitForIdleSync()
                scenario.onActivity { _ ->
                    assertTrue("Rename opens an editable filename and requires confirmation",
                        WindowInspector.getGlobalWindowViews().asSequence().flatMap(::descendants)
                            .filterIsInstance<android.widget.EditText>().any { it.isShown && it.text.toString() == videoName })
                    val cancel = WindowInspector.getGlobalWindowViews().asSequence().flatMap(::descendants)
                        .filterIsInstance<TextView>().first { it.isShown && it.text.toString().equals("cancel", true) }
                    assertTrue(cancel.performClick())
                }
                scenario.onActivity { host ->
                    val all = descendants(host.window.decorView).filterIsInstance<TextView>().first { it.text.toString() == "Deselect all" }
                    assertTrue(all.performClick())
                    assertTrue("0/1 Selected" in text(host.window.decorView))
                    val select = descendants(host.window.decorView).filterIsInstance<TextView>().first { it.text.toString() == "Select all" }
                    assertTrue(select.performClick())
                    assertTrue("1/1 Selected" in text(host.window.decorView))
                    val clear = descendants(host.window.decorView).filterIsInstance<TextView>().first { it.text.toString() == "1/1 Selected" }
                    assertTrue(clear.performClick())
                }
                scenario.onActivity { host ->
                    val toolbarTitle = host.findViewById<TextView>(R.id.screen_title)
                    assertTrue("Folder name must replace the Home title", toolbarTitle.text.toString() == folder)
                    val back = host.findViewById<View>(R.id.toolbar_folder_back)
                    assertTrue("Folder has a toolbar back action", back.isShown)
                    assertFalse("Folder hides the main navigation dock", host.findViewById<View>(R.id.tab_dock_container).isShown)
                    assertTrue("Folder shows its Play action", descendants(host.window.decorView)
                        .any { it.isShown && it.contentDescription == "Play folder" })
                    assertFilenameRendered(host, videoName)
                    val newFileCard = cardForLabel(host, videoName)
                    assertTrue("A video row must not reuse the outgoing folder ripple",
                        newFileCard !== oldFolderCard)
                    assertFalse("Opening a folder must not press a video row", newFileCard.isPressed)
                    capture(host, "library-folder-detail.png")
                    assertTrue(back.performClick())
                    assertTrue("Returning restores the navigation dock", host.findViewById<View>(R.id.tab_dock_container).isShown)
                    assertFalse("Home hides the folder back button", back.isShown)
                    assertTrue(toolbarTitle.text == host.getString(R.string.library_title))
                }

                // Rename via MediaStore while Home remains open. Reopening the activity would
                // mask a broken observer by forcing a fresh scan.
                val changedName = "smoke-test-renamed-" + "long-segment-".repeat(12) + ".mp4"
                assertTrue(resolver.update(clip, ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, changedName)
                }, null, null) > 0)
                tapVisibleLabel(scenario, folder)
                waitUntil {
                    var updated = false
                    scenario.onActivity { host ->
                        val labels = text(host.window.decorView)
                        updated = changedName in labels && videoName !in labels
                    }
                    updated
                }
                runner.waitForIdleSync()
                scenario.onActivity { host ->
                    assertFilenameRendered(host, changedName, expectEllipsis = true)
                    assertTrue(host.findViewById<View>(R.id.toolbar_folder_back).performClick())
                }
                // The same holder is also used when browsing actual Videos in grid mode.
                store.mutate { it.copy(settings = it.settings.copy(localView = "videos", localLayout = "grid",
                    localFields = emptySet())) }
                waitUntil {
                    var gridReady = false
                    scenario.onActivity { host ->
                        gridReady = changedName in text(host.window.decorView) &&
                            descendants(host.window.decorView).filterIsInstance<android.widget.GridView>()
                                .any { it.isShown && it.numColumns >= 2 }
                    }
                    gridReady
                }
                runner.waitForIdleSync()
                scenario.onActivity { host -> assertFilenameRendered(host, changedName, expectEllipsis = true) }
                store.mutate { it.copy(settings = it.settings.copy(localView = "folders", localLayout = "list",
                    localFields = defaults.localFields + "size")) }
                waitUntil {
                    var foldersReady = false
                    scenario.onActivity { host -> foldersReady = folder in text(host.window.decorView) }
                    foldersReady
                }

                // Test the pointer route on the actual folder title and video badge.
                tapVisibleLabel(scenario, folder)
                waitUntil {
                    var opened = false
                    scenario.onActivity { host -> opened = changedName in text(host.window.decorView) }
                    opened
                }
                val monitor = runner.addMonitor(dev.anilbeesetti.nextplayer.feature.player.PlayerActivity::class.java.name, null, false)
                try {
                    tapVisibleLabel(scenario, badge)
                    val player = runner.waitForMonitorWithTimeout(monitor, 8_000)
                    assertTrue("A single tap on a video badge must open playback", player is dev.anilbeesetti.nextplayer.feature.player.PlayerActivity)
                    runner.runOnMainSync { player?.finish() }
                } finally {
                    runner.removeMonitor(monitor)
                }
            }
        } finally {
            originalLibrarySettings?.let { original ->
                val store = StreamStore.get(context)
                store.mutate { it.copy(settings = it.settings.copy(localFields = original.localFields,
                    localView = original.localView, localLayout = original.localLayout)) }
                waitUntil { store.state.value.settings.let {
                    it.localFields == original.localFields && it.localView == original.localView &&
                        it.localLayout == original.localLayout
                } }
            }
            audio?.let { resolver.delete(it, null, null) }
            resolver.delete(clip, null, null)
        }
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

    private fun cardForLabel(host: MainActivity, label: String): MaterialCardView =
        generateSequence(descendants(host.window.decorView).filterIsInstance<TextView>()
            .first { it.isShown && it.text.toString() == label } as View) { it.parent as? View }
            .filterIsInstance<MaterialCardView>().first()

    private fun assertFilenameRendered(host: MainActivity, name: String, expectEllipsis: Boolean = false) {
        val filename = descendants(host.window.decorView).filterIsInstance<TextView>()
            .firstOrNull { it.isShown && it.text.toString() == name }
        requireNotNull(filename) { "Filename must remain visible with optional metadata hidden: $name" }
        val bounds = android.graphics.Rect()
        assertTrue("Filename should occupy visible screen space",
            filename.getGlobalVisibleRect(bounds) &&
                bounds.width() > filename.paint.measureText("…") && bounds.height() > 0)
        val layout = requireNotNull(filename.layout)
        assertTrue("Filename should render some characters, not an empty or ellipsis-only label",
            layout.lineCount > 0 && layout.getLineWidth(0) > filename.paint.measureText("…") &&
                (layout.getEllipsisCount(0) == 0 || layout.getEllipsisStart(0) > 0))
        if (expectEllipsis) {
            assertTrue("Long filenames must visibly truncate while retaining the full underlying name",
                layout.getEllipsisCount(layout.lineCount - 1) > 0 &&
                    layout.getEllipsisStart(layout.lineCount - 1) > 0)
        }
    }

    private fun longPressLabel(scenario: ActivityScenario<MainActivity>, label: String) {
        val coordinates = FloatArray(2)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        scenario.onActivity { host ->
            val target = descendants(host.window.decorView).filterIsInstance<TextView>()
                .first { it.isShown && it.text.toString() == label }
            val bounds = android.graphics.Rect()
            assertTrue("Long-press target must be visible", target.getGlobalVisibleRect(bounds))
            val xy = IntArray(2).also(target::getLocationOnScreen)
            coordinates[0] = xy[0] + target.width / 2f
            coordinates[1] = xy[1] + target.height / 2f
        }
        val downTime = SystemClock.uptimeMillis()
        fun inject(action: Int) {
            val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action,
                coordinates[0], coordinates[1], 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
            try {
                assertTrue("Touch event $action must be accepted", instrumentation.uiAutomation.injectInputEvent(event, true))
            } finally { event.recycle() }
        }
        inject(MotionEvent.ACTION_DOWN)
        try {
            waitUntil {
                var active = false
                scenario.onActivity { active = "1/1 Selected" in text(it.window.decorView) }
                active
            }
        } finally {
            inject(MotionEvent.ACTION_UP)
        }
    }

    private fun tapVisibleLabel(scenario: ActivityScenario<MainActivity>, label: String,
        cancelled: Boolean = false): MaterialCardView {
        lateinit var pressedCard: MaterialCardView
        scenario.onActivity { host ->
            val target = descendants(host.window.decorView).filterIsInstance<TextView>()
                .first { it.isShown && it.text.toString() == label }
            val card = generateSequence(target as View) { it.parent as? View }
                .filterIsInstance<MaterialCardView>().first()
            pressedCard = card
            val coordinates = IntArray(2).also(target::getLocationInWindow)
            val x = coordinates[0] + target.width / 2f
            val y = coordinates[1] + target.height / 2f
            val downTime = SystemClock.uptimeMillis()
            val end = if (cancelled) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP
            for (action in intArrayOf(MotionEvent.ACTION_DOWN, end)) {
                val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0)
                // Real ViewGroup hit-testing without targeting unrelated system windows.
                try { host.dispatchTouchEvent(event) } finally { event.recycle() }
                if (action == MotionEvent.ACTION_DOWN) {
                    assertTrue("The tapped row must react on touch-down: $label", card.isPressed)
                    assertTrue("The feedback should be a single native ripple",
                        card.foreground is android.graphics.drawable.RippleDrawable)
                } else {
                    assertFalse("The ripple must release on touch-up or cancel: $label", card.isPressed)
                }
            }
        }
        return pressedCard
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
