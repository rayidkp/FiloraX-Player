package com.example.streamplayer

import android.app.KeyguardManager
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import android.widget.Toast
import dev.anilbeesetti.nextplayer.core.database.dao.HiddenVideoDao
import dev.anilbeesetti.nextplayer.core.database.entities.HiddenVideoEntity
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext

/** Next Player's vault index and gallery, held in a separate, private FiloraX directory. */
internal object NextVaultStorage {
    const val directory = "filorax_next_vault"
    const val providerPath = "filorax-next-private"
    private val committedName =
        Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.[a-z0-9]{1,8}")
    private val videoExtensions = setOf(
        "3gp", "3g2", "avi", "m2ts", "m4v", "mkv", "mov", "mp4", "mpeg", "mpg",
        "mts", "ogv", "ts", "vob", "webm", "wmv",
    )

    fun root(context: Context): File = File(context.noBackupFilesDir, directory).canonicalFile

    fun recognizes(context: Context, uri: Uri): Boolean = when {
        uri.scheme.equals("content", true) -> uri.authority == "${context.packageName}.fileprovider"
        uri.scheme == null || uri.scheme.equals("file", true) -> runCatching {
            val base = root(context)
            uri.path?.let { path ->
                val target = File(path).canonicalFile
                target == base || target.path.startsWith(base.path + File.separator)
            } ?: false
        }.getOrDefault(false)
        else -> false
    }

    fun playerFile(context: Context, uri: Uri): Uri? {
        val name = when {
            uri.scheme.equals("content", true) && uri.authority == "${context.packageName}.fileprovider" ->
                uri.pathSegments.takeIf { it.size == 2 && it.first() == providerPath }?.last()
            uri.scheme.equals("file", true) && uri.authority.isNullOrBlank() ->
                uri.lastPathSegment?.takeIf {
                    runCatching { File(uri.path.orEmpty()).parentFile?.canonicalFile == root(context) }.getOrDefault(false)
                }
            else -> null
        } ?: return null
        if (!committedName.matches(name) || name.substringAfterLast('.') !in videoExtensions) return null
        return runCatching {
            val base = root(context)
            val file = File(base, name).canonicalFile
            Uri.fromFile(file).takeIf {
                file.parentFile == base && file.name == name && file.isFile && file.length() > 0
            }
        }.getOrNull()
    }

    private fun cleanName(raw: String?): String = raw.orEmpty()
        .filterNot { it.isISOControl() || it == '/' || it == '\\' || Character.getType(it) == Character.FORMAT.toInt() }
        .trim().take(180).takeUnless { it.isBlank() || it in setOf(".", "..") } ?: "Private video"

    suspend fun copyFromPicker(context: Context, uri: Uri): Unit = withContext(Dispatchers.IO) {
        require(uri.scheme == "content" && !recognizes(context, uri))
        val resolver = context.contentResolver
        val type = resolver.getType(uri)?.substringBefore(';')?.lowercase(Locale.ROOT)
        require(type == null || type == "application/octet-stream" || type.startsWith("video/"))
        val description = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val name = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val size = cursor.getColumnIndex(OpenableColumns.SIZE)
            (if (name >= 0) cursor.getString(name) else null) to
                (if (size >= 0 && !cursor.isNull(size)) cursor.getLong(size) else -1L)
        }
        val sourceName = cleanName(description?.first)
        val extension = listOfNotNull(
            sourceName.substringAfterLast('.', "").lowercase(Locale.ROOT),
            type?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) },
        ).firstOrNull { it in videoExtensions } ?: error("This file type is not supported")
        val name = if (sourceName.endsWith(".$extension", true)) sourceName else "$sourceName.$extension"
        val reported = description?.second ?: -1L
        val base = root(context)
        check(base.isDirectory || base.mkdirs())
        val limit = (StatFs(base.path).availableBytes - 32L * 1024 * 1024).coerceAtLeast(0)
        check(limit > 0 && (reported < 0 || reported <= limit))
        val id = UUID.randomUUID().toString()
        val stage = File(base, ".$id.partial")
        val committed = File(base, "$id.$extension")
        var indexed = false
        try {
            val input = resolver.openInputStream(uri) ?: error("This video could not be opened")
            input.buffered().use { reader ->
                stage.outputStream().use { writer ->
                    val buffer = ByteArray(128 * 1024)
                    var copied = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = reader.read(buffer)
                        if (count < 0) break
                        copied += count
                        check(copied <= limit)
                        writer.write(buffer, 0, count)
                    }
                    check(copied > 0 && (reported < 0 || copied == reported))
                    writer.fd.sync()
                }
            }
            val metadata = MediaMetadataRetriever()
            var duration = 0L
            var width = 0
            var height = 0
            try {
                runCatching {
                    metadata.setDataSource(stage.absolutePath)
                    duration = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
                    width = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                    height = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                }
            } finally {
                runCatching { metadata.release() }
            }
            currentCoroutineContext().ensureActive()
            // If cancellation lands between rename and Room registration, finish the atomic handoff.
            withContext(NonCancellable) {
                check(!committed.exists() && stage.renameTo(committed))
                val dao = GlobalContext.get().get<HiddenVideoDao>()
                dao.insert(HiddenVideoEntity(
                    vaultPath = committed.absolutePath,
                    originalPath = "", // Export a copy to upstream's safe Movies fallback, never overwrite the original.
                    displayName = name,
                    duration = duration,
                    size = committed.length(),
                    width = width,
                    height = height,
                ))
                indexed = true
            }
        } finally {
            stage.delete()
            if (!indexed) committed.delete()
        }
    }
}

internal suspend fun importIntoNextVault(context: Context, uri: Uri) =
    NextVaultStorage.copyFromPicker(context, uri)

internal fun playNextVaultItems(context: Context, uris: List<Uri>) {
    val keyguard = context.getSystemService(KeyguardManager::class.java)
    if (keyguard == null || !keyguard.isDeviceSecure || keyguard.isDeviceLocked) {
        Toast.makeText(context, "Set a device screen lock to play private videos", Toast.LENGTH_LONG).show()
        return
    }
    val entries = uris.mapNotNull { uri -> NextVaultStorage.playerFile(context, uri) }
        .distinct().map { uri -> StreamEntry(url = uri.toString(), title = "Private media") }
    if (entries.isNotEmpty()) context.startActivity(PlayerActivity.privateIntent(context, entries))
}
