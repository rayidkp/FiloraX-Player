package com.example.streamplayer

import android.app.Activity
import android.net.Uri
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import dev.anilbeesetti.nextplayer.feature.player.PlayerActivity as NextPlayerActivity
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class UpstreamPlaybackTest {
    @Test fun mainScreenPlaysMkvInUpstreamActivityAndRecordsFiloraXHistory() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val file = File.createTempFile("FiloraX-upstream-", ".mkv", context.cacheDir)
        val url = Uri.fromFile(file).toString()
        instrumentation.context.assets.open("track-timing-fixture.mkv").use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        }
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                waitFor("FiloraX settings load") { StreamStore.get(context).ready.value }
                scenario.onActivity { it.playEntries(listOf(StreamEntry(url = url)), offerResume = false) }
                waitFor("real Next Player activity is resumed") {
                    currentActivity(instrumentation) is NextPlayerActivity
                }
                waitFor("playback started and wrote FiloraX history") {
                    StreamStore.get(context).state.value.history.any { it.entry.url == url }
                }
                val opened = currentActivity(instrumentation)
                assertNotNull(opened)
                instrumentation.runOnMainSync { opened?.finish() }
            }
        } finally {
            file.delete()
            StreamStore.get(context).mutate { state ->
                state.copy(history = state.history.filterNot { it.entry.url == url })
            }
        }
    }

    private fun currentActivity(instrumentation: android.app.Instrumentation): Activity? {
        var current: Activity? = null
        instrumentation.runOnMainSync {
            current = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).firstOrNull()
        }
        return current
    }

    private fun waitFor(message: String, condition: () -> Boolean) {
        val stop = SystemClock.elapsedRealtime() + 12_000L
        while (SystemClock.elapsedRealtime() < stop) {
            if (condition()) return
            Thread.sleep(70)
        }
        assertTrue(message, condition())
    }
}
