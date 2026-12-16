package com.example.streamplayer

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import java.io.File
import java.util.UUID

/** An Activity intent carries only a UUID; the private queue survives process recreation. */
internal object PlaybackLaunches {
    private const val DIRECTORY = "playback-requests"
    private const val KEEP = 12
    private val uuidPattern = Regex("[a-f0-9-]{36}")

    @Volatile var activeId: String? = null
    // In-memory only: notification reconnects keep the active tab's controls; history/playlist don't.
    @Volatile var activeNetworkMediaId: String? = null

    @Synchronized
    fun save(context: Context, entries: List<StreamEntry>): String? = runCatching {
        val directory = File(context.noBackupFilesDir, DIRECTORY).apply { mkdirs() }
        val id = UUID.randomUUID().toString()
        val file = AtomicFile(File(directory, "$id.json"))
        val data = JSONArray()
        entries.forEach { data.put(StreamJson.entry(it)) }
        val stream = file.startWrite()
        try {
            stream.write(data.toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
        directory.listFiles().orEmpty()
            .filter { it.isFile && it.extension == "json" && it.nameWithoutExtension !in setOf(id, activeId) }
            .sortedByDescending { it.lastModified() }
            .drop(KEEP - 2)
            .forEach { it.delete() }
        id
    }.getOrNull()

    @Synchronized
    fun removeRetiredStreamFields(context: Context) {
        val directory = File(context.noBackupFilesDir, DIRECTORY)
        directory.listFiles().orEmpty()
            .map { it.name.removeSuffix(".bak").removeSuffix(".new") }.distinct()
            .filter { it.endsWith(".json") && uuidPattern.matches(it.removeSuffix(".json")) }
            .forEach { name ->
                runCatching {
                    val file = AtomicFile(File(directory, name))
                    val raw = file.readFully().toString(Charsets.UTF_8)
                    val sanitized = RetiredStreamFields.queue(raw) ?: return@runCatching
                    val stream = file.startWrite()
                    try {
                        stream.write(sanitized.toByteArray(Charsets.UTF_8))
                        file.finishWrite(stream)
                    } catch (e: Exception) {
                        file.failWrite(stream)
                        throw e
                    }
                }
            }
    }

    @Synchronized
    fun load(context: Context, id: String?): List<StreamEntry>? {
        if (id == null || !uuidPattern.matches(id)) return null
        return runCatching {
            val data = AtomicFile(File(File(context.noBackupFilesDir, DIRECTORY), "$id.json")).readFully()
            val items = JSONArray(data.toString(Charsets.UTF_8))
            List(items.length()) { StreamJson.entry(items.getJSONObject(it)) }
        }.getOrNull()
    }
}
