package com.example.streamplayer

import androidx.media3.common.C
import androidx.media3.common.TrackSelectionParameters

internal fun TrackSelectionParameters.withLanguagePreferences(settings: AppSettings): TrackSelectionParameters =
    withLanguagePreferences(settings.audioLanguage, settings.subtitleLanguage)

internal fun TrackSelectionParameters.withLanguagePreferences(
    audio: String,
    subtitles: String,
    explicitSidecar: Boolean = false,
): TrackSelectionParameters {
    val preferred = subtitles.trim().takeIf { it.isNotEmpty() }
    return buildUpon()
        .setPreferredAudioLanguage(audio.trim().takeIf { it.isNotEmpty() })
        .setPreferredTextLanguage(if (explicitSidecar) null else preferred)
        .setSelectUndeterminedTextLanguage(false)
        .setSelectTextByDefault(false)
        // For a named preference, suppress default/forced fallback to another language.
        // An explicitly saved Automatic choice or attached sidecar keeps the media's flags.
        .setIgnoredTextSelectionFlags(
            if (explicitSidecar || preferred == null) 0 else C.SELECTION_FLAG_DEFAULT or C.SELECTION_FLAG_FORCED,
        ).build()
}
