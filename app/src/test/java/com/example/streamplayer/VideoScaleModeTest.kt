package com.example.streamplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoScaleModeTest {
    @Test fun sevenModesMapToThreeMedia3FramingStrategies() {
        val modes = VideoScaleMode.entries
        assertEquals(listOf("Fit", "Fill", "Original", "Stretch", "Crop", "16:9", "4:3"), modes.map { it.label })
        assertEquals(setOf(VideoScaleMode.Fill, VideoScaleMode.Crop),
            modes.filter { it.framing == VideoScaleMode.Framing.Cover }.toSet())
        assertEquals(listOf(VideoScaleMode.Stretch), modes.filter { it.framing == VideoScaleMode.Framing.Stretch })
        assertEquals(VideoScaleMode.Stretch, VideoScaleMode.saved(null, 2))
        assertEquals(VideoScaleMode.Original, VideoScaleMode.saved("Original", 2))
    }

    @Test fun ratioViewportsFitPortraitAndLandscapeWithoutDistortingVideo() {
        val wide = VideoScaleMode.SixteenNine
        val box = VideoScaleMode.FourThree
        assertEquals(1080 to 608, wide.viewport(1080, 1920))
        assertEquals(1920 to 1080, wide.viewport(1920, 1080))
        assertEquals(1080 to 810, box.viewport(1080, 1920))
        assertEquals(1440 to 1080, box.viewport(1920, 1080))
        assertNull(box.viewport(0, 1080))
        assertNull(VideoScaleMode.Fit.viewport(1080, 1920))
    }

    @Test fun originalDoesNotUpscaleSmallVideosAndHonorsAnamorphicSources() {
        val original = VideoScaleMode.Original
        // A 64x64 video need not be forced to fill its measured 1080x1080 surface.
        val small = original.magnification(1080, 1080, 64, 64, 1f, 1f)
        assertEquals(64f, 1080 * small, .001f)
        // Corrected display size for a 720x480 stream using 32:27 pixels.
        val anamorphic = original.magnification(1280, 720, 720, 480, 32f / 27f, 1f)
        assertEquals(853.333f, 1280 * anamorphic, .01f)
        assertEquals(480f, 720 * anamorphic, .01f)
        assertEquals(4f, original.magnification(1920, 1080, 7680, 4320, 1f, 1f), .001f)
    }

    @Test fun pinchMultipliesTheBaseFramingAndCropDiffersFromFill() {
        val fill = VideoScaleMode.Fill.magnification(1080, 1080, 64, 64, 1f, 2f)
        val crop = VideoScaleMode.Crop.magnification(1080, 1080, 64, 64, 1f, 2f)
        assertEquals(2f, fill, .001f)
        assertTrue(crop > fill)
        assertEquals(2.3f, crop, .001f)
    }
}
