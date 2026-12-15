package com.example.streamplayer

import androidx.media3.common.TrackSelectionParameters

internal fun TrackSelectionParameters.withLanguagePreferences(settings: AppSettings): TrackSelectionParameters =
    withLanguagePreferences(settings.audioLanguage, settings.subtitleLanguage)

internal fun TrackSelectionParameters.withLanguagePreferences(audio: String, subtitles: String): TrackSelectionParameters =
    buildUpon().setPreferredAudioLanguage(audio.trim().takeIf { it.isNotEmpty() })
        .setPreferredTextLanguage(subtitles.trim().takeIf { it.isNotEmpty() }).build()
