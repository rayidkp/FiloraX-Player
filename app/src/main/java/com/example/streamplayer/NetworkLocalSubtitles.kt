package com.example.streamplayer

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.ContentDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.source.ClippingMediaSource
import androidx.media3.exoplayer.source.ForwardingTimeline
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.source.WrappingMediaSource
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleExtractor
import java.io.IOException
import java.util.Locale
import java.util.UUID

/** Local subtitles are selected inside the player, not inferred from a stream or its manifests. */
@OptIn(UnstableApi::class)
internal object NetworkLocalSubtitles {
    private data class Attachment(val stream: Uri, val uri: Uri)
    private val picks = linkedMapOf<String, Attachment>()

    private fun hasGrant(context: Context, uri: Uri) =
        uri.scheme == "content" && !uri.authority.isNullOrBlank() &&
            !PrivateVault.isVaultUri(context, uri) &&
            context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }

    fun attach(context: Context, stream: Uri, uri: Uri): MediaItem.SubtitleConfiguration? {
        if (!hasGrant(context, uri)) return null
        val name = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull() ?: return null
        val mime = when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
            "srt" -> MimeTypes.APPLICATION_SUBRIP
            "vtt" -> MimeTypes.TEXT_VTT
            "ssa", "ass" -> MimeTypes.TEXT_SSA
            "ttml", "dfxp" -> MimeTypes.APPLICATION_TTML
            else -> return null
        }
        val id = UUID.randomUUID().toString()
        synchronized(picks) {
            if (picks.size >= 100) picks.remove(picks.keys.first())
            picks[id] = Attachment(stream, uri)
        }
        return MediaItem.SubtitleConfiguration.Builder(uri)
            .setId(id).setMimeType(mime).setLabel(name).build()
    }

    fun create(
        context: Context,
        item: MediaItem,
        primary: MediaSource.Factory,
    ): MediaSource {
        val config = item.localConfiguration ?: return primary.createMediaSource(item)
        if (config.uri.scheme?.lowercase(Locale.ROOT) !in setOf("http", "https", "rtsp", "rtmp", "rtmps")) {
            return primary.createMediaSource(item)
        }
        val local = config.subtitleConfigurations.filter { sub ->
            val registration = sub.id?.let { id -> synchronized(picks) { picks[id] } }
            registration == Attachment(config.uri, sub.uri) && hasGrant(context, sub.uri)
        }
        // Keep explicit network subtitle URLs under the existing network policy; drop local routes
        // without a validated in-player picker grant, including old database/Intent entries.
        val remote = config.subtitleConfigurations.filter { it.uri.scheme in setOf("http", "https") }
        val primaryItem = item.buildUpon().setSubtitleConfigurations(remote)
        if (local.isEmpty()) return primary.createMediaSource(primaryItem.build())
        val children = mutableListOf(primary.createMediaSource(
            primaryItem.setClippingConfiguration(MediaItem.ClippingConfiguration.UNSET).build()
        ))
        local.mapTo(children) { sub -> createSidecar(context, sub) }
        val merged = MergingMediaSource(*children.toTypedArray())
        val source = if (item.clippingConfiguration == MediaItem.ClippingConfiguration.UNSET) merged
            else ClippingMediaSource.Builder(merged).setClippingConfiguration(item.clippingConfiguration).build()
        // Keep the original item (including private picker IDs) in ExoPlayer across source updates.
        return object : WrappingMediaSource(source) {
            private var current = item
            private var child: Timeline? = null
            override fun getMediaItem() = current
            override fun canUpdateMediaItem(mediaItem: MediaItem): Boolean =
                mediaItem.localConfiguration == current.localConfiguration &&
                    mediaItem.clippingConfiguration == current.clippingConfiguration &&
                    mediaItem.liveConfiguration == current.liveConfiguration &&
                    mediaItem.requestMetadata == current.requestMetadata

            override fun updateMediaItem(mediaItem: MediaItem) {
                current = mediaItem
                child?.let { onChildSourceInfoRefreshed(it) }
            }

            override fun onChildSourceInfoRefreshed(timeline: Timeline) {
                child = timeline
                refreshSourceInfo(object : ForwardingTimeline(timeline) {
                    override fun getWindow(index: Int, window: Timeline.Window, projectionUs: Long) =
                        super.getWindow(index, window, projectionUs).apply { mediaItem = current }
                })
            }
        }
    }

    private fun createSidecar(context: Context, sub: MediaItem.SubtitleConfiguration): MediaSource {
        val format = Format.Builder().setSampleMimeType(sub.mimeType).setId(sub.id).setLabel(sub.label)
            .setLanguage(sub.language).setSelectionFlags(sub.selectionFlags).setRoleFlags(sub.roleFlags).build()
        val parsers = DefaultSubtitleParserFactory()
        val data = ResolvingDataSource.Factory(DataSource.Factory { ContentDataSource(context) }) { spec ->
            if (spec.uri != sub.uri || !hasGrant(context, spec.uri)) throw IOException("Subtitle unavailable")
            spec
        }
        return ProgressiveMediaSource.Factory(data, ExtractorsFactory {
            arrayOf(SubtitleExtractor(parsers.create(format), format))
        }).createMediaSource(MediaItem.fromUri(sub.uri))
    }
}
