package com.example.streamplayer

import android.text.InputType
import android.util.LruCache
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.Player
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.net.URI
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Replaces only text from the current Media3 cue group. Original timing and positioning stay native. */
@OptIn(UnstableApi::class)
internal class SubtitleTranslation(private val host: PlayerActivity, private val view: PlayerView) {
    private data class Settings(val url: URI, val source: String, val target: String, val key: String)
    private var settings: Settings? = null
    private val cache = LruCache<String, String>(180)
    private var pending: Job? = null
    private var current = emptyList<Cue>()
    private var failureReported = false
    private var blockedUntil = 0L
    private var version = 0L
    private var shown = false

    fun show() {
        if (host.isPrivatePlayback) return
        val previous = settings
        val panel = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            val side = (24 * resources.displayMetrics.density).toInt()
            setPadding(side, 0, side, 0)
        }
        panel.addView(TextView(host).apply {
            text = "Selected subtitle text is sent to your chosen server. Video, audio and filenames aren’t sent. Image-based subtitles can’t be translated."
            val bottom = (8 * resources.displayMetrics.density).toInt()
            setPadding(0, 0, 0, bottom)
        })
        fun field(label: String, value: String, input: Int) = EditText(host).also {
            it.hint = label
            it.contentDescription = label
            it.inputType = input
            it.setSingleLine()
            it.setText(value)
            panel.addView(it)
        }
        val url = field("LibreTranslate HTTPS URL", previous?.url?.toString().orEmpty(),
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        val source = field("Source language (e.g. auto, en, hi)", previous?.source ?: "auto", InputType.TYPE_CLASS_TEXT)
        val target = field("Target language (e.g. ml, en, hi)", previous?.target ?: "ml", InputType.TYPE_CLASS_TEXT)
        val key = field("API key (optional)", previous?.key.orEmpty(),
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val dialog = MaterialAlertDialogBuilder(host)
            .setTitle("Translate subtitles")
            .setView(android.widget.ScrollView(host).apply { addView(panel) })
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton("Enable for this session", null).apply {
                if (previous != null) setNeutralButton("Turn off") { _, _ -> disable() }
            }.show()
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val endpoint = runCatching { SubtitleTranslationClient.endpoint(url.text.toString()) }.getOrNull()
            val from = source.text.toString().trim()
            val to = target.text.toString().trim()
            val token = key.text.toString().trim()
            when {
                endpoint == null -> url.error = "Enter a valid HTTPS server URL"
                from != "auto" && !SubtitleTranslationClient.validLanguage(from) -> source.error = "Use auto or a language code"
                !SubtitleTranslationClient.validLanguage(to) -> target.error = "Enter a target language code"
                token.length > 512 -> key.error = "API key is too long"
                else -> {
                    replaceSettings(Settings(endpoint, from, to, token))
                    dialog.dismiss()
                    host.controller?.let { player ->
                        if (player.isCommandAvailable(Player.COMMAND_GET_TEXT)) onCues(player.currentCues.cues)
                    }
                }
            }
        }
    }

    private fun replaceSettings(next: Settings?) {
        invalidate()
        cache.evictAll()
        settings = next
        failureReported = false
        blockedUntil = 0L
    }

    private fun disable() {
        val original = current
        replaceSettings(null)
        view.subtitleView?.setCues(original)
    }

    fun activate() { shown = !host.isPrivatePlayback }

    /** Also suspend in PiP; a background player must not send caption text. */
    fun deactivate() {
        shown = false
        if (settings != null) view.subtitleView?.setCues(current)
        invalidate()
    }

    fun invalidate() {
        version++
        pending?.cancel()
        pending = null
        current = emptyList()
    }

    fun onCues(cues: List<Cue>) {
        if (!shown || host.isPrivatePlayback) return
        val config = settings ?: return
        if (cues == current && pending?.isActive == true) return
        invalidate()
        current = cues
        if (host.isInPictureInPictureMode || !host.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        // An image cue is preserved; only plain text is ever sent. Keep original cues visible while waiting.
        val texts = cues.mapNotNull { it.text?.toString()?.takeIf { value -> value.isNotBlank() && value.length <= 1_000 } }
            .distinct().take(8)
        if (texts.isEmpty()) return
        val missing = texts.filter { cache.get(it) == null }
        if (missing.isEmpty()) {
            render(cues)
            return
        }
        if (android.os.SystemClock.elapsedRealtime() < blockedUntil) return
        val revision = version
        pending = host.lifecycleScope.launch {
            delay(120)
            val translated = try {
                translate(config, missing)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                if (revision == version && shown) {
                    blockedUntil = android.os.SystemClock.elapsedRealtime() + 15_000
                    if (!failureReported) {
                        failureReported = true
                        host.showMessage("Translation unavailable. Original subtitles are still on.")
                    }
                }
                return@launch
            }
            if (revision == version && shown && settings === config && !host.isInPictureInPictureMode &&
                host.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                missing.zip(translated).forEach { (before, after) -> cache.put(before, after) }
                render(cues)
            }
        }
    }

    private fun render(cues: List<Cue>) {
        view.subtitleView?.setCues(cues.map { old ->
            old.text?.toString()?.let(cache::get)?.let { old.buildUpon().setText(it).build() } ?: old
        })
    }

    private suspend fun translate(configuration: Settings, text: List<String>): List<String> =
        suspendCancellableCoroutine { continuation ->
            val connection = SubtitleTranslationClient.connect(configuration.url)
            continuation.invokeOnCancellation { connection.disconnect() }
            val work = Runnable {
                if (continuation.isActive) {
                    val result = runCatching {
                        val request = SubtitleTranslationClient.request(text, configuration.source, configuration.target, configuration.key)
                        SubtitleTranslationClient.exchange(connection, request, text.size)
                    }
                    connection.disconnect()
                    continuation.resumeWith(result)
                }
            }
            try {
                requests.execute(work)
            } catch (e: java.util.concurrent.RejectedExecutionException) {
                connection.disconnect()
                continuation.resumeWith(Result.failure(e))
            }
        }

    private companion object {
        val requests = ThreadPoolExecutor(1, 1, 20, TimeUnit.SECONDS, ArrayBlockingQueue(2)) { work ->
            Thread(work, "Subtitle translation").apply { isDaemon = true }
        }.apply { allowCoreThreadTimeOut(true) }
    }
}
