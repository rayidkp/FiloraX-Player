package com.example.streamplayer

import android.content.Context
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.Collator
import java.util.Locale

internal fun preferredLanguageLabel(tag: String): String {
    if (tag.isBlank()) return "Automatic"
    val locale = Locale.forLanguageTag(tag.replace('_', '-'))
    val language = locale.getDisplayName(Locale.getDefault()).trim()
    return language.ifBlank { tag }
}

internal fun showTrackLanguageChoice(context: Context, title: String, selected: String, choose: (String) -> Unit) {
    val displayLocale = Locale.getDefault()
    val options = mutableMapOf<String, String>()
    for (locale in Locale.getAvailableLocales()) {
        val code = locale.language
        if (code.isNotBlank() && code != "und") {
            options.putIfAbsent(code, Locale.forLanguageTag(code).getDisplayLanguage(displayLocale))
        }
    }
    val selectedTag = if (selected.isBlank()) "" else Locale.forLanguageTag(selected.replace('_', '-')).let { normalized ->
        if (normalized.country.isEmpty()) {
            // Older backups can contain ISO 639-2 codes such as "mal" and "eng".
            options.keys.firstOrNull { code ->
                normalized.language == code || runCatching { Locale.forLanguageTag(code).getISO3Language() }.getOrNull() == normalized.language
            }
        } else null
    } ?: selected
    if (selectedTag.isNotEmpty() && selectedTag !in options) options[selectedTag] = preferredLanguageLabel(selectedTag)
    val collator = Collator.getInstance(displayLocale)
    val sorted = listOf("" to "Automatic") + options.entries.map { it.key to it.value }
        .sortedWith { a, b -> collator.compare(a.second, b.second) }
    MaterialAlertDialogBuilder(context).setTitle(title)
        .setSingleChoiceItems(sorted.map { it.second }.toTypedArray(), sorted.indexOfFirst { it.first == selectedTag }) { dialog, index ->
            choose(sorted[index].first)
            dialog.dismiss()
        }
        .setNegativeButton("Cancel", null)
        .show()
}
