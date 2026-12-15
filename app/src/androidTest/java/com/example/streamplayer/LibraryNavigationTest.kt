package com.example.streamplayer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.appcompat.app.AppCompatDelegate
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.bottomnavigation.BottomNavigationView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class LibraryNavigationTest {
    @Test fun navigationHasFourTabsAndLibraryScreensOpen() {
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val nav = activity.findViewById<BottomNavigationView>(R.id.bottom_nav)
                assertEquals(listOf("Home", "Local", "Playlist", "Settings"),
                    (0 until nav.menu.size()).map { nav.menu.getItem(it).title.toString() })
                nav.selectedItemId = R.id.tab_local
                assertTrue(activity.supportFragmentManager.findFragmentById(R.id.tab_content) is LocalFragment)
            }
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { activity ->
                capture(activity, "local")
                val nav = activity.findViewById<BottomNavigationView>(R.id.bottom_nav)
                nav.selectedItemId = R.id.tab_playlist
                assertTrue(activity.supportFragmentManager.findFragmentById(R.id.tab_content) is PlaylistFragment)
            }
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { capture(it, "playlist") }
            scenario.recreate()
            scenario.onActivity { activity ->
                assertEquals(R.id.tab_playlist, activity.findViewById<BottomNavigationView>(R.id.bottom_nav).selectedItemId)
                assertTrue(activity.supportFragmentManager.findFragmentById(R.id.tab_content) is PlaylistFragment)
            }
        }
    }

    private fun capture(host: MainActivity, name: String) {
        val content = host.findViewById<View>(android.R.id.content)
        val directory = host.getExternalFilesDir(null) ?: return
        if (content.width <= 0 || content.height <= 0) return
        val image = Bitmap.createBitmap(content.width, content.height, Bitmap.Config.ARGB_8888)
        content.draw(Canvas(image))
        File(directory, "library-$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
    }
}
