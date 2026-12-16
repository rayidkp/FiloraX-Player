package com.example.streamplayer

import android.content.ClipData
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlaybackFilenameTest {
    @get:Rule val compose = createEmptyComposeRule()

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
            runner.context.assets.open("track-timing-fixture.mkv").use { fixture ->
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
                val name = compose.onNode(hasTestTag("playbackFilename") and hasText(expected), useUnmergedTree = true)
                try {
                    compose.waitUntil(15_000L) { runCatching { name.isDisplayed() }.getOrDefault(false) }
                } catch (error: Exception) {
                    val nodes = runCatching { compose.onRoot(useUnmergedTree = true).printToString() }.getOrNull()
                    throw AssertionError(nodes ?: "No player Compose hierarchy for external MKV", error)
                }
                assertTrue(name.fetchSemanticsNode().boundsInWindow.width > 25f)
                compose.onNode(hasContentDescription("Back")).performClick()
            }
        } finally {
            resolver.delete(uri, null, null)
        }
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
