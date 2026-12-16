package com.example.streamplayer

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import java.security.MessageDigest

/** Remembers an explicit selection for regular device files without keeping their paths or titles. */
@OptIn(UnstableApi::class)
internal class PlaybackTrackMemory(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("playback_track_selection", Context.MODE_PRIVATE)

    fun remember(player: Player, type: Int) {
        if (type !in TYPES) return
        val key = key(player.currentMediaItem?.toStreamEntry(), type) ?: return
        val parameters = player.trackSelectionParameters
        val override = parameters.overrides.values.firstOrNull { it.mediaTrackGroup.type == type }
        val value = when {
            type in parameters.disabledTrackTypes -> OFF
            override != null -> override.trackIndices.firstOrNull()?.let { index ->
                val group = override.mediaTrackGroup
                trackKey(group.id, index, group.getFormat(index))
            }
            else -> null
        }
        val edit = prefs.edit()
        val all = prefs.all
        if (value == null) edit.remove(key)
        else {
            val now = System.currentTimeMillis()
            if (key !in all && all.size >= MAX_ENTRIES) {
                all.entries.minByOrNull { (it.value as? String)?.substringBefore(':')?.toLongOrNull() ?: 0L }
                    ?.let { edit.remove(it.key) }
            }
            edit.putString(key, "$now:$value")
        }
        edit.apply()
    }

    fun reset(player: Player) {
        val previous = player.trackSelectionParameters
        val next = previous.buildUpon()
        TYPES.forEach { type ->
            next.clearOverridesOfType(type).setTrackTypeDisabled(type, false)
        }
        val result = next.build()
        if (result != previous) player.trackSelectionParameters = result
    }

    /** Returns true when all choices were resolved, or the item has nothing to restore. */
    fun restore(player: Player, entry: StreamEntry?): Boolean {
        val previous = player.trackSelectionParameters
        val next = previous.buildUpon()
        var complete = true
        for (type in TYPES) {
            val key = key(entry, type) ?: continue
            val value = prefs.getString(key, null)?.substringAfter(':') ?: continue
            if (value == OFF) {
                // Old versions let users disable audio. Restore the media default instead;
                // an explicit per-file subtitle Off remains valid.
                next.clearOverridesOfType(type).setTrackTypeDisabled(type, type == C.TRACK_TYPE_TEXT)
                continue
            }
            val match = player.currentTracks.groups.asSequence().filter { it.type == type }.mapNotNull { group ->
                (0 until group.length).firstOrNull {
                    group.isTrackSupported(it) && trackKey(group.mediaTrackGroup.id, it, group.getTrackFormat(it)) == value
                }?.let { TrackSelectionOverride(group.mediaTrackGroup, it) }
            }.firstOrNull()
            if (match == null) complete = false
            else next.setTrackTypeDisabled(type, false).setOverrideForType(match)
        }
        val result = next.build()
        if (result != previous) player.trackSelectionParameters = result
        return complete
    }

    private fun key(entry: StreamEntry?, type: Int): String? {
        if (entry == null || entry.url.isBlank() || entry.referencesVault(app)) return null
        val scheme = Uri.parse(entry.url).scheme
        if (scheme != "content" && scheme != "file") return null
        return "${digest(entry.url)}:$type"
    }

    private fun trackKey(groupId: String, index: Int, format: Format) = digest(listOf(
        groupId, index, format.id, format.label, format.language, format.sampleMimeType,
        format.channelCount, format.roleFlags, format.selectionFlags,
    ).joinToString("\u0000"))

    private fun digest(text: String): String = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    companion object {
        private val TYPES = intArrayOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_TEXT)
        private const val MAX_ENTRIES = 400
        private const val OFF = "off"
    }
}

internal fun Float.safePlaybackSpeed(): Float = takeIf { it.isFinite() }?.coerceIn(.25f, 2f) ?: 1f
