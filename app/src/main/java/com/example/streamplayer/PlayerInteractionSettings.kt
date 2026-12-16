package com.example.streamplayer

import org.json.JSONObject

data class PlayerInteractionSettings(
    val volumeSwipe: Boolean = true,
    val brightnessSwipe: Boolean = true,
    val horizontalSeek: Boolean = true,
    val pinchZoom: Boolean = true,
    val doubleTap: String = "both",
    val seekBarPreview: Boolean = true,
    val seekSeconds: Int = 10,
    val material3Controls: Boolean = false,
) {
    internal fun toJson() = JSONObject().apply {
        put("volumeSwipe", volumeSwipe)
        put("brightnessSwipe", brightnessSwipe)
        put("horizontalSeek", horizontalSeek)
        put("pinchZoom", pinchZoom)
        put("doubleTap", doubleTap)
        put("seekBarPreview", seekBarPreview)
        put("seekSeconds", seekSeconds)
        put("material3Controls", material3Controls)
    }

    companion object {
        internal fun fromJson(json: JSONObject?): PlayerInteractionSettings {
            val v = json ?: return PlayerInteractionSettings()
            return PlayerInteractionSettings(
                volumeSwipe = v.optBoolean("volumeSwipe", true),
                brightnessSwipe = v.optBoolean("brightnessSwipe", true),
                horizontalSeek = v.optBoolean("horizontalSeek", true),
                pinchZoom = v.optBoolean("pinchZoom", true),
                doubleTap = v.optString("doubleTap").takeIf { it in setOf("both", "seek", "play", "off") } ?: "both",
                seekBarPreview = v.optBoolean("seekBarPreview", true),
                seekSeconds = v.optInt("seekSeconds", 10).coerceIn(1, 60),
                material3Controls = v.optBoolean("material3Controls", false),
            )
        }
    }
}
