package com.example.streamplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThumbnailSizingTest {
    @Test fun portraitVideoKeepsEnoughHorizontalPixelsForLandscapeCrop() {
        val target = ThumbnailSizing.target(350, 220)
        val decode = ThumbnailSizing.decode(ThumbnailSize(1072, 1920), target)
        assertEquals(ThumbnailSize(350, 627), decode)
        assertTrue(decode.width >= target.width && decode.height >= target.height)
    }

    @Test fun codedLandscapeCanBeDisplayedRotatedPortrait() {
        val target = ThumbnailSizing.target(350, 220)
        val portrait = ThumbnailSize(1920, 1072).rotated(90)
        assertEquals(ThumbnailSize(350, 627), ThumbnailSizing.decode(portrait, target))
    }

    @Test fun capsUnusuallyLargeRequestsAndDoesNotUpscaleTinySource() {
        val target = ThumbnailSizing.target(3000, 2000)
        val decode = ThumbnailSizing.decode(ThumbnailSize(1080, 3840), target)
        assertTrue(target.width * target.height <= 393_216)
        assertTrue(maxOf(decode.width, decode.height) <= 1280)
        assertTrue(decode.width * decode.height <= 655_360)
        val smallSource = ThumbnailSize(100, 160)
        assertEquals(smallSource, ThumbnailSizing.decode(smallSource, target))
    }
}
