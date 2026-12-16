package com.example.streamplayer

import android.net.Uri
import android.os.SystemClock
import androidx.media3.common.Player
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AutoplaySettingsTest {
    @Test fun existingQueueRespondsToSwitchWithoutRecreatingPlayback() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = StreamStore.get(context)
        val clip = File(context.cacheDir, "autoplay-settings-smoke.wav")
        val samples = 32_000
        val wav = ByteBuffer.allocate(44 + samples * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(capacity() - 8); put("WAVEfmt ".toByteArray())
            putInt(16); putShort(1); putShort(1); putInt(8000); putInt(16000)
            putShort(2); putShort(16); put("data".toByteArray()); putInt(samples * 2)
        }
        clip.writeBytes(wav.array())
        val clips = (1..2).map { StreamEntry(url = Uri.fromFile(clip).toString(), title = "Autoplay $it") }
        waitFor("settings available") { store.ready.value }
        val original = store.state.value.settings.autoplayNext
        fun update(enabled: Boolean) {
            store.mutate { it.copy(settings = it.settings.copy(autoplayNext = enabled)) }
            waitFor("autoplay committed") { store.state.value.settings.autoplayNext == enabled }
        }
        try {
            update(true)
            ActivityScenario.launch<PlayerActivity>(
                PlayerActivity.intent(context, clips, 0, 0L, false, Player.REPEAT_MODE_OFF),
            ).use { scenario ->
                fun matches(predicate: (Player) -> Boolean): Boolean {
                    var match = false
                    scenario.onActivity { host -> match = host.controller?.let(predicate) ?: false }
                    return match
                }
                waitFor("queue ready") { matches { it.playbackState == Player.STATE_READY && it.mediaItemCount == 2 } }
                scenario.onActivity { it.controller?.pause() }
                update(false)
                scenario.onActivity { host -> host.controller?.apply { seekTo(0, 3_450L); play() } }
                waitFor("existing queue pauses at end with autoplay off") {
                    matches { !it.playWhenReady && it.mediaItemCount == 2 &&
                        (it.currentMediaItemIndex == 1 || it.currentPosition >= 3_900L) }
                }
                update(true)
                scenario.onActivity { host -> host.controller?.apply { seekTo(0, 3_450L); play() } }
                waitFor("same queue advances and remains playing with autoplay on") {
                    matches { it.currentMediaItemIndex == 1 && it.playWhenReady && it.mediaItemCount == 2 }
                }
            }
        } finally {
            update(original)
            clip.delete()
        }
    }

    private fun waitFor(message: String, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return
            SystemClock.sleep(60)
        }
        assertTrue(message, false)
    }
}
