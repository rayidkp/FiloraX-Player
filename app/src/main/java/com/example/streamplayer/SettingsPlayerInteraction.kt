/* FiloraX integration of Next Player v0.21.0 settings components. SPDX-License-Identifier: GPL-3.0-only */
package com.example.streamplayer

import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dev.anilbeesetti.nextplayer.core.ui.components.ClickablePreferenceItem
import dev.anilbeesetti.nextplayer.core.ui.components.ListSectionTitle
import dev.anilbeesetti.nextplayer.core.ui.components.PreferenceSlider
import dev.anilbeesetti.nextplayer.core.ui.components.PreferenceSwitch
import dev.anilbeesetti.nextplayer.core.ui.designsystem.NextIcons
import dev.anilbeesetti.nextplayer.core.ui.theme.NextPlayerTheme
import kotlin.math.roundToInt

internal fun playerSettingsContent(
    host: View,
    gestures: Boolean,
    select: (SettingsPreference) -> Unit,
    toggle: (SettingsPreference, Boolean) -> Unit,
    save: ((AppSettings) -> AppSettings) -> Unit,
): View = ComposeView(host.context).apply {
    setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
    val colors = filoraXColorScheme(host)
    val store = StreamStore.get(context)
    setContent {
        val state by store.state.collectAsStateWithLifecycle()
        NextPlayerTheme(dynamicColor = false) {
            MaterialTheme(colorScheme = colors) {
                Column(
                    Modifier.fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 12.dp),
                ) {
                    if (gestures) {
                        GestureOptions(state.settings.playerInteraction, save) { title, names, current, done ->
                            MaterialAlertDialogBuilder(context).setTitle(title)
                                .setSingleChoiceItems(names, current) { dialog, index ->
                                    dialog.dismiss()
                                    done(index)
                                }
                                .setNegativeButton(android.R.string.cancel, null)
                                .show()
                        }
                    } else {
                        PlayerSettingsOptions(state.settings, select, toggle, save)
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerSettingsOptions(
    state: AppSettings,
    select: (SettingsPreference) -> Unit,
    toggle: (SettingsPreference, Boolean) -> Unit,
    save: ((AppSettings) -> AppSettings) -> Unit,
) {
    ListSectionTitle(text = "Interface")
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        settingSwitch(SettingsPreference.MATERIAL3_CONTROLS, state, NextIcons.Appearance,
            "Use colored Material 3 controls", toggle, first = true)
        settingSwitch(SettingsPreference.SEEK_BAR_PREVIEW, state, NextIcons.SwipeHorizontal,
            "Show a thumbnail when scrubbing the timeline", toggle)
        settingAction(SettingsPreference.PLAYER_SHORTCUTS, NextIcons.Player, "Choose player shortcuts", select)
        settingAction(SettingsPreference.GESTURES, NextIcons.DoubleTap, "Customize touch gestures", select, last = true)
    }
    ListSectionTitle(text = "Playback")
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        settingAction(SettingsPreference.RESUME, NextIcons.Resume,
            SettingsPreference.RESUME.summary(state), select, first = true)
        var speed by remember(state.defaultPlaybackSpeed) { mutableFloatStateOf(state.defaultPlaybackSpeed) }
        val resetSpeed = { speed = 1f; save { it.copy(defaultPlaybackSpeed = 1f) } }
        PreferenceSlider(
            title = SettingsPreference.DEFAULT_SPEED.label,
            description = String.format(java.util.Locale.getDefault(), "%.2f×", speed),
            icon = NextIcons.Speed,
            value = speed,
            valueRange = 0.25f..2f,
            steps = 34,
            onValueChange = { speed = it },
            onValueChangeFinished = { save { it.copy(defaultPlaybackSpeed = speed) } },
            onReset = resetSpeed,
            trailingContent = { ResetPreference("Reset default playback speed", resetSpeed) },
        )
        settingSwitch(SettingsPreference.AUTOPLAY, state, NextIcons.Playlist,
            "Play the next item automatically", toggle)
        settingSwitch(SettingsPreference.AUTO_PIP, state, NextIcons.Pip,
            "Use the pop-up player when leaving playback", toggle)
        settingSwitch(SettingsPreference.BACKGROUND, state, NextIcons.Headset,
            "Keep audio playing outside the player", toggle)
        settingSwitch(SettingsPreference.REMEMBER_SELECTIONS, state, NextIcons.Selection,
            "Reuse your audio and subtitle selections", toggle)
        settingAction(SettingsPreference.ORIENTATION, NextIcons.Rotation,
            SettingsPreference.ORIENTATION.summary(state), select, last = true)
    }
}

@Composable
private fun settingSwitch(
    preference: SettingsPreference,
    state: AppSettings,
    icon: ImageVector,
    summary: String,
    toggle: (SettingsPreference, Boolean) -> Unit,
    first: Boolean = false,
) {
    val checked = preference.isChecked(state)
    PreferenceSwitch(
        title = preference.label, description = summary, icon = icon,
        isChecked = checked, onClick = { toggle(preference, !checked) }, isFirstItem = first,
    )
}

@Composable
private fun settingAction(
    preference: SettingsPreference,
    icon: ImageVector,
    summary: String,
    select: (SettingsPreference) -> Unit,
    first: Boolean = false,
    last: Boolean = false,
) {
    ClickablePreferenceItem(
        title = preference.label, description = summary, icon = icon, onClick = { select(preference) },
        isFirstItem = first, isLastItem = last,
    )
}

@Composable
private fun GestureOptions(
    gestures: PlayerInteractionSettings,
    save: ((AppSettings) -> AppSettings) -> Unit,
    choose: (String, Array<String>, Int, (Int) -> Unit) -> Unit,
) {
    fun update(change: (PlayerInteractionSettings) -> PlayerInteractionSettings) =
        save { it.copy(playerInteraction = change(it.playerInteraction)) }

    ListSectionTitle(text = "Gestures")
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        PreferenceSwitch(
            title = "Seek swipe", description = "Swipe horizontally to seek forward or backward",
            icon = NextIcons.SwipeHorizontal, isChecked = gestures.horizontalSeek, isFirstItem = true,
            onClick = { update { it.copy(horizontalSeek = !it.horizontalSeek) } },
        )
        PreferenceSwitch(
            title = "Brightness swipe", description = "Swipe vertically on the left to adjust brightness",
            icon = NextIcons.Brightness, isChecked = gestures.brightnessSwipe,
            onClick = { update { it.copy(brightnessSwipe = !it.brightnessSwipe) } },
        )
        PreferenceSwitch(
            title = "Volume swipe", description = "Swipe vertically on the right to adjust volume",
            icon = NextIcons.VolumeUp, isChecked = gestures.volumeSwipe,
            onClick = { update { it.copy(volumeSwipe = !it.volumeSwipe) } },
        )
        PreferenceSwitch(
            title = "Pinch to zoom", description = "Pinch with two fingers to zoom the image",
            icon = NextIcons.Pinch, isChecked = gestures.pinchZoom,
            onClick = { update { it.copy(pinchZoom = !it.pinchZoom) } },
        )
        val tapKeys = listOf("both", "seek", "play", "off")
        val tapLabels = arrayOf("Seek / play-pause", "Seek only", "Play-pause", "Off")
        val selected = tapKeys.indexOf(gestures.doubleTap).coerceAtLeast(0)
        ClickablePreferenceItem(
            title = "Double tap", description = tapLabels[selected], icon = NextIcons.DoubleTap,
            onClick = {
                choose("Double tap", tapLabels, selected) { index ->
                    update { it.copy(doubleTap = tapKeys[index]) }
                }
            },
        )
        var seconds by remember(gestures.seekSeconds) { mutableFloatStateOf(gestures.seekSeconds.toFloat()) }
        val resetSeek = {
            seconds = PlayerInteractionSettings().seekSeconds.toFloat()
            update { it.copy(seekSeconds = seconds.roundToInt()) }
        }
        PreferenceSlider(
            title = "Seek increment", description = "${seconds.roundToInt()} s", icon = NextIcons.Timer,
            value = seconds, valueRange = 1f..60f, steps = 58, isLastItem = true,
            onValueChange = { seconds = it },
            onValueChangeFinished = { update { it.copy(seekSeconds = seconds.roundToInt()) } },
            onReset = resetSeek,
            trailingContent = { ResetPreference("Reset seek increment", resetSeek) },
        )
    }
}


@Composable
private fun ResetPreference(label: String, reset: () -> Unit) {
    IconButton(onClick = reset) {
        Icon(NextIcons.History, contentDescription = label)
    }
}
