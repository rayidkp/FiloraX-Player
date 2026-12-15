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
                assertEquals("com.filorax.player", activity.packageName)
                assertEquals("FiloraX Player", activity.applicationInfo.loadLabel(activity.packageManager).toString())
                assertEquals(R.mipmap.ic_filorax_launcher, activity.applicationInfo.icon)
                val nav = activity.findViewById<BottomNavigationView>(R.id.bottom_nav)
                assertEquals(listOf("Local", "Network", "Playlist", "History"),
                    (0 until nav.menu.size()).map { nav.menu.getItem(it).title.toString() })
                assertEquals(R.id.tab_local, nav.selectedItemId)
                assertTrue(activity.supportFragmentManager.findFragmentById(R.id.tab_content) is LocalFragment)
                assertTrue(activity.findViewById<View>(R.id.toolbar_action).isShown)
                assertTrue(activity.findViewById<View>(R.id.toolbar_search).isShown)
                assertTrue(activity.findViewById<View>(R.id.toolbar_quick_settings).isShown)
                nav.selectedItemId = R.id.tab_home
                assertTrue(activity.supportFragmentManager.findFragmentById(R.id.tab_content) is HomeFragment)
                assertEquals(View.GONE, activity.findViewById<View>(R.id.toolbar_action).visibility)
                nav.selectedItemId = R.id.tab_local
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
                val nav = activity.findViewById<BottomNavigationView>(R.id.bottom_nav)
                assertEquals(R.id.tab_playlist, nav.selectedItemId)
                assertTrue(activity.supportFragmentManager.findFragmentById(R.id.tab_content) is PlaylistFragment)
                nav.selectedItemId = R.id.tab_history
                assertTrue(activity.supportFragmentManager.findFragmentById(R.id.tab_content) is HistoryFragment)
                assertTrue(activity.findViewById<View>(R.id.toolbar_action).isShown)
                activity.findViewById<View>(R.id.toolbar_action).performClick()
                activity.supportFragmentManager.executePendingTransactions()
                assertTrue(activity.supportFragmentManager.findFragmentById(R.id.tab_content) is SettingsFragment)
                activity.findViewById<View>(R.id.toolbar_folder_back).performClick()
                activity.supportFragmentManager.executePendingTransactions()
                assertTrue(activity.supportFragmentManager.findFragmentById(R.id.tab_content) is HistoryFragment)
                nav.selectedItemId = R.id.tab_local
                activity.findViewById<View>(R.id.toolbar_action).performClick()
                activity.supportFragmentManager.executePendingTransactions()
                assertTrue(activity.supportFragmentManager.findFragmentById(R.id.tab_content) is SettingsFragment)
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
