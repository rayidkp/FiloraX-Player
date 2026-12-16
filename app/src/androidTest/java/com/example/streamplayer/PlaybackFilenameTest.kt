package com.example.streamplayer

import android.content.ClipData
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.graphics.Rect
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
        val title = "FiloraX external filename ${System.nanoTime()}.mkv"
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
            runner.context.assets.open("external-title-fixture.mkv").use { fixture ->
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
                    val bounds = Rect()
                    fun hasFilename(): Boolean = runner.uiAutomation.rootInActiveWindow
                        ?.findAccessibilityNodeInfosByText(expected).orEmpty().any {
                            it.getBoundsInScreen(bounds)
                            it.isVisibleToUser && it.text?.toString() == expected && bounds.width() > 25
                        }
                    if (!waitFor(2_000L, ::hasFilename)) {
                        runner.runOnMainSync {
                            val decor = requireNotNull(player).window.decorView
                            val now = SystemClock.uptimeMillis()
                            for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
                                val tap = android.view.MotionEvent.obtain(
                                    now, now, action, decor.width / 2f, decor.height / 3f, 0,
                                )
                                try { decor.dispatchTouchEvent(tap) } finally { tap.recycle() }
                            }
                        }
                    }
                    assertTrue("Playback controls must display the provider filename in a visible title",
                        waitFor(10_000L, ::hasFilename))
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
