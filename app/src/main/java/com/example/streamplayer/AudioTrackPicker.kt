package com.example.streamplayer

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.Locale
import kotlin.math.min

internal object AudioTrackPicker {
    private data class Item(val group: Tracks.Group?, val index: Int, val title: String, val detail: String = "", val disabled: Boolean = false)

    fun show(host: PlayerActivity, player: Player, type: Int) {
        val subtitles = type == C.TRACK_TYPE_TEXT
        val tracks = player.currentTracks.groups.filter { it.type == type }.flatMap { group ->
            (0 until group.length).filter(group::isTrackSupported).map { group to it }
        }.mapIndexed { n, (group, index) ->
            val format = group.getTrackFormat(index)
            val language = language(format.language)
            val title = format.label?.trim()?.takeIf { it.isNotEmpty() } ?: language ?: "Track ${n + 1}"
            val details = if (subtitles) {
                listOfNotNull(language?.takeUnless { it.equals(title, ignoreCase = true) },
                    "Forced".takeIf { (format.selectionFlags and C.SELECTION_FLAG_FORCED) != 0 })
            } else {
                listOfNotNull(language?.takeUnless { it.equals(title, ignoreCase = true) }, codec(format), channels(format.channelCount))
            }
            Item(group, index, title, details.joinToString(" · "))
        }
        val choices = buildList {
            add(Item(null, -1, "Auto"))
            if (subtitles) add(Item(null, -1, "Off", disabled = true))
            addAll(tracks)
        }
        val parameters = player.trackSelectionParameters
        val active = parameters.overrides.values.firstOrNull { it.mediaTrackGroup.type == type }
        val selection = if (subtitles && type in parameters.disabledTrackTypes) 1 else choices.indexOfFirst {
            active != null && it.group?.mediaTrackGroup == active.mediaTrackGroup && it.index in active.trackIndices
        }.coerceAtLeast(0)
        val surface = MaterialColors.getColor(host, com.google.android.material.R.attr.colorOnSurface, Color.WHITE)
        val accent = MaterialColors.getColor(host, androidx.appcompat.R.attr.colorPrimary, 0xffffd760.toInt())
        fun dp(value: Int) = (value * host.resources.displayMetrics.density).toInt()
        lateinit var dialog: androidx.appcompat.app.AlertDialog
        val area = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(12), dp(10))
        }
        for ((i, item) in choices.withIndex()) {
            val checked = i == selection
            val row = LinearLayout(host).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(48)
                setPadding(dp(10), dp(4), dp(10), dp(4))
                isClickable = true
                isFocusable = true
                isSelected = checked
                background = GradientDrawable().apply {
                    cornerRadius = dp(10).toFloat()
                    setColor(if (checked) (accent and 0x00ffffff) or 0x24000000 else Color.TRANSPARENT)
                }
                contentDescription = listOf(item.title, item.detail).filter(String::isNotBlank).joinToString(", ")
                setOnClickListener {
                    val parameters = player.trackSelectionParameters.buildUpon()
                        .clearOverridesOfType(type)
                        .setTrackTypeDisabled(type, item.disabled)
                    item.group?.let { parameters.setOverrideForType(TrackSelectionOverride(it.mediaTrackGroup, item.index)) }
                    player.trackSelectionParameters = parameters.build()
                    host.rememberCurrentTrackSelection(type)
                    dialog.dismiss()
                }
            }
            val text = LinearLayout(host).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(host).apply {
                    this.text = item.title
                    textSize = 15f
                    maxLines = 2
                    setTextColor(surface)
                    if (checked) setTypeface(typeface, Typeface.BOLD)
                    importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                })
                if (item.detail.isNotBlank()) addView(TextView(host).apply {
                    this.text = item.detail
                    textSize = 12f
                    maxLines = 2
                    setTextColor((surface and 0x00ffffff) or 0xb5000000.toInt())
                    importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                })
            }
            row.addView(text, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(ImageView(host).apply {
                if (checked) {
                    setImageResource(R.drawable.ic_audio_track_checked)
                    imageTintList = ColorStateList.valueOf(accent)
                }
                importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(22), dp(22)))
            area.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(2) })
        }
        val body = LinearLayout(host)
        val scroll = ScrollView(host).apply { addView(area); isFillViewport = false }
        val availableHeight = host.window.decorView.height.takeIf { it > 0 } ?: host.resources.displayMetrics.heightPixels
        val maxHeight = min(dp(350), (availableHeight * .52f).toInt()).coerceAtLeast(dp(76))
        body.addView(scroll, ViewGroup.LayoutParams(-1, if (choices.size * dp(51) > maxHeight) maxHeight else -2))
        dialog = MaterialAlertDialogBuilder(host).setTitle(if (subtitles) "Subtitles" else "Audio")
            .setView(body).create()
        dialog.show()
        if (selection > 0) scroll.post {
            val selectedRow = area.getChildAt(selection)
            if (selectedRow.bottom > scroll.height) scroll.scrollTo(0, selectedRow.top)
        }
    }

    private fun language(code: String?): String? {
        val clean = code?.trim()?.takeIf { it.isNotEmpty() && !it.equals("und", true) } ?: return null
        val locale = Locale.forLanguageTag(clean.replace('_', '-'))
        return locale.getDisplayLanguage(Locale.getDefault()).takeIf { it.isNotBlank() } ?: clean
    }

    private fun channels(count: Int) = when (count) {
        1 -> "Mono"
        2 -> "Stereo"
        6 -> "5.1"
        8 -> "7.1"
        in 3..64 -> "$count ch"
        else -> null
    }

    private fun codec(format: Format) = when (format.sampleMimeType) {
        "audio/mp4a-latm" -> "AAC"
        "audio/ac3" -> "AC-3"
        "audio/eac3" -> "E-AC-3"
        "audio/eac3-joc" -> "E-AC-3 Atmos"
        "audio/ac4" -> "AC-4"
        "audio/opus" -> "Opus"
        "audio/vorbis" -> "Vorbis"
        "audio/flac" -> "FLAC"
        "audio/mpeg" -> "MP3"
        "audio/raw" -> "PCM"
        "audio/true-hd" -> "TrueHD"
        "audio/vnd.dts" -> "DTS"
        "audio/vnd.dts.hd" -> "DTS-HD"
        else -> format.sampleMimeType?.removePrefix("audio/")?.takeUnless { it.isBlank() || it == "unknown" }
            ?: format.codecs?.takeIf(String::isNotBlank)
    }
}
