package com.example.streamplayer

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

data class SubtitlePreferences(
    val useSystemStyle: Boolean = false,
    val sizeSp: Int = 20,
    val color: String = "white",
    val background: Boolean = false,
) {
    companion object {
        internal val colors = linkedMapOf("white" to "White", "yellow" to "Yellow", "cyan" to "Cyan", "green" to "Green")
        internal fun validColor(value: String): String = value.takeIf(colors::containsKey) ?: "white"
    }
}

/** Convert selected sidecars to UTF-8 before Media3 sees bytes. A BOM takes precedence in Auto. */
internal object SubtitleTextDecoder {
    fun decode(data: ByteArray): String {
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
