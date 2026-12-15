package com.example.streamplayer

internal object SubtitleDelayValue {
    const val STEP_MS = 100
    const val LIMIT_MS = 60_000
    private val signedDecimal = Regex("[+-]?(?:[0-9]+(?:[.,][0-9]*)?|[.,][0-9]+)")

    fun parse(input: String): Int? {
        val text = input.trim().replace('−', '-').replace('＋', '+')
        if (text.length > 16 || !signedDecimal.matches(text)) return null
        val seconds = text.replace(',', '.').toDoubleOrNull() ?: return null
        val milliseconds = seconds * 1000
        return if (milliseconds >= -LIMIT_MS && milliseconds <= LIMIT_MS) {
            kotlin.math.round(milliseconds).toInt()
        } else null
    }

    fun format(millis: Int): String = java.math.BigDecimal.valueOf(millis.toLong(), 3)
        .stripTrailingZeros().toPlainString()
}
