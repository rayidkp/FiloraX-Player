package com.example.streamplayer

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

data class SubtitlePreferences(
    val encoding: String = "",
    val useSystemStyle: Boolean = false,
    val font: String = "default",
    val bold: Boolean = true,
    val sizeSp: Int = 20,
    val background: Boolean = false,
    val embeddedStyles: Boolean = true,
    val verticalPercent: Int = 0,
) {
    companion object {
        const val MIN_HEIGHT_PERCENT = 0
        const val MAX_HEIGHT_PERCENT = 65
        val fonts = linkedMapOf("default" to "Default", "sans" to "Sans serif", "serif" to "Serif", "mono" to "Monospace")
        val encodings: Map<String, String> = linkedMapOf(
            "" to "Automatic (Unicode or Windows-1252)", "UTF-8" to "UTF-8", "UTF-16LE" to "UTF-16 LE",
            "UTF-16BE" to "UTF-16 BE", "windows-1252" to "Western European (Windows-1252)",
            "windows-1250" to "Central European (Windows-1250)", "windows-1251" to "Cyrillic (Windows-1251)",
            "windows-1253" to "Greek (Windows-1253)", "windows-1254" to "Turkish (Windows-1254)",
            "windows-1255" to "Hebrew (Windows-1255)", "windows-1256" to "Arabic (Windows-1256)",
            "windows-1258" to "Vietnamese (Windows-1258)", "windows-874" to "Thai (Windows-874)",
            "Shift_JIS" to "Japanese (Shift-JIS)", "GB18030" to "Chinese (GB18030)",
            "Big5" to "Traditional Chinese (Big5)", "EUC-KR" to "Korean (EUC-KR)",
        ).filterKeys { it.isEmpty() || runCatching { Charset.isSupported(it) }.getOrDefault(false) }
    }
}

/** Convert selected sidecars to UTF-8 before Media3 sees bytes. A BOM takes precedence in Auto. */
internal object SubtitleTextDecoder {
    fun decode(data: ByteArray, selected: String): String {
        val explicit = selected.takeIf { it.isNotEmpty() && it in SubtitlePreferences.encodings }
        if (explicit != null) return decode(data, Charset.forName(explicit))
        val automatic = when {
            data.startsWith(0xff, 0xfe, 0, 0) -> "UTF-32LE" to 4
            data.startsWith(0, 0, 0xfe, 0xff) -> "UTF-32BE" to 4
            data.startsWith(0xff, 0xfe) -> "UTF-16LE" to 2
            data.startsWith(0xfe, 0xff) -> "UTF-16BE" to 2
            data.startsWith(0xef, 0xbb, 0xbf) -> "UTF-8" to 3
            else -> null
        }
        if (automatic != null) {
            val (name, offset) = automatic
            return decode(data, Charset.forName(name), offset)
        }
        return runCatching { decode(data, Charsets.UTF_8) }
            .getOrElse { data.toString(Charset.forName("windows-1252")) }
    }

    private fun decode(data: ByteArray, charset: Charset, offset: Int = 0): String =
        charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(data, offset, data.size - offset)).toString().removePrefix("\uFEFF")

    private fun ByteArray.startsWith(vararg prefix: Int): Boolean =
        size >= prefix.size && prefix.indices.all { (this[it].toInt() and 0xff) == prefix[it] }
}
