package com.example.streamplayer

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.view.isVisible
import com.google.android.material.R as MaterialR
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.shape.MaterialShapeDrawable
import com.google.android.material.shape.ShapeAppearanceModel
import kotlin.math.roundToInt

internal enum class SettingsSection(
    val label: String,
    val summary: String,
    @DrawableRes val icon: Int,
    val preferences: List<SettingsPreference>,
) {
    APPEARANCE("Appearance", "Theme, color palette", R.drawable.ic_settings_appearance, listOf(SettingsPreference.THEME, SettingsPreference.PALETTE)),
    PLAYBACK("Player", "Controls, playback, orientation", R.drawable.ic_settings_playback,
        listOf(SettingsPreference.MATERIAL3_CONTROLS, SettingsPreference.SEEK_BAR_PREVIEW, SettingsPreference.GESTURES, SettingsPreference.PLAYER_SHORTCUTS, SettingsPreference.RESUME,
            SettingsPreference.DEFAULT_SPEED, SettingsPreference.AUTOPLAY, SettingsPreference.AUTO_PIP,
            SettingsPreference.BACKGROUND, SettingsPreference.REMEMBER_SELECTIONS,
            SettingsPreference.ORIENTATION)),
    LANGUAGES("Audio", "Language, volume boost", R.drawable.player_ic_music_note,
        listOf(SettingsPreference.AUDIO_LANGUAGE, SettingsPreference.VOLUME_BOOST)),
    SUBTITLES("Subtitles", "Language, caption style", R.drawable.ic_settings_captions,
        listOf(SettingsPreference.SUBTITLE_LANGUAGE, SettingsPreference.CAPTION_SYSTEM,
            SettingsPreference.SUBTITLE_SIZE, SettingsPreference.SUBTITLE_COLOR, SettingsPreference.SUBTITLE_BACKGROUND)),
    LIBRARY("Media library", "Folders, thumbnails, playback markers", R.drawable.ic_settings_media_library,
        listOf(SettingsPreference.LAST_PLAYED, SettingsPreference.EXCLUDED_FOLDERS,
            SettingsPreference.WATCH_HISTORY, SettingsPreference.NETWORK_HISTORY, SettingsPreference.THUMBNAILS)),
    DATA("General", "History, backups, reset", R.drawable.ic_settings_privacy,
        listOf(SettingsPreference.HISTORY, SettingsPreference.EXPORT, SettingsPreference.IMPORT, SettingsPreference.CLEAR_THUMBNAILS, SettingsPreference.RESET_SETTINGS)),
    ABOUT("About", "Version, libraries, updates", R.drawable.ic_settings_about, emptyList())
}

internal enum class SettingsPreference(val label: String, val toggle: Boolean = false) {
    THEME("Theme"),
    PALETTE("Color palette"),
    MATERIAL3_CONTROLS("Material 3 player controls", true),
    PLAYER_SHORTCUTS("Player controls"),
    SEEK_BAR_PREVIEW("Seek-bar preview", true),
    GESTURES("Gestures"),
    AUTOPLAY("Autoplay next", true),
    RESUME("Resume playback"),
    DEFAULT_SPEED("Default playback speed"),
    AUTO_PIP("Automatic picture-in-picture", true),
    REMEMBER_SELECTIONS("Remember track selections", true),
    ORIENTATION("Default orientation"),
    VOLUME_BOOST("Volume boost", true),
    LAST_PLAYED("Show last-played marker", true),
    WATCH_HISTORY("Watch history"),
    NETWORK_HISTORY("Include network media", true),
    EXCLUDED_FOLDERS("Excluded folders"),
    THUMBNAILS("Generate thumbnails", true),
    BACKGROUND("Background play", true),
    SUBTITLE_LANGUAGE("Preferred subtitle language"),
    CAPTION_SYSTEM("System caption style", true),
    SUBTITLE_SIZE("Subtitle text size"),
    SUBTITLE_COLOR("Subtitle color"),
    SUBTITLE_BACKGROUND("Subtitle background", true),
    AUDIO_LANGUAGE("Preferred audio language"),
    HISTORY("Clear history"),
    EXPORT("Export backup"),
    IMPORT("Import backup"),
    CLEAR_THUMBNAILS("Clear thumbnail cache"),
    RESET_SETTINGS("Reset settings");

    fun summary(value: AppSettings): String = when (this) {
        MATERIAL3_CONTROLS -> if (value.playerInteraction.material3Controls) "Themed buttons" else "Classic controls"
        THEME -> value.theme.replaceFirstChar { it.uppercase() }
        PALETTE -> playerPaletteLabels[value.palette] ?: "Classic"
        RESUME -> when (value.resumeMode) { "always" -> "Always"; "never" -> "Never"; else -> "Ask" }
        DEFAULT_SPEED -> "${value.defaultPlaybackSpeed}×"
        ORIENTATION -> when (value.playerOrientation) { "portrait" -> "Portrait"; "landscape" -> "Landscape"; "device" -> "Follow device"; else -> "Follow video" }
        EXCLUDED_FOLDERS -> if (value.localExcludedFolders.isEmpty()) "None" else value.localExcludedFolders.size.toString()
        WATCH_HISTORY -> if (value.localWatchHistory) "On" else "Off"
        SUBTITLE_LANGUAGE -> preferredLanguageLabel(value.subtitleLanguage)
        AUDIO_LANGUAGE -> preferredLanguageLabel(value.audioLanguage)
        CAPTION_SYSTEM -> if (value.subtitlePreferences.useSystemStyle) "Overrides size, color and background" else ""
        SUBTITLE_SIZE -> "${value.subtitlePreferences.sizeSp} sp"
        SUBTITLE_COLOR -> SubtitlePreferences.colors.getValue(SubtitlePreferences.validColor(value.subtitlePreferences.color))
        else -> ""
    }

    fun isChecked(value: AppSettings): Boolean = when (this) {
        MATERIAL3_CONTROLS -> value.playerInteraction.material3Controls
        AUTOPLAY -> value.autoplayNext
        AUTO_PIP -> value.autoPip
        SEEK_BAR_PREVIEW -> value.playerInteraction.seekBarPreview
        REMEMBER_SELECTIONS -> value.rememberTracks
        VOLUME_BOOST -> value.volumeBoostEnabled
        CAPTION_SYSTEM -> value.subtitlePreferences.useSystemStyle
        SUBTITLE_BACKGROUND -> value.subtitlePreferences.background
        LAST_PLAYED -> value.localLastPlayed
        NETWORK_HISTORY -> value.networkWatchHistory
        THUMBNAILS -> value.localGenerateThumbnails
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

    fun player(content: View) {
        clean()
        root.addView(content, LinearLayout.LayoutParams(-1, -2))
    }

    fun about() {
        clean()
        SettingsAbout.show(root)
    }

    fun section(section: SettingsSection, select: (SettingsPreference) -> Unit,
                switch: (SettingsPreference, Boolean) -> Unit) {
        clean()
        val groups = section.audioSubtitlePresentation()
        if (groups != null) {
            groups.forEach { group ->
                val header = text(group.heading, 14f, accent, true).apply {
                    setPaddingRelative(dp(14), dp(14), dp(14), dp(8))
                    androidx.core.view.ViewCompat.setAccessibilityHeading(this, true)
                }
                root.addView(header, LinearLayout.LayoutParams(-1, -2))
                group.rows.forEachIndexed { index, item ->
                    val row = preferenceRow(item.preference, item.icon, select, switch)
                    val outer = dp(18).toFloat()
                    val inner = dp(5).toFloat()
                    val top = if (index == 0) outer else inner
                    val bottom = if (index == group.rows.lastIndex) outer else inner
                    val segment = ShapeAppearanceModel.builder()
                        .setTopLeftCornerSize(top).setTopRightCornerSize(top)
                        .setBottomLeftCornerSize(bottom).setBottomRightCornerSize(bottom).build()
                    val face = MaterialShapeDrawable(segment).apply {
                        fillColor = ColorStateList.valueOf(MaterialColors.getColor(root, MaterialR.attr.colorSurfaceContainerHigh))
                    }
                    val mask = MaterialShapeDrawable(segment).apply {
                        fillColor = ColorStateList.valueOf(android.graphics.Color.WHITE)
                    }
                    row.background = android.graphics.drawable.RippleDrawable(
                        ColorStateList.valueOf(MaterialColors.layer(surface, accent, .18f)), face, mask,
                    )
                    root.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                        if (index != group.rows.lastIndex) bottomMargin = dp(3)
                    })
                }
            }
            return
        }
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
            val row = preferenceRow(preference, null, select, switch)
            container.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        card.addView(container)
        insert(card)
    }

    private fun preferenceRow(
        preference: SettingsPreference,
        @DrawableRes leadingIcon: Int?,
        select: (SettingsPreference) -> Unit,
        switch: (SettingsPreference, Boolean) -> Unit,
    ): LinearLayout {
        val row = row().apply {
            val drawable = android.util.TypedValue()
            if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, drawable, true)) {
                setBackgroundResource(drawable.resourceId)
            }
        }
        if (leadingIcon != null) {
            row.addView(icon(leadingIcon, muted, 22).apply {
                (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(14)
            })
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
        return row
    }

    fun update(settings: AppSettings, switch: (SettingsPreference, Boolean) -> Unit) {
        appearanceSummary?.let {
            it.text = "${SettingsPreference.THEME.summary(settings)} · ${SettingsPreference.PALETTE.summary(settings)}"
            appearanceCard?.contentDescription = "Appearance, ${it.text}"
        }
        for ((preference, row) in rows) {
            val overridable = preference == SettingsPreference.SUBTITLE_SIZE || preference == SettingsPreference.SUBTITLE_COLOR ||
                preference == SettingsPreference.SUBTITLE_BACKGROUND
            val enabled = !overridable || !settings.subtitlePreferences.useSystemStyle
            (row.subtitle.parent?.parent as? View)?.apply {
                isEnabled = enabled
                alpha = if (enabled) 1f else .5f
            }
            row.control?.isEnabled = enabled
            val value = preference.audioSubtitleSupportingText(settings) ?: preference.summary(settings)
            row.subtitle.text = value
            row.subtitle.isVisible = value.isNotEmpty()
            if (row.control != null) {
                val help = preference.audioSubtitleSupportingText(settings)
                if (!help.isNullOrEmpty()) row.control.contentDescription = "${preference.label}, $help"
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
