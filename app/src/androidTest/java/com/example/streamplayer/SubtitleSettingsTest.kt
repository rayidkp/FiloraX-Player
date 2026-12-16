package com.example.streamplayer

import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SubtitleSettingsTest {
    @Test fun settingsShowColorAndCaptionStylePrecedenceWithoutRemovedControls() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { host ->
                val container = LinearLayout(host)
                val cards = SettingsCards(container)
                cards.landing {}
                assertFalse(container.descendants().any { it.contentDescription?.startsWith("Network,") == true })

                cards.section(SettingsSection.LANGUAGES, {}, { _, _ -> })
                cards.update(AppSettings()) { _, _ -> }
                val audioLabels = container.descendants().filterIsInstance<TextView>().map { it.text.toString() }.toList()
                assertTrue(audioLabels.indexOf("Playback") in 0 until audioLabels.indexOf("Preferred audio language"))
                assertTrue("Volume boost" in audioLabels)

                var colorOpened = false
                cards.section(SettingsSection.SUBTITLES, { colorOpened = it == SettingsPreference.SUBTITLE_COLOR }, { _, _ -> })
                val normal = AppSettings(subtitlePreferences = SubtitlePreferences(color = "cyan"))
                cards.update(normal) { _, _ -> }
                val labels = container.descendants().filterIsInstance<TextView>()
                val texts = labels.map { it.text.toString() }.toList()
                assertTrue(texts.indexOf("Playback") in 0 until texts.indexOf("Preferred subtitle language"))
                assertTrue(texts.indexOf("Appearance") in 0 until texts.indexOf("System caption style"))
                assertTrue("Subtitle text size" in texts)
                val color = labels.first { it.text == "Subtitle color" }
                val row = color.parent.parent as View
                assertTrue(row.isEnabled)
                assertTrue(row.performClick())
                assertTrue(colorOpened)
                assertTrue(labels.any { it.text == "Cyan" })
                cards.update(normal.copy(subtitlePreferences = normal.subtitlePreferences.copy(useSystemStyle = true))) { _, _ -> }
                assertFalse(row.isEnabled)
                assertEquals("Overrides size, color and background", labels.first { it.text.toString().startsWith("Overrides") }.text.toString())
                listOf("Subtitle text encoding", "Subtitle font", "Bold subtitle text", "Subtitle position", "Apply embedded styles")
                    .forEach { retired -> assertFalse(labels.any { it.text == retired }) }
            }
        }
    }

    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) for (index in 0 until childCount) yieldAll(getChildAt(index).descendants())
    }
}
