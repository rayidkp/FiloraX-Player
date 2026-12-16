package com.example.streamplayer

import dev.anilbeesetti.nextplayer.core.model.Video
import org.junit.Assert.assertEquals
import org.junit.Test

class LocalLibrarySortTest {
    private fun video(episode: Int, duration: Long = 0, date: Long = 0, size: Long = 0) = Video(
        id = episode.toLong(),
        path = "/Movies/Episode $episode.mkv",
        duration = duration,
        uriString = "content://example/$episode",
        nameWithExtension = "Episode $episode.mkv",
        width = 1920,
        height = 1080,
        size = size,
        dateModified = date,
    )

    @Test fun titleAndLocationSortNumberedFilesNaturally() {
        val files = listOf(video(10), video(2), video(1))
        for (key in listOf("name", "location")) {
            assertEquals(listOf(1L, 2L, 10L), files.sortedWith(parseLocalSort(key, false).videoComparator()).map { it.id })
            assertEquals(listOf(10L, 2L, 1L), files.sortedWith(parseLocalSort(key, true).videoComparator()).map { it.id })
        }
    }

    @Test fun durationDateAndSizeLabelsMatchTheUnderlyingOrder() {
        val files = listOf(video(1, 99, 99, 99), video(2, 1, 1, 1))
        val labels = mapOf("duration" to ("Shortest" to "Longest"), "date" to ("Oldest" to "Newest"),
            "size" to ("Smallest" to "Largest"))
        labels.forEach { (key, label) ->
            assertEquals(label, localSortLabels(key))
            assertEquals(listOf(2L, 1L), files.sortedWith(parseLocalSort(key, false).videoComparator()).map { it.id })
            assertEquals(listOf(1L, 2L), files.sortedWith(parseLocalSort(key, true).videoComparator()).map { it.id })
        }
    }
}
