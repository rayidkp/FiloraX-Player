package com.example.streamplayer

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import com.google.android.material.R as MaterialR
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.materialswitch.MaterialSwitch
import kotlin.math.roundToInt

internal enum class SettingsSection(
    val label: String,
    val summary: String,
    @DrawableRes val icon: Int,
    val preferences: List<SettingsPreference>,
) {
    APPEARANCE("Appearance", "Theme, color palette", R.drawable.ic_settings_appearance, listOf(SettingsPreference.THEME, SettingsPreference.PALETTE, SettingsPreference.HIGH_CONTRAST)),
    PLAYBACK("Player", "Controls, playback, orientation", R.drawable.ic_settings_playback,
        listOf(SettingsPreference.PLAYER_INTERFACE, SettingsPreference.GESTURES, SettingsPreference.PLAYER_SHORTCUTS, SettingsPreference.MATERIAL_CONTROLS, SettingsPreference.CONTROLLER_TIMEOUT, SettingsPreference.RESUME,
            SettingsPreference.DEFAULT_SPEED, SettingsPreference.AUTOPLAY, SettingsPreference.AUTO_PIP,
            SettingsPreference.BACKGROUND, SettingsPreference.REMEMBER_BRIGHTNESS, SettingsPreference.REMEMBER_SELECTIONS,
            SettingsPreference.ORIENTATION, SettingsPreference.DECODER)),
    NETWORK("Network", "User agent, buffer, timeout", R.drawable.ic_settings_network,
        listOf(SettingsPreference.USER_AGENT, SettingsPreference.CUSTOM_AGENT, SettingsPreference.BUFFER, SettingsPreference.TIMEOUT)),
    LANGUAGES("Audio", "Language, audio focus, volume", R.drawable.player_ic_music_note,
        listOf(SettingsPreference.AUDIO_LANGUAGE, SettingsPreference.AUDIO_FOCUS, SettingsPreference.PAUSE_DISCONNECT,
            SettingsPreference.HEADSET_PANEL, SettingsPreference.VOLUME_BOOST)),
    SUBTITLES("Subtitles", "Language, encoding, appearance", R.drawable.ic_settings_captions,
        listOf(SettingsPreference.SUBTITLE_LANGUAGE, SettingsPreference.SUBTITLE_ENCODING, SettingsPreference.CAPTION_SYSTEM,
            SettingsPreference.SUBTITLE_FONT, SettingsPreference.SUBTITLE_BOLD, SettingsPreference.SUBTITLE_SIZE,
            SettingsPreference.SUBTITLE_BACKGROUND, SettingsPreference.SUBTITLE_EMBEDDED, SettingsPreference.SUBTITLE_POSITION,
            SettingsPreference.SUBTITLE_POSITION_RESET)),
    LIBRARY("Media library", "Folders, thumbnails, playback markers", R.drawable.ic_settings_media_library,
        listOf(SettingsPreference.LAST_PLAYED, SettingsPreference.NEW_MEDIA, SettingsPreference.EXCLUDED_FOLDERS,
            SettingsPreference.WATCH_HISTORY, SettingsPreference.NETWORK_HISTORY, SettingsPreference.THUMBNAILS)),
    DATA("General", "History, backups, reset", R.drawable.ic_settings_privacy,
        listOf(SettingsPreference.HISTORY, SettingsPreference.EXPORT, SettingsPreference.IMPORT, SettingsPreference.CLEAR_THUMBNAILS, SettingsPreference.RESET_SETTINGS))
}

internal enum class SettingsPreference(val label: String, val toggle: Boolean = false) {
    THEME("Theme"),
    PALETTE("Color palette"),
    HIGH_CONTRAST("High-contrast dark theme", true),
    PLAYER_SHORTCUTS("Player controls"),
    PLAYER_INTERFACE("Player interface"),
    GESTURES("Gestures"),
    MATERIAL_CONTROLS("Material You controls", true),
    USER_AGENT("Default user agent"),
    CUSTOM_AGENT("Custom user agent"),
    BUFFER("Buffer size"),
    TIMEOUT("Network timeout"),
    DECODER("Decoder"),
    AUTOPLAY("Autoplay next", true),
    CONTROLLER_TIMEOUT("Controller timeout"),
    RESUME("Resume playback"),
    DEFAULT_SPEED("Default playback speed"),
    AUTO_PIP("Automatic picture-in-picture", true),
    REMEMBER_BRIGHTNESS("Remember brightness", true),
    REMEMBER_SELECTIONS("Remember track selections", true),
    ORIENTATION("Default orientation"),
    AUDIO_FOCUS("Require audio focus", true),
    PAUSE_DISCONNECT("Pause on audio disconnect", true),
    HEADSET_PANEL("System volume panel with headset", true),
    VOLUME_BOOST("Enable volume boost", true),
    LAST_PLAYED("Show last-played marker", true),
    NEW_MEDIA("Mark newly added media"),
    WATCH_HISTORY("Watch history"),
    NETWORK_HISTORY("Include network media", true),
    EXCLUDED_FOLDERS("Excluded folders"),
    THUMBNAILS("Generate thumbnails"),
    THUMBNAIL_POSITION("Thumbnail position"),
    BACKGROUND("Background play", true),
    SUBTITLE_LANGUAGE("Preferred subtitle language"),
    SUBTITLE_ENCODING("Subtitle text encoding"),
    CAPTION_SYSTEM("Use Android caption style", true),
    SUBTITLE_FONT("Subtitle font"),
    SUBTITLE_BOLD("Bold subtitle text", true),
    SUBTITLE_SIZE("Subtitle size"),
    SUBTITLE_BACKGROUND("Subtitle background", true),
    SUBTITLE_EMBEDDED("Apply embedded styles", true),
    SUBTITLE_POSITION("Subtitle position"),
    SUBTITLE_POSITION_RESET("Reset subtitle position"),
    AUDIO_LANGUAGE("Preferred audio language"),
    HISTORY("Clear history"),
    EXPORT("Export backup"),
    IMPORT("Import backup"),
    CLEAR_THUMBNAILS("Clear thumbnail cache"),
    RESET_SETTINGS("Reset settings");

    fun summary(value: AppSettings): String = when (this) {
        THEME -> value.theme.replaceFirstChar { it.uppercase() }
        PALETTE -> playerPaletteLabels[value.palette] ?: "Classic"
        USER_AGENT -> value.defaultUserAgent
        CUSTOM_AGENT -> value.customUserAgent.ifBlank { "Not set" }
        BUFFER -> "${value.bufferMs / 1000} s"
        TIMEOUT -> "${value.timeoutMs / 1000} s"
        CONTROLLER_TIMEOUT -> if (value.controllerTimeoutSeconds == 0) "Off" else "${value.controllerTimeoutSeconds} s"
        RESUME -> when (value.resumeMode) { "always" -> "Always"; "never" -> "Never"; else -> "Ask" }
        DEFAULT_SPEED -> "${value.defaultPlaybackSpeed}×"
        ORIENTATION -> when (value.playerOrientation) { "portrait" -> "Portrait"; "landscape" -> "Landscape"; "device" -> "Follow device"; else -> "Follow video" }
        EXCLUDED_FOLDERS -> if (value.localExcludedFolders.isEmpty()) "None" else value.localExcludedFolders.size.toString()
        NEW_MEDIA -> when (value.localNewMediaDays) { 0 -> "Off"; 1 -> "1 day"; else -> "${value.localNewMediaDays} days" }
        WATCH_HISTORY -> if (value.localWatchHistory) "On" else "Off"
        THUMBNAILS -> if (!value.localGenerateThumbnails) "Off" else when (value.localThumbnailMode) { "position" -> "${value.localThumbnailPositionPercent}% into video"; "hybrid" -> "Smart · ${value.localThumbnailPositionPercent}% fallback"; else -> "First frame" }
        THUMBNAIL_POSITION -> "${value.localThumbnailPositionPercent}%"
        DECODER -> value.decoder.replaceFirstChar { it.uppercase() }
        SUBTITLE_LANGUAGE -> preferredLanguageLabel(value.subtitleLanguage)
        AUDIO_LANGUAGE -> preferredLanguageLabel(value.audioLanguage)
        SUBTITLE_ENCODING -> SubtitlePreferences.encodings[value.subtitlePreferences.encoding].orEmpty()
        SUBTITLE_FONT -> SubtitlePreferences.fonts[value.subtitlePreferences.font].orEmpty()
        SUBTITLE_SIZE -> "${value.subtitlePreferences.sizeSp} sp"
        SUBTITLE_POSITION -> value.subtitlePreferences.verticalPercent.let { if (it == 0) "Default" else "$it% higher" }
        else -> ""
    }

    fun isChecked(value: AppSettings): Boolean = when (this) {
        HIGH_CONTRAST -> value.highContrastDark
        AUTOPLAY -> value.autoplayNext
        AUTO_PIP -> value.autoPip
        MATERIAL_CONTROLS -> value.materialYouControls
        REMEMBER_BRIGHTNESS -> value.rememberBrightness
        REMEMBER_SELECTIONS -> value.rememberTracks
        AUDIO_FOCUS -> value.requireAudioFocus
        PAUSE_DISCONNECT -> value.pauseOnDisconnect
        HEADSET_PANEL -> value.systemVolumePanelOnHeadset
        VOLUME_BOOST -> value.volumeBoostEnabled
        CAPTION_SYSTEM -> value.subtitlePreferences.useSystemStyle
        SUBTITLE_BOLD -> value.subtitlePreferences.bold
        SUBTITLE_BACKGROUND -> value.subtitlePreferences.background
        SUBTITLE_EMBEDDED -> value.subtitlePreferences.embeddedStyles
        LAST_PLAYED -> value.localLastPlayed
        NETWORK_HISTORY -> value.networkWatchHistory
        BACKGROUND -> value.backgroundPlay
        else -> false
    }
}

internal class SettingsCards(private val root: LinearLayout) {
    private val context = root.context
    private val surface = MaterialColors.getColor(root, MaterialR.attr.colorSurface)
    private val onSurface = MaterialColors.getColor(root, MaterialR.attr.colorOnSurface)
    private val muted = MaterialColors.getColor(root, MaterialR.attr.colorOnSurfaceVariant)
    private val accent = MaterialColors.getColor(root, androidx.appcompat.R.attr.colorPrimary)
    private val rows = mutableMapOf<SettingsPreference, Row>()
    private var appearanceSummary: TextView? = null
    private var appearanceCard: MaterialCardView? = null

    fun landing(choose: (SettingsSection) -> Unit) {
        clean()
        SettingsSection.entries.forEach { section ->
            val card = card()
            val row = row()
            row.addView(badge(section.icon))
            val title = labels(row, section.label, section.summary)
            row.addView(icon(R.drawable.ic_settings_chevron, muted, 20))
            card.addView(row)
            card.setOnClickListener { choose(section) }
            card.isFocusable = true
            card.contentDescription = "${section.label}, ${section.summary}"
            title.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            if (section == SettingsSection.APPEARANCE) {
                appearanceSummary = title.getChildAt(1) as TextView
                appearanceCard = card
            }
            insert(card)
        }
    }

    fun section(section: SettingsSection, back: () -> Unit, select: (SettingsPreference) -> Unit,
                switch: (SettingsPreference, Boolean) -> Unit) {
        clean()
        val heading = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            val button = ImageButton(context).apply {
                setImageResource(R.drawable.ic_settings_back)
                imageTintList = ColorStateList.valueOf(onSurface)
                contentDescription = "Back to settings"
                val drawable = android.util.TypedValue()
                if (context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, drawable, true)) {
                    setBackgroundResource(drawable.resourceId)
                }
                setOnClickListener { back() }
                scaleType = ImageView.ScaleType.CENTER
            }
            addView(button, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(text(section.label, 20f, onSurface, true).apply {
                ViewCompat.setAccessibilityHeading(this, true)
            })
        }
        root.addView(heading, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        })

        val card = card()
        val container = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        section.preferences.forEachIndexed { index, preference ->
            if (index > 0) {
                container.addView(View(context).apply {
                    setBackgroundColor(MaterialColors.layer(surface, onSurface, 0.11f))
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                    marginStart = dp(16)
                    marginEnd = dp(16)
                })
            }
            val row = row().apply {
                val drawable = android.util.TypedValue()
                if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, drawable, true)) {
                    setBackgroundResource(drawable.resourceId)
                }
            }
            val labels = labels(row, preference.label, "")
            val subtitle = labels.getChildAt(1) as TextView
            if (preference.toggle) {
                val control = MaterialSwitch(context).apply {
                    contentDescription = preference.label
                    minHeight = dp(48)
                    setOnCheckedChangeListener { _, state -> switch(preference, state) }
                }
                row.addView(control)
                row.setOnClickListener { if (control.isEnabled) control.toggle() }
                row.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                labels.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                rows[preference] = Row(subtitle, control)
            } else {
                row.addView(icon(R.drawable.ic_settings_chevron, muted, 20))
                row.setOnClickListener { select(preference) }
                row.isFocusable = true
                rows[preference] = Row(subtitle, null)
            }
            container.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        card.addView(container)
        insert(card)
    }

    fun update(settings: AppSettings, switch: (SettingsPreference, Boolean) -> Unit) {
        appearanceSummary?.let {
            it.text = "${SettingsPreference.THEME.summary(settings)} · ${SettingsPreference.PALETTE.summary(settings)}"
            appearanceCard?.contentDescription = "Appearance, ${it.text}"
        }
        for ((preference, row) in rows) {
            val overridable = preference == SettingsPreference.SUBTITLE_SIZE || preference == SettingsPreference.SUBTITLE_FONT ||
                preference == SettingsPreference.SUBTITLE_BOLD || preference == SettingsPreference.SUBTITLE_BACKGROUND
            val enabled = !overridable || !settings.subtitlePreferences.useSystemStyle
            (row.subtitle.parent?.parent as? View)?.apply {
                isEnabled = enabled
                alpha = if (enabled) 1f else .5f
            }
            row.control?.isEnabled = enabled
            val value = preference.summary(settings)
            row.subtitle.text = value
            row.subtitle.isVisible = value.isNotEmpty()
            if (row.control != null) {
                row.control.setOnCheckedChangeListener(null)
                row.control.isChecked = preference.isChecked(settings)
                row.control.isEnabled = enabled && (preference != SettingsPreference.NETWORK_HISTORY || settings.localWatchHistory)
                row.control.setOnCheckedChangeListener { _, state -> switch(preference, state) }
            }
        }
    }

    private fun clean() {
        root.removeAllViews()
        rows.clear()
        appearanceSummary = null
        appearanceCard = null
    }

    private fun card() = MaterialCardView(context).apply {
        radius = dp(20).toFloat()
        cardElevation = 0f
        strokeWidth = dp(1)
        setCardBackgroundColor(MaterialColors.layer(surface, onSurface, 0.045f))
        setStrokeColor(MaterialColors.layer(surface, onSurface, 0.09f))
        rippleColor = ColorStateList.valueOf(MaterialColors.layer(surface, accent, 0.11f))
    }

    private fun insert(card: View) {
        root.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { bottomMargin = dp(9) })
    }

    private fun row() = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(64)
        setPaddingRelative(dp(14), dp(9), dp(14), dp(9))
    }

    private fun labels(row: LinearLayout, label: String, description: String): LinearLayout {
        val texts = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(label, 16f, onSurface, true))
            addView(text(description, 13f, muted, false).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                isVisible = description.isNotBlank()
            })
        }
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(6)
        })
        return texts
    }

    private fun badge(@DrawableRes drawable: Int) = FrameLayout(context).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(MaterialColors.layer(surface, accent, 0.14f))
        }
        layoutParams = LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(12) }
        addView(icon(drawable, accent, 22), FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    private fun icon(@DrawableRes drawable: Int, tint: Int, size: Int) = ImageView(context).apply {
        setImageResource(drawable)
        imageTintList = ColorStateList.valueOf(tint)
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun text(value: String, size: Float, color: Int, emphasized: Boolean) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (emphasized) typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
    }

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).roundToInt()

    private data class Row(val subtitle: TextView, val control: MaterialSwitch?)
}
