package com.example.streamplayer

import androidx.annotation.DrawableRes

// Next Player v0.21.0 inspired grouping, using FiloraX's supported settings and callbacks.
internal data class AudioSubtitleGroup(val heading: String, val rows: List<AudioSubtitleRow>)
internal data class AudioSubtitleRow(val preference: SettingsPreference, @DrawableRes val icon: Int)

internal fun SettingsSection.audioSubtitlePresentation(): List<AudioSubtitleGroup>? = when (this) {
    SettingsSection.LANGUAGES -> listOf(AudioSubtitleGroup("Playback", listOf(
        AudioSubtitleRow(SettingsPreference.AUDIO_LANGUAGE, R.drawable.player_ic_music_note),
        AudioSubtitleRow(SettingsPreference.VOLUME_BOOST, R.drawable.player_ic_audio),
    )))
    SettingsSection.SUBTITLES -> listOf(
        AudioSubtitleGroup("Playback", listOf(
            AudioSubtitleRow(SettingsPreference.SUBTITLE_LANGUAGE, R.drawable.player_ic_captions),
        )),
        AudioSubtitleGroup("Appearance", listOf(
            AudioSubtitleRow(SettingsPreference.CAPTION_SYSTEM, R.drawable.ic_settings_captions),
            AudioSubtitleRow(SettingsPreference.SUBTITLE_SIZE, R.drawable.player_ic_fullscreen),
            AudioSubtitleRow(SettingsPreference.SUBTITLE_COLOR, R.drawable.ic_settings_appearance),
            AudioSubtitleRow(SettingsPreference.SUBTITLE_BACKGROUND, R.drawable.ic_settings_captions),
        )),
    )
    else -> null
}

internal fun SettingsPreference.audioSubtitleSupportingText(settings: AppSettings): String? = when (this) {
    SettingsPreference.AUDIO_LANGUAGE -> summary(settings).takeIf { settings.audioLanguage.isNotBlank() }
        ?: "Choose the default audio track language"
    SettingsPreference.SUBTITLE_LANGUAGE -> summary(settings).takeIf { settings.subtitleLanguage.isNotBlank() }
        ?: "Choose the default subtitle track language"
    SettingsPreference.VOLUME_BOOST -> "Boost playback volume up to 200%"
    SettingsPreference.CAPTION_SYSTEM -> summary(settings).ifEmpty { "Use your device’s caption appearance" }
    SettingsPreference.SUBTITLE_BACKGROUND -> "Show a background behind subtitle text"
    else -> null
}
