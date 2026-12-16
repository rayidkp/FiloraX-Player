package com.example.streamplayer

import android.content.ClipData
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.graphics.Rect
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.provider.MediaStore
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import dev.anilbeesetti.nextplayer.feature.player.PlayerActivity as UpstreamActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlaybackFilenameTest {
    @Test fun externalMkvShareShowsProviderFilenameNotItsOpaqueId() {
        assumeTrue(Build.VERSION.SDK_INT >= 29)
        val runner = InstrumentationRegistry.getInstrumentation()
        val context = runner.targetContext
        val title = "Shared-${System.nanoTime().toString().takeLast(8)}.mkv"
        val resolver = context.contentResolver
        val uri = requireNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, title)
                put(MediaStore.Video.Media.MIME_TYPE, "video/x-matroska")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/FiloraX-tests")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            },
        ))
        try {
            val assetName = if (runner.context.assets.list("").orEmpty().contains("external-title-fixture.mkv"))
                "external-title-fixture.mkv" else "track-timing-fixture.mkv"
            runner.context.assets.open(assetName).use { fixture ->
                requireNotNull(resolver.openOutputStream(uri)).use { fixture.copyTo(it) }
            }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            val expected = requireNotNull(PlaybackFilename.queryContentName(context, uri))
            assertTrue("Fixture provider must expose a filename rather than its opaque ID", expected.endsWith(".mkv"))
            val share = Intent(Intent.ACTION_SEND).setClass(context, MainActivity::class.java)
                .setType("video/x-matroska").putExtra(Intent.EXTRA_STREAM, uri)
                .apply { clipData = ClipData.newUri(resolver, expected, uri) }
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            ActivityScenario.launch<MainActivity>(share).use {
                var player: UpstreamActivity? = null
                try {
                    assertTrue("The external share must open the actual player", waitFor(12_000L) {
                        runner.runOnMainSync {
                            player = ActivityLifecycleMonitorRegistry.getInstance()
                                .getActivitiesInStage(Stage.RESUMED).filterIsInstance<UpstreamActivity>()
                                .firstOrNull()
                        }
                        player != null
                    })
                    var seenLabels = emptyList<String>()
                    fun readNodes(root: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> {
                        if (root == null) return emptyList()
                        return listOf(root) + (0 until root.childCount).flatMap { readNodes(root.getChild(it)) }
                    }
                    fun hasFilename(): Boolean {
                        val nodes = readNodes(runner.uiAutomation.rootInActiveWindow)
                        seenLabels = nodes.mapNotNull { (it.text ?: it.contentDescription)?.toString() }.take(30)
                        val bounds = Rect()
                        return nodes.any {
                            it.getBoundsInScreen(bounds)
                            it.isVisibleToUser && it.text?.toString() == expected && bounds.width() > 25
                        }
                    }
                    var shown = waitFor(1_500L, ::hasFilename)
                    for (attempt in 0..2) {
                        if (shown) break
                        if ("Back" !in seenLabels) {
                            // Inject a real touchscreen tap after the player gets focus. A direct
                            // dispatch can miss Compose while the window is still transitioning.
                            val position = IntArray(2)
                            runner.runOnMainSync {
                                val view = requireNotNull(player).window.decorView
                                view.getLocationOnScreen(position)
                                position[0] += view.width / 2
                                position[1] += view.height / 3
                            }
                            val down = SystemClock.uptimeMillis()
                            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                                val tap = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                                    position[0].toFloat(), position[1].toFloat(), 0).apply {
                                    source = InputDevice.SOURCE_TOUCHSCREEN
                                }
                                try { runner.uiAutomation.injectInputEvent(tap, true) } finally { tap.recycle() }
                            }
                        }
                        shown = waitFor(2_500L, ::hasFilename)
                    }
                    assertTrue("Playback controls must display '$expected'; visible UI: $seenLabels", shown)
                } finally {
                    runner.runOnMainSync { player?.finish() }
                    runner.waitForIdleSync()
                }
            }
        } finally {
            resolver.delete(uri, null, null)
        }
    }

    private fun waitFor(timeoutMs: Long, test: () -> Boolean): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        do {
            if (test()) return true
            SystemClock.sleep(100L)
        } while (SystemClock.elapsedRealtime() < deadline)
        return false
    }

    @Test fun namedFilesAndNetworkUrlsDoNotDisplayPrivateParts() {
        assertEquals("external clip.mkv", PlaybackFilename.fallback(Uri.parse("file:///cache/external%20clip.mkv")))
        assertEquals("example.net", PlaybackFilename.fallback(
            Uri.parse("https://user:pass@example.net/channel/index.m3u8?auth=secret"),
        ))
        assertEquals("match.m3u8", PlaybackFilename.fallback(
            Uri.parse("https://example.net/channel/match.m3u8?token=secret"),
        ))
        assertEquals(null, PlaybackFilename.fallback(Uri.parse("content://media/external/video/media/9182")))
    }
}
