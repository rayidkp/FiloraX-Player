package com.example.streamplayer

import android.content.Context
import android.database.ContentObserver
import android.os.Build
import android.provider.MediaStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.shareIn

/**
 * ContentObserver/callbackFlow, debounce and shared lifetime adapted from Next Player v0.21.0,
 * MediaStoreMediaService.kt, by Anil Kumar Beesetti and contributors (GPL-3.0).
 * https://github.com/anilbeesetti/nextplayer/tree/v0.21.0
 *
 * The signal does not read or persist media. FiloraX retains its scoped-storage query, SAF titles
 * and existing private-file exclusions. First/resumed reads remain the fragment's responsibility.
 */
internal object LocalMediaChanges {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var shared: Flow<Unit>? = null

    @Synchronized
    fun observe(context: Context): Flow<Unit> = shared ?: create(context.applicationContext).also { shared = it }

    @OptIn(FlowPreview::class)
    private fun create(context: Context): Flow<Unit> = callbackFlow {
        val resolver = context.contentResolver
        val observer = object : ContentObserver(null) {
            override fun onChange(selfChange: Boolean) {
                trySend(Unit)
            }
        }
        val collections = buildSet {
            add(MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            if (Build.VERSION.SDK_INT >= 29) {
                // Some providers notify the specific volume rather than the merged collection.
                runCatching { MediaStore.getExternalVolumeNames(context) }.getOrDefault(emptySet())
                    .forEach { add(MediaStore.Video.Media.getContentUri(it)) }
            }
        }
        var registered = false
        for (uri in collections) {
            try {
                resolver.registerContentObserver(uri, true, observer)
                registered = true
            } catch (_: SecurityException) {
                // Permission may change while the UI is active; normal resume/read handles it.
            } catch (_: IllegalArgumentException) {
                // A removable volume may disappear between lookup and registration.
            }
        }
        awaitClose { if (registered) resolver.unregisterContentObserver(observer) }
    }.debounce(250L).shareIn(scope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000), replay = 0)
}
