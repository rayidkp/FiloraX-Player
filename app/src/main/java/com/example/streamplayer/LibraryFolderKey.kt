package com.example.streamplayer

import java.util.Locale

/** Storage-volume-qualified exclusions, with path-only compatibility for v1 backups. */
internal data class LibraryFolderKey(val volume: String?, val path: String) {
    val encoded: String get() = if (volume == null) path else "$volume:$path"

    fun contains(folder: LibraryFolderKey): Boolean =
        (volume == null || volume == folder.volume) &&
            (folder.path == path || folder.path.startsWith("$path/"))

    companion object {
        private fun normalized(value: String) = value.trim().trim('/').split('/')
            .filter { it.isNotBlank() && it != "." }.joinToString("/").lowercase(Locale.ROOT)
        private fun normalizedVolume(value: String?) = value?.lowercase(Locale.ROOT)?.let {
            when (it) {
                "external_primary", "primary", "emulated" -> "primary"
                else -> it
            }
        }

        fun relative(volume: String?, path: String): LibraryFolderKey? =
            normalized(path).takeIf { it.isNotBlank() }?.let { LibraryFolderKey(normalizedVolume(volume), it) }

        fun parse(stored: String): LibraryFolderKey? =
            if (':' in stored) relative(stored.substringBefore(':'), stored.substringAfter(':'))
            else relative(null, stored)

        fun externalDocumentFile(id: String): LibraryFolderKey? {
            if (':' !in id) return null
            val path = id.substringAfter(':')
            if ('/' !in path) return null
            return relative(id.substringBefore(':'), path.substringBeforeLast('/'))
        }

        fun absoluteFile(path: String): LibraryFolderKey? {
            val parts = normalized(path).split('/')
            val prefix = when {
                parts.take(3) == listOf("storage", "emulated", "0") -> "primary" to 3
                parts.firstOrNull() == "sdcard" -> "primary" to 1
                parts.size > 2 && parts[0] == "storage" -> parts[1] to 2
                parts.size > 3 && parts.take(2) == listOf("mnt", "media_rw") -> parts[2] to 3
                else -> null
            } ?: return null
            return relative(prefix.first, parts.drop(prefix.second).dropLast(1).joinToString("/"))
        }
    }
}
