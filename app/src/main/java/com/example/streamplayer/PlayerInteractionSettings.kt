package com.example.streamplayer

import org.json.JSONObject

data class PlayerInteractionSettings(
    val volumeSwipe: Boolean = true,
    val brightnessSwipe: Boolean = true,
    val horizontalSeek: Boolean = true,
    val pinchZoom: Boolean = true,
    val pan: Boolean = false,
    val doubleTap: String = "both",
    val holdSpeed: Boolean = false,
    val holdRate: Float = 2f,
    val seekSeconds: Int = 10,
    val seekBarPreview: Boolean = true,
    val seekSensitivity: Float = .5f,
    val volumeSensitivity: Float = .5f,
    val brightnessSensitivity: Float = .5f,
    val alignment: String = "left",
    val hideButtonBackgrounds: Boolean = false,
    val remainingTime: Boolean = false,
    val defaultAspect: Int = 0,
    val defaultRepeat: Int = 0,
    val tunneledPlayback: Boolean = false,
) {
    internal fun toJson() = JSONObject().apply {
        put("volumeSwipe", volumeSwipe); put("brightnessSwipe", brightnessSwipe)
        put("horizontalSeek", horizontalSeek); put("pinchZoom", pinchZoom); put("pan", pan)
        put("doubleTap", doubleTap); put("holdSpeed", holdSpeed); put("holdRate", holdRate)
        put("seekBarPreview", seekBarPreview); put("seekSeconds", seekSeconds); put("seekSensitivity", seekSensitivity)
        put("volumeSensitivity", volumeSensitivity); put("brightnessSensitivity", brightnessSensitivity)
        put("alignment", alignment); put("hideButtonBackgrounds", hideButtonBackgrounds)
        put("remainingTime", remainingTime); put("defaultAspect", defaultAspect)
        put("defaultRepeat", defaultRepeat); put("tunneledPlayback", tunneledPlayback)
    }

    companion object {
        internal fun fromJson(json: JSONObject?): PlayerInteractionSettings {
            val v = json ?: return PlayerInteractionSettings()
            fun number(key: String, default: Double, low: Double, high: Double) =
                v.optDouble(key, default).takeIf(Double::isFinite)?.coerceIn(low, high)?.toFloat() ?: default.toFloat()
            return PlayerInteractionSettings(
                volumeSwipe = v.optBoolean("volumeSwipe", true),
                brightnessSwipe = v.optBoolean("brightnessSwipe", true),
                horizontalSeek = v.optBoolean("horizontalSeek", true),
                pinchZoom = v.optBoolean("pinchZoom", true),
                pan = v.optBoolean("pan"),
                doubleTap = v.optString("doubleTap").takeIf { it in setOf("both", "seek", "play", "off") } ?: "both",
                holdSpeed = v.optBoolean("holdSpeed"),
                holdRate = number("holdRate", 2.0, 1.0, 4.0),
                seekBarPreview = v.optBoolean("seekBarPreview", true),
                seekSeconds = v.optInt("seekSeconds", 10).coerceIn(1, 60),
                seekSensitivity = number("seekSensitivity", .5, .1, 1.0),
                volumeSensitivity = number("volumeSensitivity", .5, .1, 1.0),
                brightnessSensitivity = number("brightnessSensitivity", .5, .1, 1.0),
                alignment = v.optString("alignment").takeIf { it in setOf("left", "center", "right") } ?: "left",
                hideButtonBackgrounds = v.optBoolean("hideButtonBackgrounds"),
                remainingTime = v.optBoolean("remainingTime"),
                defaultAspect = v.optInt("defaultAspect").coerceIn(0, 4),
                defaultRepeat = v.optInt("defaultRepeat").coerceIn(0, 2),
                tunneledPlayback = v.optBoolean("tunneledPlayback"),
            )
        }
    }
}
