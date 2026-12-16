package com.example.streamplayer

import android.content.Context
import dev.anilbeesetti.nextplayer.core.common.extensions.getStorageVolumes
import dev.anilbeesetti.nextplayer.core.common.extensions.scanStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Next Player v0.21.0's manual refresh starts an Android media scan of the external
 * volumes. Call only for a user pull with video access, not on ordinary observer events.
 * FiloraX keeps its own MediaStore reader and never invokes upstream's database sync.
 */
internal suspend fun refreshExternalMediaIndex(context: Context): Boolean = withContext(Dispatchers.IO) {
    val app = context.applicationContext
    try {
        app.getStorageVolumes().all { app.scanStorage(it.path) }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // A disappearing volume or a provider failure must not leave the spinner stuck.
        // The caller can still read the current MediaStore snapshot.
        false
    }
}
