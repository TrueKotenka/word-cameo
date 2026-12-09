package study.subtitles

internal fun cueIndexAtPosition(cues: List<Cue>, positionMs: Long, offsetMs: Long): Int {
    val subtitleTime = try {
        Math.subtractExact(positionMs, offsetMs)
    } catch (_: ArithmeticException) {
        return -1
    }
    return cues.indexOfLast { cue -> subtitleTime >= cue.startMs && subtitleTime < cue.endMs }
}
