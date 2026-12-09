package study.subtitles

import java.io.IOException
import java.io.OutputStream
import java.math.BigDecimal
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors

internal class ClipPlayer : AutoCloseable {
    private class Playback {
        var process: Process? = null
    }

    private val lock = Any()
    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "clip-playback")
    }
    private var activePlayback: Playback? = null

    fun play(
        player: InstalledPlayer,
        video: Path,
        cue: Cue,
        subtitles: SubtitleTrack? = null,
        onFinished: (LocalizedMessage?) -> Unit,
    ) {
        synchronized(lock) {
            if (worker.isShutdown) return
            stop()
            val playback = Playback()
            activePlayback = playback
            worker.execute {
                if (synchronized(lock) { activePlayback !== playback }) return@execute
                val error = playClip(playback, player, video, cue, subtitles)
                synchronized(lock) {
                    if (activePlayback === playback) {
                        activePlayback = null
                        onFinished(error)
                    }
                }
            }
        }
    }

    fun stop() {
        synchronized(lock) {
            val process = activePlayback?.process
            activePlayback = null
            process?.destroyForcibly()
        }
    }

    override fun close() {
        synchronized(lock) {
            stop()
            worker.shutdown()
        }
    }

    private fun playClip(
        playback: Playback,
        player: InstalledPlayer,
        video: Path,
        cue: Cue,
        subtitles: SubtitleTrack?,
    ): LocalizedMessage? {
        if (!Files.isReadable(video) || !Files.isRegularFile(video)) {
            return LocalizedMessage("The video file is unavailable. Choose it again.", "Видеофайл недоступен. Выбери его заново.")
        }
        if (!Files.isRegularFile(player.executable)) {
            return LocalizedMessage(
                "${player.kind.executableName} is unavailable. Choose a player again.",
                "Файл ${player.kind.executableName} недоступен. Выбери плеер заново.",
            )
        }
        if (cue.startMs < 0 || cue.endMs <= cue.startMs) {
            return LocalizedMessage("This cue has invalid timestamps.", "У этой реплики неверные таймкоды.")
        }
        if (subtitles != null && (!Files.isReadable(subtitles.path) || !Files.isRegularFile(subtitles.path))) {
            return LocalizedMessage(
                "The subtitle file is unavailable. Reopen the SRT file.",
                "Файл субтитров недоступен. Открой SRT заново.",
            )
        }

        val shiftedPath = try {
            if (player.kind == PlayerKind.VLC && subtitles != null && subtitles.offsetMs != 0L) {
                createShiftedSubtitleFile(subtitles)
            } else {
                null
            }
        } catch (error: SrtParseException) {
            return error.uiMessage
        } catch (_: IOException) {
            return LocalizedMessage(
                "Could not prepare the subtitles with the offset applied.",
                "Не удалось подготовить субтитры со сдвигом.",
            )
        }

        try {
            val playbackSubtitles = shiftedPath?.let { SubtitleTrack(it, 0L) } ?: subtitles
            return runPlayer(playback, player, clipCommand(player, video, cue, playbackSubtitles))
        } finally {
            shiftedPath?.let(::deleteTemporarySubtitleFile)
        }
    }

    private fun runPlayer(playback: Playback, player: InstalledPlayer, command: List<String>): LocalizedMessage? {
        val launcher = ProcessBuilder(command)
            .redirectErrorStream(true)
        val process = try {
            synchronized(lock) {
                if (activePlayback !== playback) return null
                launcher.start().also { playback.process = it }
            }
        } catch (_: IOException) {
            return LocalizedMessage(
                "Could not start ${player.kind.label}. Choose a player again.",
                "Не удалось запустить ${player.kind.label}. Выбери плеер заново.",
            )
        }
        try {
            val log = process.inputStream.use { stream ->
                val prefix = stream.readNBytes(4096).decodeToString()
                stream.transferTo(OutputStream.nullOutputStream())
                prefix
            }
            val exitCode = process.waitFor()
            if (exitCode == 0) return null

            val summary = log.lineSequence().map(String::trim).firstOrNull(String::isNotEmpty)
            val details = if (summary == null) "" else "\n$summary"
            return LocalizedMessage(
                "${player.kind.label} exited with an error (code $exitCode).$details",
                "${player.kind.label} завершился с ошибкой (код $exitCode).$details",
            )
        } catch (_: IOException) {
            return LocalizedMessage(
                "Could not read the playback output from ${player.kind.label}.",
                "Не удалось прочитать результат воспроизведения ${player.kind.label}.",
            )
        } finally {
            if (process.isAlive) process.destroyForcibly().waitFor()
        }
    }
}

internal fun clipCommand(
    player: InstalledPlayer,
    video: Path,
    cue: Cue,
    subtitles: SubtitleTrack? = null,
): List<String> {
    val executable = player.executable.toAbsolutePath().toString()
    val absoluteVideo = video.toAbsolutePath()
    val start = clipSeconds(cue.startMs)
    val end = clipSeconds(cue.endMs)
    return when (player.kind) {
        PlayerKind.MPV -> listOf(
            executable,
            "--no-config",
            "--keep-open=no",
            "--msg-level=all=error",
            "--start=$start",
            "--end=$end",
        ) + mpvSubtitleOptions(subtitles) + listOf("--", absoluteVideo.toString())
        PlayerKind.VLC -> listOf(
            executable,
            "--ignore-config",
            "--no-one-instance",
            "--no-one-instance-when-started-from-file",
            "--no-qt-privacy-ask",
            "--no-qt-updates-notif",
            "--no-qt-recentplay",
            "--no-metadata-network-access",
            "--play-and-exit",
            "--start-time=$start",
            "--stop-time=$end",
        ) + vlcSubtitleOptions(subtitles) + listOf("--", absoluteVideo.toUri().toASCIIString())
    }
}

private fun mpvSubtitleOptions(subtitles: SubtitleTrack?): List<String> {
    if (subtitles == null) return emptyList()
    return listOf(
        "--sub-auto=no",
        "--sub-file=${subtitles.path.toAbsolutePath()}",
        "--sub-delay=${clipSeconds(subtitles.offsetMs)}",
    )
}

private fun vlcSubtitleOptions(subtitles: SubtitleTrack?): List<String> {
    if (subtitles == null) return emptyList()
    require(subtitles.offsetMs == 0L) { "A shifted SRT file is required for VLC playback" }
    return listOf(
        "--no-sub-autodetect-file",
        "--subsdec-encoding=UTF-8",
        "--sub-file=${subtitles.path.toAbsolutePath()}",
    )
}

private fun clipSeconds(milliseconds: Long): String = BigDecimal.valueOf(milliseconds, 3).toPlainString()
