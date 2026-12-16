package com.example.streamplayer

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import java.io.IOException
import java.util.UUID

/** One short-lived, one-time launch token. There is no durable queue for the locked folder. */
internal object PrivatePlayback {
    private data class Launch(val token: String, val files: List<Uri>, val expiresAt: Long)
    private var pending: Launch? = null

    fun issue(context: Context, entry: StreamEntry): String = issue(context, listOf(entry))

    @Synchronized
    fun issue(context: Context, entries: List<StreamEntry>): String {
        val token = UUID.randomUUID().toString()
        pending = null
        val files = entries.map { Uri.parse(it.url) }.distinct()
        if (files.isNotEmpty() && files.all { PrivateVault.isPrivatePlaybackUri(context, it) }) {
            val launch = Launch(token, files, SystemClock.elapsedRealtime() + 30_000L)
            pending = launch
            // A failed or abandoned Activity start should not retain a private path indefinitely.
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                synchronized(this) { if (pending?.token == token) pending = null }
            }, 30_000L)
        }
        return token
    }

    @Synchronized
    fun consume(context: Context, token: String?): List<Uri>? {
        val launch = pending ?: return null
        if (token != launch.token) return null
        pending = null
        return launch.files.takeIf { media ->
            SystemClock.elapsedRealtime() <= launch.expiresAt &&
                media.all { PrivateVault.isPrivatePlaybackUri(context, it) }
        }
    }

    /** A private player has no MediaSession, no external controllers, redirects, or saved queue. */
    @OptIn(UnstableApi::class)
    fun newPlayer(context: Context, files: List<Uri>): ExoPlayer {
        val allowed = files.toSet()
        val onlyThisFile = ResolvingDataSource.Factory(DataSource.Factory { FileDataSource() }) { spec ->
            if (spec.uri !in allowed || !PrivateVault.isPrivatePlaybackUri(context, spec.uri)) {
                throw IOException("Private media is unavailable")
            }
            spec
        }
        val metadata = MediaMetadata.Builder().setTitle("Private media").build()
        val items = files.map { file ->
            MediaItem.Builder()
                .setMediaId(UUID.randomUUID().toString())
                .setUri(file)
                .setMediaMetadata(metadata)
                .build()
        }
        val renderers = DefaultRenderersFactory(context).setEnableDecoderFallback(true)
        return ExoPlayer.Builder(context, renderers)
            .setMediaSourceFactory(ProgressiveMediaSource.Factory(onlyThisFile))
            .build().apply {
                setAudioAttributes(AudioAttributes.DEFAULT, true)
                setHandleAudioBecomingNoisy(true)
                setMediaItems(items)
            }
    }
}

internal fun StreamEntry.referencesVault(context: Context): Boolean =
    PrivateVault.isVaultUri(context, Uri.parse(url)) ||
        (subtitleUri.isNotBlank() && PrivateVault.isVaultUri(context, Uri.parse(subtitleUri)))
