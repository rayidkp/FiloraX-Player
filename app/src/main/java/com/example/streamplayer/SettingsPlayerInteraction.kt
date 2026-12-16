package com.example.streamplayer

import android.content.Context
import android.text.InputType
import android.widget.EditText
import com.google.android.material.dialog.MaterialAlertDialogBuilder

internal fun showPlayerGestures(
    context: Context,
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
    heading("Swipes and zoom")
    toggle("Volume swipe", state.volumeSwipe) { s, on -> s.copy(volumeSwipe = on) }
    toggle("Brightness swipe", state.brightnessSwipe) { s, on -> s.copy(brightnessSwipe = on) }
    toggle("Seek swipe", state.horizontalSeek) { s, on -> s.copy(horizontalSeek = on) }
    toggle("Pinch to zoom", state.pinchZoom) { s, on -> s.copy(pinchZoom = on) }
    heading("Taps")
    val tapKeys = listOf("both", "seek", "play", "off")
    choice("Double tap", arrayOf("Seek / play-pause", "Seek only", "Play-pause", "Off"), tapKeys.indexOf(state.doubleTap)) { s, i ->
        s.copy(doubleTap = tapKeys[i])
    }
    number("Seek increment", state.seekSeconds, 1, 60, " s") { s, v -> s.copy(seekSeconds = v) }

    MaterialAlertDialogBuilder(context).setTitle("Gestures")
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
