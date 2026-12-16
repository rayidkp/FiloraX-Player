package com.example.streamplayer

import dev.anilbeesetti.nextplayer.core.model.Sort

/** Translate the existing FiloraX storage keys to Next Player's sorting model. */
internal fun parseLocalSort(key: String, descending: Boolean) = Sort(
    by = when (key) {
        "duration" -> Sort.By.LENGTH
        "date" -> Sort.By.DATE
        "size" -> Sort.By.SIZE
        "location" -> Sort.By.PATH
        else -> Sort.By.TITLE
    },
    order = if (descending) Sort.Order.DESCENDING else Sort.Order.ASCENDING,
)

internal fun localSortLabels(key: String): Pair<String, String> = when (parseLocalSort(key, false).by) {
    Sort.By.TITLE, Sort.By.PATH -> "A–Z" to "Z–A"
    Sort.By.LENGTH -> "Shortest" to "Longest"
    Sort.By.DATE -> "Oldest" to "Newest"
    Sort.By.SIZE -> "Smallest" to "Largest"
}
