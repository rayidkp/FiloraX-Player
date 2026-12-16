package com.example.streamplayer

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private val Context.streamData by preferencesDataStore("streamplayer")
class StreamStore private constructor(context: Context) {
    private val app = context.applicationContext
    private val key = stringPreferencesKey("library_v1")
    private val stateMutable = MutableStateFlow(LibraryState())
    val state = stateMutable.asStateFlow()
    private val readyMutable = MutableStateFlow(false)
    val ready = readyMutable.asStateFlow()
    private class BackgroundWrite(val enabled: Boolean)
    private data class Edit(
        val transform: (LibraryState) -> LibraryState,
        val settled: (Boolean) -> Unit = {},
    )
    private val edits = Channel<Edit>(Channel.UNLIMITED)
    private val pendingBackground = MutableStateFlow<BackgroundWrite?>(null)
    val backgroundPlaybackEnabled: Boolean
        get() = pendingBackground.value?.enabled ?: state.value.settings.backgroundPlay
    val backgroundPlaybackChanges = combine(state, pendingBackground) { library, pending ->
        pending?.enabled ?: library.settings.backgroundPlay
    }.distinctUntilChanged()
    init {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            removeRetiredSubtitleCredential()
            val initial = runCatching { app.streamData.data.first()[key] }.getOrNull()
            val sanitized = initial?.let { runCatching { RetiredStreamFields.library(it) }.getOrNull() }
            if (sanitized != null) {
                // Rewrite the original document structurally so no unknown fields or history disappear.
                runCatching { app.streamData.edit { if (it[key] == initial) it[key] = sanitized } }
            }
            val legacy = app.getSharedPreferences("p", Context.MODE_PRIVATE)
            if (RetiredStreamFields.legacyPreferenceKeys.any(legacy::contains)) {
                runCatching {
                    val edit = legacy.edit()
                    RetiredStreamFields.legacyPreferenceKeys.forEach(edit::remove)
                    edit.commit()
                }
            }
            PlaybackLaunches.removeRetiredStreamFields(app)
            stateMutable.value = initial?.let { runCatching { StreamJson.decode(sanitized ?: it) }.getOrNull() } ?: migrate()
            readyMutable.value = true
            for (change in edits) {
                var committed = false
                try {
                    val updated = runCatching { change.transform(stateMutable.value) }.getOrNull() ?: continue
                    if (updated == stateMutable.value) {
                        committed = true
                        continue
                    }
                    runCatching { app.streamData.edit { it[key] = StreamJson.encode(updated) } }
                        .onSuccess { stateMutable.value = updated; committed = true }
                } finally {
                    change.settled(committed)
                }
            }
        }
    }
    /** Delete only the retired integration's local key. Existing attached subtitle files stay usable. */
    private fun removeRetiredSubtitleCredential() {
        val file = File(app.noBackupFilesDir, "subtitle-provider-key.v1")
        runCatching { AtomicFile(file).delete() }
        runCatching {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (store.containsAlias("filorax-subdl-api-v1")) store.deleteEntry("filorax-subdl-api-v1")
        }
    }

    fun mutate(transform: (LibraryState) -> LibraryState) { edits.trySend(Edit(transform)) }

    suspend fun mutateAndAwait(transform: (LibraryState) -> LibraryState): Boolean {
        val committed = CompletableDeferred<Boolean>()
        if (edits.trySend(Edit(transform) { committed.complete(it) }).isFailure) return false
        return committed.await()
    }

    @Synchronized
    fun toggleBackgroundPlayback(): Boolean {
        if (!ready.value) return backgroundPlaybackEnabled
        val write = BackgroundWrite(!backgroundPlaybackEnabled)
        pendingBackground.value = write
        val edit = Edit(
            transform = { library ->
                library.copy(settings = library.settings.copy(backgroundPlay = write.enabled))
            },
            // An earlier edit must not clear a newer button press.
            settled = { pendingBackground.compareAndSet(write, null) },
        )
        if (edits.trySend(edit).isFailure) edit.settled(false)
        return backgroundPlaybackEnabled
    }
    fun recordPlayback(entry: StreamEntry, positionMs: Long, markPlayed: Boolean = false) {
        mutate { current ->
            // Evaluate alongside the write so already-queued playback callbacks
            // cannot repopulate history after the user has switched it off.
            val local = android.net.Uri.parse(entry.url).scheme in setOf("content", "file")
            if (!current.settings.localWatchHistory || (!local && !current.settings.networkWatchHistory) ||
                entry.referencesVault(app)
            ) return@mutate current
            val index = current.history.indexOfFirst { it.entry.url == entry.url }
            val history = current.history.toMutableList()
            val previous = history.getOrNull(index)
            if (previous == null && !markPlayed) return@mutate current
            if (!markPlayed && previous?.positionMs == positionMs) return@mutate current
            val saved = HistoryEntry(entry, if (markPlayed) System.currentTimeMillis() else previous!!.playedAt,
                positionMs.coerceAtLeast(0))
            if (markPlayed) {
                if (index >= 0) history.removeAt(index)
                history.add(0, saved)
            } else history[index] = saved
            current.copy(history = history.take(100))
        }
    }
    private fun migrate(): LibraryState {
        val old = app.getSharedPreferences("p", Context.MODE_PRIVATE)
        if (!old.contains("url")) return LibraryState()
        return LibraryState(home = StreamEntry(url = old.getString("url", "").orEmpty(),
            referer = old.getString("referer", "").orEmpty(), origin = old.getString("origin", "").orEmpty(),
            userAgent = old.getString("ua", "Default").orEmpty()))
    }
    companion object {
        @Volatile private var instance: StreamStore? = null
        fun get(context: Context): StreamStore = instance ?: synchronized(this) {
            instance ?: StreamStore(context).also { instance = it }
        }
    }
}
