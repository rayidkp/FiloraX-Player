package com.example.streamplayer

import kotlin.math.roundToInt

/** The presentation constraint and pinch magnification are independent. */
internal enum class VideoScaleMode(
    val label: String,
    val framing: Framing = Framing.Contain,
    val ratio: Double? = null,
) {
    Fit("Fit"),
    Fill("Fill", Framing.Cover),
    Original("Original"),
    Stretch("Stretch", Framing.Stretch),
    Crop("Crop", Framing.Cover),
    SixteenNine("16:9", ratio = 16.0 / 9.0),
    FourThree("4:3", ratio = 4.0 / 3.0);

    enum class Framing { Contain, Cover, Stretch }

    val fillsScreen: Boolean get() = framing != Framing.Contain

    /** A proportion-preserving viewport centered by the containing view. */
    fun viewport(width: Int, height: Int): Pair<Int, Int>? {
        val target = ratio ?: return null
        if (width <= 0 || height <= 0) return null
        return if (width.toDouble() / height > target) {
            ((height * target).roundToInt().coerceIn(1, width)) to height
        } else width to ((width / target).roundToInt().coerceIn(1, height))
    }

    fun magnification(
        surfaceWidth: Int,
        surfaceHeight: Int,
        videoWidth: Int,
        videoHeight: Int,
        pixelAspect: Float,
        pinch: Float,
    ): Float {
        val base = when (this) {
            // Extra centered crop beyond normal edge-to-edge Fill, without stretching the video.
            Crop -> 1.15f
            Original -> {
                if (surfaceWidth <= 0 || surfaceHeight <= 0 || videoWidth <= 0 || videoHeight <= 0) 1f
                else {
                    val aspect = pixelAspect.takeIf { it.isFinite() && it > 0f }?.toDouble() ?: 1.0
                    // Preserve the input pixel aspect (anamorphic encodes are not necessarily square).
                    minOf(videoWidth * aspect / surfaceWidth, videoHeight.toDouble() / surfaceHeight)
                        .toFloat().takeIf { it.isFinite() && it > 0f } ?: 1f
                }
            }
            else -> 1f
        }
        return base * pinch
    }

    companion object {
        fun saved(name: String?, oldIndex: Int): VideoScaleMode = entries.firstOrNull { it.name == name }
            ?: when (oldIndex) {
                1 -> Fill
                2 -> Stretch
                3 -> SixteenNine
                4 -> FourThree
                else -> Fit
            }
    }
}
