package com.example.streamplayer

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi

@OptIn(UnstableApi::class)
internal object VideoVariantSelection {
    data class Variant(
        val group: TrackGroup,
        val index: Int,
        val label: String,
        val height: Int,
        val width: Int,
        val bitrate: Int,
    )

    fun available(tracks: Tracks): List<Variant> =
        tracks.groups.asSequence().filter { it.type == C.TRACK_TYPE_VIDEO }.flatMap { group ->
            (0 until group.length).asSequence().filter(group::isTrackSupported).map { index ->
                val format = group.getTrackFormat(index)
                val dimensions = when {
                    format.height > 0 -> "${format.height}p"
                    format.width > 0 -> "${format.width} px wide"
                    else -> null
                }
                val bitrate = format.bitrate.takeIf { it > 0 }?.let { "${it / 1000} kbps" }
                val codec = when (format.sampleMimeType) {
                    "video/avc" -> "H.264"
                    "video/hevc" -> "HEVC"
                    "video/av01" -> "AV1"
                    "video/x-vnd.on2.vp9" -> "VP9"
                    "video/dolby-vision" -> "Dolby Vision"
                    else -> null
                }
                Variant(group.mediaTrackGroup, index, listOfNotNull(dimensions, bitrate, codec).joinToString(" · "),
                    format.height, format.width, format.bitrate)
            }
        }.sortedWith(compareByDescending<Variant> { it.height }.thenByDescending { it.width }
            .thenByDescending { it.bitrate }).toList().let { items ->
            val counts = items.groupingBy { it.label }.eachCount()
            items.mapIndexed { index, item ->
                val label = item.label
                item.copy(label = when {
                    label.isBlank() -> "Variant ${index + 1}"
                    counts[label] != 1 -> "$label · Variant ${index + 1}"
                    else -> label
                })
            }
        }

    fun selectedIndex(player: Player, variants: List<Variant>): Int {
        val manual = player.trackSelectionParameters.overrides.values.firstOrNull {
            it.mediaTrackGroup.type == C.TRACK_TYPE_VIDEO && it.trackIndices.size == 1
        } ?: return 0
        return variants.indexOfFirst { it.group == manual.mediaTrackGroup && it.index == manual.trackIndices.single() } + 1
    }

    fun apply(
        player: Player, mediaId: String, mediaIndex: Int, variant: Variant?,
    ): Boolean {
        if (player.currentMediaItem?.mediaId != mediaId || player.currentMediaItemIndex != mediaIndex ||
            !player.isCommandAvailable(Player.COMMAND_SET_TRACK_SELECTION_PARAMETERS)
        ) return false
        if (variant != null && player.currentTracks.groups.none { group ->
            group.mediaTrackGroup == variant.group && variant.index in 0 until group.length &&
                group.isTrackSupported(variant.index)
        }) return false
        val selection = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_VIDEO).setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false)
        if (variant != null) selection.setOverrideForType(TrackSelectionOverride(variant.group, variant.index))
        player.trackSelectionParameters = selection.build()
        return true
    }
}
