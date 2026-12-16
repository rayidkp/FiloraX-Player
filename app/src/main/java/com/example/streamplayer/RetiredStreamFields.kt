package com.example.streamplayer

import org.json.JSONArray
import org.json.JSONObject

/** Removes obsolete credentials in-place in known stream entries and keeps unrecognized data intact. */
internal object RetiredStreamFields {
    private val entryKeys = listOf("cookie", "license", "drmScheme")
    val legacyPreferenceKeys = listOf("cookie", "license", "scheme", "drmScheme")

    fun library(raw: String): String? {
        val root = JSONObject(raw)
        var changed = strip(root.optJSONObject("home"))
        for (entry in objects(root.optJSONArray("local"))) if (strip(entry)) changed = true
        for (record in objects(root.optJSONArray("history"))) if (strip(record.optJSONObject("entry"))) changed = true
        for (playlist in objects(root.optJSONArray("playlists"))) {
            for (entry in objects(playlist.optJSONArray("items"))) if (strip(entry)) changed = true
        }
        return if (changed) root.toString() else null
    }

    fun queue(raw: String): String? {
        val root = JSONArray(raw)
        var changed = false
        for (entry in objects(root)) if (strip(entry)) changed = true
        return if (changed) root.toString() else null
    }

    private fun strip(entry: JSONObject?): Boolean {
        if (entry == null) return false
        var changed = false
        for (key in entryKeys) if (entry.has(key)) {
            entry.remove(key)
            changed = true
        }
        return changed
    }

    private fun objects(array: JSONArray?): Sequence<JSONObject> =
        if (array == null) emptySequence() else (0 until array.length()).asSequence().mapNotNull(array::optJSONObject)
}
