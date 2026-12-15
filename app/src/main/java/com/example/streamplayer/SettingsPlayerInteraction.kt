package com.example.streamplayer

import android.content.Context
import android.text.InputType
import android.widget.EditText
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlin.math.roundToInt

internal fun showPlayerInteraction(
    context: Context,
    gestures: Boolean,
    current: AppSettings,
    save: ((AppSettings) -> AppSettings) -> Unit,
) {
    val state = current.playerInteraction
    fun change(edit: (PlayerInteractionSettings) -> PlayerInteractionSettings) =
        save { it.copy(playerInteraction = edit(it.playerInteraction)) }

    val page = SettingsDetailRows(context)
    fun heading(label: String) = page.group(label)
    fun toggle(label: String, enabled: Boolean, set: (PlayerInteractionSettings, Boolean) -> PlayerInteractionSettings) {
        page.toggle(label, enabled) { value -> change { set(it, value) } }
    }
    fun choice(label: String, labels: Array<String>, selected: Int, set: (PlayerInteractionSettings, Int) -> PlayerInteractionSettings) {
        page.action(label, labels.getOrElse(selected) { labels.first() }) { summary ->
            MaterialAlertDialogBuilder(context).setTitle(label)
                .setSingleChoiceItems(labels, labels.indexOf(summary.text.toString())) { dialog, index ->
                    change { set(it, index) }
                    summary.text = labels[index]
                    dialog.dismiss()
                }
                .setNegativeButton(android.R.string.cancel, null).show()
        }
    }
    fun number(label: String, initial: Int, min: Int, max: Int, suffix: String,
               set: (PlayerInteractionSettings, Int) -> PlayerInteractionSettings) {
        var selected = initial
        page.action(label, "$initial$suffix") { summary ->
            editPlayerNumber(context, label, selected, min, max) { value ->
                selected = value
                summary.text = "$value$suffix"
                change { set(it, value) }
            }
        }
    }
    fun sensitivity(label: String, value: Float, set: (PlayerInteractionSettings, Float) -> PlayerInteractionSettings) =
        number(label, (value * 100).roundToInt(), 10, 100, "%") { settings, selected ->
            set(settings, selected / 100f)
        }

    if (gestures) {
        heading("Swipes and zoom")
        toggle("Volume swipe", state.volumeSwipe) { s, on -> s.copy(volumeSwipe = on) }
        toggle("Brightness swipe", state.brightnessSwipe) { s, on -> s.copy(brightnessSwipe = on) }
        toggle("Seek swipe", state.horizontalSeek) { s, on -> s.copy(horizontalSeek = on) }
        toggle("Pinch to zoom", state.pinchZoom) { s, on -> s.copy(pinchZoom = on) }
        toggle("Two-finger pan", state.pan) { s, on -> s.copy(pan = on) }
        heading("Tap and hold")
        val tapKeys = listOf("both", "seek", "play", "off")
        choice("Double tap", arrayOf("Seek / play-pause", "Seek only", "Play-pause", "Off"), tapKeys.indexOf(state.doubleTap)) { s, i ->
            s.copy(doubleTap = tapKeys[i])
        }
        number("Seek increment", state.seekSeconds, 1, 60, " s") { s, v -> s.copy(seekSeconds = v) }
        toggle("Hold for faster playback", state.holdSpeed) { s, on -> s.copy(holdSpeed = on) }
        val rates = listOf(1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f, 4f)
        choice("Hold speed", rates.map { "${it}×" }.toTypedArray(), rates.indexOf(state.holdRate)) { s, i ->
            s.copy(holdRate = rates[i])
        }
        heading("Sensitivity")
        sensitivity("Seek sensitivity", state.seekSensitivity) { s, v -> s.copy(seekSensitivity = v) }
        sensitivity("Volume sensitivity", state.volumeSensitivity) { s, v -> s.copy(volumeSensitivity = v) }
        sensitivity("Brightness sensitivity", state.brightnessSensitivity) { s, v -> s.copy(brightnessSensitivity = v) }
    } else {
        heading("On-screen controls")
        val positions = listOf("left", "center", "right")
        choice("Control alignment", arrayOf("Left", "Centered", "Right"), positions.indexOf(state.alignment)) { s, i ->
            s.copy(alignment = positions[i])
        }
        toggle("Hide button backgrounds", state.hideButtonBackgrounds) { s, on -> s.copy(hideButtonBackgrounds = on) }
        toggle("Show remaining time", state.remainingTime) { s, on -> s.copy(remainingTime = on) }
        toggle("Seek-bar preview", state.seekBarPreview) { s, on -> s.copy(seekBarPreview = on) }
        heading("Playback defaults")
        choice("Default fit", PlayerActivity.ASPECTS, state.defaultAspect) { s, i -> s.copy(defaultAspect = i) }
        choice("Default repeat", arrayOf("Off", "One", "All"), state.defaultRepeat) { s, i -> s.copy(defaultRepeat = i) }
        toggle("Tunneled playback", state.tunneledPlayback) { s, on -> s.copy(tunneledPlayback = on) }
    }

    MaterialAlertDialogBuilder(context).setTitle(if (gestures) "Gestures" else "Player interface")
        .setView(page.scroll).setPositiveButton("Done", null).show()
}

internal fun editPlayerNumber(context: Context, title: String, value: Int, min: Int, max: Int, save: (Int) -> Unit) {
    val input = EditText(context).apply {
        inputType = InputType.TYPE_CLASS_NUMBER
        setText(value.toString())
        setSelection(text.length)
        hint = "$min–$max"
        setSingleLine()
    }
    val dialog = MaterialAlertDialogBuilder(context).setTitle(title)
        .setView(input).setPositiveButton("Save", null)
        .setNegativeButton(android.R.string.cancel, null).create()
    dialog.setOnShowListener {
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val result = input.text.toString().toIntOrNull()
            if (result == null || result !in min..max) input.error = "Enter $min–$max"
            else { dialog.dismiss(); save(result) }
        }
    }
    dialog.show()
}
