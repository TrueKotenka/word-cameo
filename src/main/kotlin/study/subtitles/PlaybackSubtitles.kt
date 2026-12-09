package study.subtitles

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale

internal data class SubtitleTrack(val path: Path, val offsetMs: Long)

internal fun createShiftedSubtitleFile(track: SubtitleTrack): Path {
    val cues = SrtParser.parse(track.path)
    val shiftedCues = cues.mapNotNull { shiftCue(it, track.offsetMs) }
    val path = Files.createTempFile("subtitle-study-", ".srt")
    path.toFile().deleteOnExit()
    try {
        Files.newBufferedWriter(path, Charsets.UTF_8).use { writer ->
            for (cue in shiftedCues) {
                writer.appendLine(cue.number.toString())
                writer.appendLine("${srtTimestamp(cue.startMs)} --> ${srtTimestamp(cue.endMs)}")
                writer.appendLine(cue.text)
                writer.appendLine()
            }
        }
    } catch (error: IOException) {
        deleteTemporarySubtitleFile(path)
        throw error
    }
    return path
}

internal fun deleteTemporarySubtitleFile(path: Path) {
    try {
        Files.deleteIfExists(path)
    } catch (_: IOException) {
        // The JVM also attempts deletion at shutdown.
    }
}

private fun srtTimestamp(milliseconds: Long): String = String.format(
    Locale.ROOT,
    "%02d:%02d:%02d,%03d",
    milliseconds / 3_600_000,
    milliseconds / 60_000 % 60,
    milliseconds / 1_000 % 60,
    milliseconds % 1_000,
)
