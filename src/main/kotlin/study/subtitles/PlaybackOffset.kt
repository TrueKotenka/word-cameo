package study.subtitles

import java.math.BigDecimal

private val offsetPattern = Regex("""[+-]?(?:[0-9]+(?:[.,][0-9]{0,3})?|[.,][0-9]{1,3})""")

internal fun parseSubtitleOffsetMs(input: String): Long? {
    val signedSeconds = input.trim().replace('−', '-')
    if (!offsetPattern.matches(signedSeconds)) return null

    val seconds = signedSeconds.replace(',', '.').toBigDecimal()
    return try {
        seconds.movePointRight(3).longValueExact()
    } catch (_: ArithmeticException) {
        null
    }
}

internal fun formatSubtitleOffsetMs(offsetMs: Long): String {
    val seconds = BigDecimal.valueOf(offsetMs, 3).stripTrailingZeros().toPlainString().replace('.', ',')
    return if (offsetMs > 0) "+$seconds" else seconds
}

internal fun shiftCue(cue: Cue, offsetMs: Long): Cue? {
    return try {
        val startMs = Math.addExact(cue.startMs, offsetMs).coerceAtLeast(0)
        val endMs = Math.addExact(cue.endMs, offsetMs)
        if (endMs > startMs) cue.copy(startMs = startMs, endMs = endMs) else null
    } catch (_: ArithmeticException) {
        null
    }
}
