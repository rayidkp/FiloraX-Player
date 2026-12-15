package com.example.streamplayer

import android.app.KeyguardManager
import android.net.Uri
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.appcompat.app.AppCompatDelegate
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.bottomnavigation.BottomNavigationView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class LockedFolderTest {
    @Test fun privateFilesAreHiddenAtEntryAndBlockedInOrdinaryPlayback() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync { AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES) }
        val context = instrumentation.targetContext
        val id = java.util.UUID.randomUUID().toString()
        val record = File(context.noBackupFilesDir, "streamplayer_locked_v1/$id")
        check(record.mkdirs())
        val file = File(record, "media.mp4").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        File(record, "item.json").writeText("""{"name":"Protected test item","file":"media.mp4","addedAt":1}""")
        val url = Uri.fromFile(file).toString()
        try {
            assertTrue(PrivateVault.isPrivatePlaybackUri(context, Uri.parse(url)))
            assertTrue(StreamEntry(url = url).referencesVault(context))
            assertTrue(StreamEntry(url = "https://example.com/media.mp4", subtitleUri = url).referencesVault(context))
            assertFalse(StreamEntry(url = "https://example.com/media.mp4").referencesVault(context))
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { host -> host.playEntries(listOf(StreamEntry(url = url))) }
                instrumentation.waitForIdleSync()
                assertEquals(Lifecycle.State.RESUMED, scenario.state)
                scenario.onActivity { host ->
                    host.findViewById<BottomNavigationView>(R.id.bottom_nav).selectedItemId = R.id.tab_history
                    host.findViewById<View>(R.id.historyLockedCard).performClick()
                    host.supportFragmentManager.executePendingTransactions()
                    assertTrue(host.supportFragmentManager.findFragmentById(R.id.tab_content) is LockedFolderFragment)
                    val secure = host.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true
                    val expected = if (secure) "Locked" else "Set a screen lock in Android Settings"
                    assertEquals(expected, host.findViewById<TextView>(R.id.vault_gate_status).text.toString())
                    assertEquals(View.GONE, host.findViewById<View>(R.id.vault_rows).visibility)
                    assertFalse(host.findViewById<View>(R.id.vault_import).isShown)
                    assertTrue(host.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
                }
            }
        } finally {
            record.deleteRecursively()
        }
    }
}
