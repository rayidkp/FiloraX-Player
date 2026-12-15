package com.example.streamplayer

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.util.TypedValue
import android.view.accessibility.CaptioningManager
import androidx.media3.ui.SubtitleView
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import java.util.Locale

@OptIn(UnstableApi::class)
internal class ExternalSubtitles(private val host: PlayerActivity, private val view: PlayerView) {
    private var sourceById = Bundle()
    private var extensionById = Bundle()
    private var delays = Bundle()
    private var rendered = Bundle()
    private var styleSize = -1
    private var preferences = SubtitlePreferences()
    private var pip = false
    private var styleColor = 0
    private var request = 0

    init {
        view.subtitleView?.addOnLayoutChangeListener { _, _, _, _, bottom, _, _, _, oldBottom ->
            if (bottom != oldBottom) applyPosition()
        }
    }

    fun setPreferences(value: SubtitlePreferences) {
        if (preferences != value) {
            if (preferences.sizeSp != value.sizeSp) styleSize = -1
            preferences = value
        }
        applyStyle()
    }

    fun setInPip(value: Boolean) {
        pip = value
        applyStyle()
    }

    fun refreshForItem(id: String?) {
        val item = host.controller?.currentMediaItem ?: return
        if (id == null || sourceById.containsKey(id)) return
        val uri = item.toStreamEntry().subtitleUri.takeIf { it.isNotBlank() } ?: return
        if (uri.startsWith("content://")) {
            sourceById.putString(id, uri)
            extensionById.putString(id, extension(Uri.parse(uri)) ?: "srt")
        }
    }

    fun restoreEntry(entry: StreamEntry): StreamEntry =
        rendered.getString(entry.id)?.let { entry.copy(subtitleUri = it) } ?: entry

    fun pick(uri: Uri) {
        val item = host.controller?.currentMediaItem ?: return
        val id = item.mediaId
        val ext = extension(uri)
        if (ext == null) {
            host.showMessage("Choose an SRT or VTT file")
            return
        }
        runCatching { host.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        updateFile(id, uri, ext, 0)
    }

    private fun extension(uri: Uri): String? {
        val suppliedName = runCatching {
            host.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment
        val ext = suppliedName.orEmpty().substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext == "srt" || ext == "vtt") return ext
        return when (runCatching { host.contentResolver.getType(uri) }.getOrNull()) {
            "text/vtt" -> "vtt"
            "application/x-subrip", "text/srt" -> "srt"
            else -> null
        }
    }

    fun delayDialog() {
        val id = host.controller?.currentMediaItem?.mediaId
        val raw = id?.let { sourceById.getString(it) }
        if (id == null || raw == null) {
            host.showMessage("Open an external subtitle file first")
            return
        }
        val ext = extensionById.getString(id) ?: "srt"
        val default = delays.getInt(id, 0)
        val area = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (24 * resources.displayMetrics.density).toInt()
            setPadding(pad, 0, pad, 0)
        }
        val label = TextView(host)
        val seek = SeekBar(host).apply {
            max = 100
            progress = ((default + 5_000) / 100).coerceIn(0, max)
            contentDescription = "Subtitle delay"
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                    label.text = "%+.1f s".format((progress - 50) / 10.0)
                }
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
            })
        }
        label.text = "%+.1f s".format(default / 1000.0)
        area.addView(label)
        area.addView(seek, LinearLayout.LayoutParams(-1, -2))
        MaterialAlertDialogBuilder(host).setTitle("External subtitle delay").setView(area)
            .setPositiveButton("Apply") { _, _ -> updateFile(id, Uri.parse(raw), ext, (seek.progress - 50) * 100) }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    fun styleDialog() {
        if (preferences.useSystemStyle) {
            host.showMessage("Using Android caption style")
            return
        }
        host.dialog("Subtitle style", arrayOf("Size", "Color")) { option ->
            if (option == 0) host.dialog("Subtitle size", SIZES, styleSize + 1) {
                styleSize = it - 1
                applyStyle()
            } else host.dialog("Subtitle color", LABELS, styleColor) {
                styleColor = it
                applyStyle()
            }
        }
    }

    private fun applyStyle() {
        val prefs = preferences
        val userCaptions = host.getSystemService(CaptioningManager::class.java).takeIf { prefs.useSystemStyle }
        val family = when (prefs.font) {
            "sans" -> "sans-serif"
            "serif" -> "serif"
            "mono" -> "monospace"
            else -> null
        }
        view.subtitleView?.apply {
            val normal = CaptionStyleCompat(
                COLORS[styleColor], if (prefs.background) Color.BLACK else Color.TRANSPARENT, Color.TRANSPARENT,
                CaptionStyleCompat.EDGE_TYPE_OUTLINE, Color.BLACK,
                Typeface.create(family, if (prefs.bold) Typeface.BOLD else Typeface.NORMAL),
            )
            setStyle(userCaptions?.userStyle?.let(CaptionStyleCompat::createFromCaptionStyle) ?: normal)
            setApplyEmbeddedStyles(prefs.embeddedStyles)
            setApplyEmbeddedFontSizes(prefs.embeddedStyles)
            val userScale = userCaptions?.fontScale ?: 1f
            when {
                pip || userCaptions != null ->
                    setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * userScale)
                styleSize >= 0 -> setFractionalTextSize(floatArrayOf(.038f, .0533f, .070f, .090f)[styleSize])
                else -> setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, prefs.sizeSp.toFloat())
            }
        }
        applyPosition()
    }

    private fun applyPosition() {
        view.subtitleView?.let { subtitle ->
            subtitle.translationY = if (pip) 0f else -(subtitle.height * preferences.verticalPercent / 100f)
        }
    }

    private fun updateFile(id: String, source: Uri, ext: String, offset: Int) {
        val seq = ++request
        val charset = preferences.encoding
        Thread({
            val transformed = runCatching {
                val input = host.contentResolver.openInputStream(source)
                    ?: error("File is unavailable")
                val bytes = input.use { stream ->
                    val out = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    while (true) {
                        val n = stream.read(buffer)
                        if (n < 0) break
                        if (out.size() + n > MAX_SUBTITLE_BYTES) error("File is too large")
                        out.write(buffer, 0, n)
                    }
                    out.toByteArray()
                }
                val data = SubtitleTextDecoder.decode(bytes, charset)
                if (ext == "vtt") require(data.startsWith("WEBVTT"))
                else require(data.lineSequence().any { TIMING.matches(it) })
                val output = File(host.filesDir, "external-subtitles").apply { mkdirs() }
                val key = java.security.MessageDigest.getInstance("SHA-256")
                    .digest("$id|$source|$offset|$charset".toByteArray()).take(16)
                    .joinToString("") { "%02x".format(it) }
                File(output, "$key.$ext").apply {
                    writeText(if (offset == 0) data else shiftTimings(data, ext, offset))
                }
            }
            host.runOnUiThread {
                if (seq != request || host.isFinishing || host.isDestroyed) return@runOnUiThread
                val player = host.controller ?: return@runOnUiThread
                val current = player.currentMediaItem?.takeIf { it.mediaId == id } ?: return@runOnUiThread
                val file = transformed.getOrElse {
                    host.showMessage("SUBTITLE_FILE_ERROR")
                    return@runOnUiThread
                }
                sourceById.putString(id, source.toString())
                extensionById.putString(id, ext)
                delays.putInt(id, offset)
                val renderedUri = Uri.fromFile(file).toString()
                rendered.putString(id, renderedUri)
                val entry = current.toStreamEntry().copy(subtitleUri = renderedUri)
                val index = player.currentMediaItemIndex
                val position = player.currentPosition
                val resume = player.isCurrentMediaItemSeekable
                player.replaceMediaItem(index, entry.toMediaItem())
                if (resume && position > 0) player.seekTo(index, position)
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .clearOverridesOfType(C.TRACK_TYPE_TEXT).build()
                if (player.playbackState == androidx.media3.common.Player.STATE_IDLE) player.prepare()
                host.showMessage("Subtitles loaded")
            }
        }, "subtitle-file").start()
    }

    fun save(out: Bundle) {
        out.putBundle("subtitleSources", sourceById)
        out.putBundle("subtitleExtensions", extensionById)
        out.putBundle("subtitleDelays", delays)
        out.putBundle("subtitleRendered", rendered)
        out.putInt("subtitleSize", styleSize)
        out.putInt("subtitleColor", styleColor)
    }

    fun restore(state: Bundle?) {
        sourceById = state?.getBundle("subtitleSources") ?: Bundle()
        extensionById = state?.getBundle("subtitleExtensions") ?: Bundle()
        delays = state?.getBundle("subtitleDelays") ?: Bundle()
        rendered = state?.getBundle("subtitleRendered") ?: Bundle()
        styleSize = state?.getInt("subtitleSize", -1)?.coerceIn(-1, 3) ?: -1
        styleColor = state?.getInt("subtitleColor", 0)?.coerceIn(COLORS.indices) ?: 0
        applyStyle()
    }

    companion object {
        private val SIZES = arrayOf("Use settings", "Small", "Normal", "Large", "Extra large")
        private val LABELS = arrayOf("White", "Yellow", "Cyan", "Green")
        private val COLORS = intArrayOf(Color.WHITE, Color.YELLOW, Color.CYAN, Color.GREEN)
        private const val MAX_SUBTITLE_BYTES = 8 * 1024 * 1024
        private val TIMING = Regex("""^(\s*)((?:\d+:)?\d{2}:\d{2}[.,]\d{3})(\s+-->\s+)((?:\d+:)?\d{2}:\d{2}[.,]\d{3})(.*)$""")

        internal fun shiftTimings(body: String, ext: String, offset: Int): String =
            body.lineSequence().joinToString("\n") { line ->
                val m = TIMING.matchEntire(line) ?: return@joinToString line
                val parts = m.groupValues
                parts[1] + shift(parts[2], offset, ext) + parts[3] + shift(parts[4], offset, ext) + parts[5]
            }

        private fun shift(value: String, offset: Int, ext: String): String {
            val parts = value.split(':', '.', ',').map(String::toLong)
            val h = if (parts.size == 4) parts[0] else 0
            val m = parts[parts.size - 3]
            val s = parts[parts.size - 2]
            val total = (((h * 60 + m) * 60 + s) * 1000 + parts.last() + offset).coerceAtLeast(0)
            val delim = if (ext == "srt") ',' else '.'
            return String.format(
                Locale.US, "%02d:%02d:%02d%c%03d",
                total / 3_600_000, total / 60_000 % 60, total / 1_000 % 60, delim, total % 1_000,
            )
        }
    }
}
