package com.example.streamplayer

import android.content.Intent
import android.net.Uri
import android.text.InputType
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Explicitly requested searches send only the typed title, selected language, and chosen title/episode IDs. */
internal class OnlineSubtitleDialog(
    private val host: PlayerActivity,
    private val stillActive: () -> Boolean,
    private val attach: (Uri) -> Unit,
) {
    private val keys = SubDlKeyStore(host)
    private val languages = linkedMapOf(
        "All languages" to null, "Malayalam" to "ml", "English" to "en",
        "Hindi" to "hi", "Tamil" to "ta", "Telugu" to "te", "Kannada" to "kn",
        "Arabic" to "ar", "Spanish" to "es", "French" to "fr",
    )
    private var lastQuery = ""
    private var preferredIndex = 0

    fun show() {
        if (!stillActive()) return
        val key = keys.read()
        if (key == null) {
            keyDialog()
            return
        }
        val form = form()
        val title = field("Movie, show, or IMDb ID", lastQuery)
        val language = Spinner(host).apply {
            adapter = ArrayAdapter(host, android.R.layout.simple_spinner_dropdown_item, languages.keys.toList())
            setSelection(preferredIndex)
            contentDescription = "Subtitle language"
        }
        form.addView(title)
        form.addView(language)
        val dialog = MaterialAlertDialogBuilder(host).setTitle("Search online subtitles")
            .setMessage("Searches are sent to SubDL.")
            .setView(form)
            .setNeutralButton("API key") { _, _ -> keyDialog() }
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton("Search", null).create()
        dialog.setOnShowListener {
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val value = title.text.toString().trim()
                if (!SubDlClient.validQuery(value)) {
                    title.error = "Enter a title or IMDb ID, not a link or path."
                    return@setOnClickListener
                }
                lastQuery = value
                preferredIndex = language.selectedItemPosition.coerceAtLeast(0)
                val code = languages.values.elementAt(preferredIndex)
                dialog.dismiss()
                val client = SubDlClient(key)
                working("Searching SubDL…", { client.titles(value) }) { results ->
                    if (results.isEmpty()) notice("No matching titles.") { show() }
                    else MaterialAlertDialogBuilder(host).setTitle("Choose title")
                        .setItems(results.map { row ->
                            listOfNotNull(row.name, row.year.takeIf { it > 0 }?.toString(), if (row.tv) "TV" else "Movie")
                                .joinToString(" · ")
                        }.toTypedArray()) { _, position ->
                            val selected = results[position]
                            if (selected.tv) episodeDialog(client, selected, code)
                            else listSubtitles(client, selected, code)
                        }
                        .setNegativeButton("Back") { _, _ -> show() }.show()
                }
            }
        }
        dialog.show()
    }

    private fun keyDialog() {
        if (!stillActive()) return
        val form = form()
        val key = field("SubDL API key").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            if (android.os.Build.VERSION.SDK_INT >= 26) importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        }
        form.addView(key)
        val existing = keys.read() != null
        val dialog = MaterialAlertDialogBuilder(host).setTitle("SubDL API key")
            .setMessage("Create a free key in your SubDL account. FiloraX stores it only on this device.")
            .setView(form)
            .setNegativeButton(if (existing) "Remove key" else "Cancel") { _, _ -> if (existing) keys.clear() }
            .setNeutralButton("SubDL account") { _, _ ->
                runCatching { host.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://subdl.com/panel"))) }
            }.setPositiveButton("Save", null).create()
        dialog.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        dialog.setOnShowListener {
            dialog.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val value = key.text.toString().trim()
                if (!SubDlKeyStore.valid(value)) { key.error = "Enter your own SubDL API key."; return@setOnClickListener }
                runCatching { keys.save(value) }.onSuccess {
                    key.text.clear(); dialog.dismiss(); show()
                }.onFailure { key.error = "Couldn't securely store the key." }
            }
        }
        dialog.show()
    }

    private fun episodeDialog(client: SubDlClient, title: SubDlClient.Title, language: String?) {
        if (!stillActive()) return
        val season = field("Season (optional)", number = true)
        val episode = field("Episode (optional)", number = true)
        val view = form().also { it.addView(season); it.addView(episode) }
        val dialog = MaterialAlertDialogBuilder(host).setTitle(title.name).setView(view)
            .setNegativeButton("Back") { _, _ -> show() }
            .setPositiveButton("Find subtitles", null).create()
        dialog.setOnShowListener {
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val s = season.text.toString().toIntOrNull()?.takeIf { it in 0..999 }
                val e = episode.text.toString().toIntOrNull()?.takeIf { it in 1..9999 }
                if (season.text.isNotBlank() && s == null) { season.error = "Enter a season number."; return@setOnClickListener }
                if (episode.text.isNotBlank() && (e == null || s == null)) {
                    episode.error = "Enter an episode and its season."
                    return@setOnClickListener
                }
                dialog.dismiss()
                listSubtitles(client, title, language, s, e)
            }
        }
        dialog.show()
    }

    private fun listSubtitles(client: SubDlClient, title: SubDlClient.Title, language: String?, season: Int? = null, episode: Int? = null) {
        working("Looking for subtitles…", { client.subtitles(title, language, season, episode) }) { results ->
            if (results.isEmpty()) { notice("No supported subtitles found.") { show() }; return@working }
            MaterialAlertDialogBuilder(host).setTitle("Choose subtitle")
                .setItems(results.map { it.label }.toTypedArray()) { _, index ->
                    working("Downloading subtitle…", { client.download(results[index]) }) downloadDone@{ downloaded ->
                        val file = runCatching {
                            val dir = File(host.noBackupFilesDir, "online-subtitles")
                            check(dir.isDirectory || dir.mkdirs())
                            File(dir, "${UUID.randomUUID()}.${downloaded.extension}").apply { writeBytes(downloaded.bytes) }
                        }.getOrElse { notice("Couldn't save the subtitle.") { show() }; return@downloadDone }
                        if (stillActive()) attach(Uri.fromFile(file)) else file.delete()
                    }
                }.setNegativeButton("Back") { _, _ -> show() }.show()
        }
    }

    private fun <T> working(label: String, block: () -> T, done: (T) -> Unit) {
        if (!stillActive()) return
        val dialog = MaterialAlertDialogBuilder(host).setMessage(label)
            .setNegativeButton(android.R.string.cancel, null).show()
        val job = host.lifecycleScope.launch {
            val result = try { Result.success(withContext(Dispatchers.IO) { block() }) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { Result.failure<T>(e) }
            dialog.setOnDismissListener(null)
            dialog.dismiss()
            if (stillActive()) result.onSuccess(done).onFailure {
                notice(if (it is IllegalStateException || it is IllegalArgumentException)
                    it.message.orEmpty().take(100) else "Couldn't reach SubDL.") { show() }
            }
        }
        dialog.setOnDismissListener { job.cancel() }
    }

    private fun notice(message: String, back: () -> Unit) {
        if (stillActive()) MaterialAlertDialogBuilder(host).setMessage(message)
            .setPositiveButton("Back") { _, _ -> back() }.show()
    }

    private fun form() = LinearLayout(host).apply {
        orientation = LinearLayout.VERTICAL
        val horizontal = (24 * resources.displayMetrics.density).toInt()
        setPadding(horizontal, 0, horizontal, 0)
    }

    private fun field(label: String, initial: String = "", number: Boolean = false) = EditText(host).apply {
        hint = label
        setSingleLine()
        inputType = if (number) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT
        setText(initial)
    }
}
