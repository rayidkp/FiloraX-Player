package com.example.streamplayer

import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.UUID

/** Isolated application storage; deliberately outside backup, provider sharing and MediaStore. */
internal object PrivateVault {
    private const val FOLDER = "streamplayer_locked_v1"
    private const val META = "item.json"
    private const val MIN_FREE_BYTES = 32L * 1024 * 1024
    private val idPattern = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    private val filePattern = Regex("media\\.[a-z0-9]{1,8}")
    private val supportedExtensions = setOf(
        "aac", "ac3", "aiff", "amr", "avi", "eac3", "flac", "m4a", "m4v", "mka", "mkv",
        "mov", "mp3", "mp4", "mpeg", "mpg", "oga", "ogg", "ogv", "opus", "ts", "wav", "webm", "3gp"
    )

    internal data class Item(val id: String, val name: String, val bytes: Long, val addedAt: Long, val media: File) {
        fun playbackEntry() = StreamEntry(id = id, url = Uri.fromFile(media).toString(), title = "Private media")
    }

    /** Includes malformed or missing children under the vault so normal playback can reject them. */
    fun isVaultUri(context: Context, uri: Uri): Boolean {
        if (NextVaultStorage.recognizes(context, uri)) return true
        if (!uri.scheme.isNullOrEmpty() && !"file".equals(uri.scheme, ignoreCase = true)) return false
        val path = uri.path ?: return false
        val vault = root(context)
        return runCatching {
            val target = File(path).canonicalFile
            target == vault || target.path.startsWith(vault.path + File.separator)
        }.getOrDefault(false)
    }

    fun isPrivatePlaybackUri(context: Context, uri: Uri): Boolean {
        if (uri.scheme.equals("file", true) && NextVaultStorage.playerFile(context, uri) == uri) return true
        if (!"file".equals(uri.scheme, ignoreCase = true) || !uri.authority.isNullOrBlank()) return false
        val path = uri.path ?: return false
        return runCatching {
            val actual = File(path).canonicalFile
            val item = actual.parentFile ?: return false
            item.parentFile == root(context) && idPattern.matches(item.name) &&
                filePattern.matches(actual.name) && actual.extension in supportedExtensions && actual.isFile
        }.getOrDefault(false)
    }

    fun hasLegacyMedia(context: Context): Boolean =
        root(context).listFiles()?.any { idPattern.matches(it.name) && it.isDirectory } == true

    fun list(context: Context): List<Item> = root(context).listFiles().orEmpty().asSequence()
        .filter { idPattern.matches(it.name) && it.isDirectory }
        .mapNotNull { child -> runCatching { readItem(context, child) }.getOrNull() }
        .sortedByDescending { it.addedAt }
        .toList()

    suspend fun copy(context: Context, uri: Uri): Item {
        require("content".equals(uri.scheme, ignoreCase = true))
        val home = root(context)
        check(home.isDirectory || home.mkdirs())
        val source = description(context, uri)
        val available = StatFs(home.path).availableBytes
        val limit = (available - MIN_FREE_BYTES).coerceAtLeast(0)
        check(limit > 0 && (source.bytes < 0 || source.bytes <= limit))

        val id = UUID.randomUUID().toString()
        val stage = File(home, ".$id.pending")
        check(stage.mkdir())
        try {
            val media = File(stage, "media.${source.extension}")
            val input = context.contentResolver.openInputStream(uri) ?: error("Cannot open selected file")
            input.buffered().use { reader ->
                media.outputStream().buffered().use { writer ->
                    val buffer = ByteArray(64 * 1024)
                    var copied = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = reader.read(buffer)
                        if (read < 0) break
                        copied += read
                        check(copied <= limit)
                        writer.write(buffer, 0, read)
                    }
                    check(copied > 0)
                }
            }
            val addedAt = System.currentTimeMillis()
            val info = JSONObject().put("name", source.name).put("file", media.name).put("addedAt", addedAt)
            File(stage, META).writeText(info.toString(), Charsets.UTF_8)
            currentCoroutineContext().ensureActive()
            val target = File(home, id)
            check(!target.exists() && stage.renameTo(target))
            return Item(id, source.name, mediaLength(target, media.name), addedAt, File(target, media.name))
        } finally {
            // A failed or cancelled copy discards its staging directory, never the source.
            if (stage.exists()) stage.deleteRecursively()
        }
    }

    fun delete(context: Context, id: String): Boolean {
        if (!idPattern.matches(id)) return false
        val candidate = File(root(context), id).canonicalFile
        if (candidate.parentFile != root(context) || candidate.name != id || !candidate.isDirectory) return false
        return candidate.deleteRecursively()
    }

    private fun readItem(context: Context, directory: File): Item? {
        val metadata = File(directory, META)
        if (!metadata.isFile || metadata.length() !in 1L..8192L) return null
        val info = JSONObject(metadata.readText(Charsets.UTF_8))
        val path = info.getString("file")
        if (!filePattern.matches(path)) return null
        val file = File(directory, path)
        if (!isPrivatePlaybackUri(context, Uri.fromFile(file))) return null
        return Item(directory.name, cleanName(info.getString("name")), file.length(), info.getLong("addedAt"), file)
    }

    private fun root(context: Context) = File(context.noBackupFilesDir, FOLDER).canonicalFile
    private fun mediaLength(parent: File, name: String) = File(parent, name).length()

    private data class Source(val name: String, val extension: String, val bytes: Long)

    private fun description(context: Context, uri: Uri): Source {
        val resolver = context.contentResolver
        val mime = resolver.getType(uri)?.substringBefore(';')?.lowercase(Locale.ROOT)
        val reported = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
            ?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val label = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val size = cursor.getColumnIndex(OpenableColumns.SIZE)
                (if (label >= 0 && !cursor.isNull(label)) cursor.getString(label) else "") to
                    (if (size >= 0 && !cursor.isNull(size)) cursor.getLong(size) else -1L)
            }
        val name = reported?.first.orEmpty()
        val extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val mimeExtension = mime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
        val allowedExtension = listOfNotNull(extension, mimeExtension).firstOrNull { it in supportedExtensions }
        val typeMatches = mime?.startsWith("video/") == true || mime?.startsWith("audio/") == true
        require(allowedExtension != null && (typeMatches || mime == null || mime == "application/octet-stream"))
        return Source(cleanName(name), allowedExtension, reported?.second ?: -1L)
    }

    private fun cleanName(name: String): String = name
        .filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }
        .trim().take(200).ifBlank { "Private media" }
}
