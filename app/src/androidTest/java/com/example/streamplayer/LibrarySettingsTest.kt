package com.example.streamplayer

import android.graphics.Bitmap
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibrarySettingsTest {
    @Test fun mediaLibraryAndGeneralShowTheirControls() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.findViewById<View>(R.id.toolbar_action).performClick()
                activity.supportFragmentManager.executePendingTransactions()
                val settings = activity.findViewById<View>(R.id.settings_cards)
                fun open(label: String) {
                    val card = settings.descendants().firstOrNull {
                        it.contentDescription?.startsWith("$label,") == true
                    }
                    assertNotNull("Missing settings category: $label", card)
                    assertTrue(card!!.performClick())
                }
                fun verify(vararg labels: String) {
                    val text = settings.descendants().filterIsInstance<android.widget.TextView>()
                        .map { it.text.toString() }.toSet()
                    labels.forEach { assertTrue("Missing settings control: $it", it in text) }
                }
                open("Media library")
                verify("Watch history", "Include network media", "Generate thumbnails")
                val toolbarTitle = activity.findViewById<android.widget.TextView>(R.id.screen_title)
                val toolbarBack = activity.findViewById<View>(R.id.toolbar_folder_back)
                assertTrue(toolbarTitle.text.toString() == "Media library")
                assertFalse("Settings must not draw a second back action", settings.descendants()
                    .any { it.contentDescription == "Back to settings" })
                assertTrue(toolbarBack.performClick())
                assertTrue(toolbarTitle.text.toString() == activity.getString(R.string.tab_settings))
                open("General")
                verify("Export backup", "Clear thumbnail cache", "Reset settings")
                assertTrue(toolbarBack.performClick())
                open("About")
                assertTrue(toolbarTitle.text.toString() == "About")
                verify("FiloraX Player", "Libraries", "GitHub", "Official updates", "@tgfiloraX")
            }
        }
    }

    @Test fun categoryAnimatesForwardAndBackWhenMotionIsEnabled() {
        val runner = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        fun shell(command: String): String = android.os.ParcelFileDescriptor.AutoCloseInputStream(
            runner.uiAutomation.executeShellCommand(command),
        ).bufferedReader().use { it.readText().trim() }
        val key = "animator_duration_scale"
        val saved = shell("settings get global $key")
        try {
            shell("settings put global $key 1")
            val limit = android.os.SystemClock.uptimeMillis() + 5_000L
            while (!SettingsPageMotion.enabled() && android.os.SystemClock.uptimeMillis() < limit) {
                android.os.SystemClock.sleep(25)
            }
            assertTrue("Animator scale must be enabled to test the slide", SettingsPageMotion.enabled())
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { host ->
                    host.findViewById<View>(R.id.toolbar_action).performClick()
                    host.supportFragmentManager.executePendingTransactions()
                }
                runner.waitForIdleSync()
                scenario.onActivity { host ->
                    val settings = host.findViewById<View>(R.id.settings_cards)
                    val page = host.findViewById<View>(R.id.settings_scroll)
                    assertTrue("Settings must be laid out", page.width > 0)
                    val appearance = settings.descendants().first {
                        it.contentDescription?.startsWith("Appearance,") == true
                    }
                    assertTrue(appearance.performClick())
                    assertTrue("Entering a category slides in from the right", page.translationX > 0f)
                    assertTrue(host.findViewById<View>(R.id.toolbar_folder_back).performClick())
                    assertTrue("Returning slides the parent back in", page.translationX < 0f)
                }
            }
        } finally {
            if (saved.matches(Regex("[0-9]+(\\.[0-9]+)?"))) shell("settings put global $key $saved")
            else shell("settings delete global $key")
        }
    }

    @Test fun clearingThumbnailCacheRejectsStaleDecodeResult() {
        val image = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        try {
            val old = LocalThumbnailCache.generation()
            assertTrue(LocalThumbnailCache.put("test-thumbnail", image, old))
            LocalThumbnailCache.clear()
            assertNull(LocalThumbnailCache.get("test-thumbnail", LocalThumbnailCache.generation()))
            assertFalse(LocalThumbnailCache.put("test-thumbnail", image, old))
        } finally {
            LocalThumbnailCache.clear()
            image.recycle()
        }
    }

    @Test fun smartThumbnailsDistinguishSolidFromDetailedFrames() {
        val image = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888)
        try {
            image.eraseColor(Color.BLACK)
            assertTrue(LocalThumbnailDecoder.isNearlySolid(image))
            for (x in 0 until 10) for (y in 0 until 20) image.setPixel(x, y, Color.WHITE)
            assertFalse(LocalThumbnailDecoder.isNearlySolid(image))
        } finally {
            image.recycle()
        }
    }

    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) for (index in 0 until childCount) {
            yieldAll(getChildAt(index).descendants())
        }
    }
}
