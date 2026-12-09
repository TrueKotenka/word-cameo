package study.subtitles

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class ClipPlayerTest {
    @Test
    fun `passes the path and clip boundaries as separate arguments`() {
        val executable = Path.of("Видео и плеер", "mpv.exe")
        val video = Path.of("日本語", "Серия 01.mkv")
        val cue = Cue(3, 72_350L, 74_810L, "パン")

        val command = clipCommand(InstalledPlayer(PlayerKind.MPV, executable), video, cue)

        assertEquals(
            listOf(
                executable.toAbsolutePath().toString(),
                "--no-config",
                "--keep-open=no",
                "--msg-level=all=error",
                "--start=72.350",
                "--end=74.810",
                "--",
                video.toAbsolutePath().toString(),
            ),
            command,
        )
    }

    @Test
    fun `keeps leading millisecond zeroes for mpv`() {
        val player = InstalledPlayer(PlayerKind.MPV, Path.of("mpv.exe"))
        val command = clipCommand(player, Path.of("video.mp4"), Cue(1, 5L, 1_007L, "pan"))
        assertContains(command, "--start=0.005")
        assertContains(command, "--end=1.007")
    }

    @Test
    fun `mpv selects the supplied SRT and accepts signed offsets at millisecond precision`() {
        val player = InstalledPlayer(PlayerKind.MPV, Path.of("mpv.exe"))
        val srt = Path.of("日本語", "реплики #1.srt")
        val cue = Cue(1, 2_000, 3_000, "パン")
        val delayed = clipCommand(player, Path.of("video.mp4"), cue, SubtitleTrack(srt, 1_125))
        val advanced = clipCommand(player, Path.of("video.mp4"), cue, SubtitleTrack(srt, -25))

        assertContains(delayed, "--sub-auto=no")
        assertContains(delayed, "--sub-file=${srt.toAbsolutePath()}")
        assertContains(delayed, "--sub-delay=1.125")
        assertContains(advanced, "--sub-delay=-0.025")
    }

    @Test
    fun `uses VLC clip flags and passes the local video as a single URI`() {
        val executable = Path.of("VideoLAN", "vlc.exe")
        val video = Path.of("CLANNAD 日本語", "серия #01.mp4")
        val command = clipCommand(InstalledPlayer(PlayerKind.VLC, executable), video, Cue(1, 125, 3_005, "パン"))

        assertEquals(executable.toAbsolutePath().toString(), command.first())
        assertContains(command, "--no-one-instance")
        assertContains(command, "--no-one-instance-when-started-from-file")
        assertContains(command, "--play-and-exit")
        assertContains(command, "--start-time=0.125")
        assertContains(command, "--stop-time=3.005")
        assertEquals("--", command[command.lastIndex - 1])
        assertEquals(video.toAbsolutePath().toUri().toASCIIString(), command.last())
        assertContains(command.last(), "%23")
    }

    @Test
    fun `VLC selects an explicit UTF-8 SRT by filesystem path`() {
        val player = InstalledPlayer(PlayerKind.VLC, Path.of("vlc.exe"))
        val srt = Path.of("CLANNAD 日本語", "субтитры #01.srt")
        val command = clipCommand(player, Path.of("video.mp4"), Cue(1, 2_000, 3_000, "パン"), SubtitleTrack(srt, 0))

        assertContains(command, "--no-sub-autodetect-file")
        assertContains(command, "--subsdec-encoding=UTF-8")
        assertContains(command, "--sub-file=${srt.toAbsolutePath()}")
    }

    @Test
    fun `shifted VLC SRT preserves source text and clips time at the start of the video`() {
        val source = Files.createTempFile("subtitle-study-source-", ".srt")
        val original = """
            1
            00:00:00,010 --> 00:00:00,100
            Слишком рано

            2
            00:00:00,200 --> 00:00:00,500
            パン
            Хлеб

            3
            01:02:03,400 --> 01:02:04,125
            日本語
        """.trimIndent()
        try {
            Files.writeString(source, original, Charsets.UTF_8)
            val shifted = createShiftedSubtitleFile(SubtitleTrack(source, -275))
            try {
                assertEquals(
                    listOf(Cue(2, 0, 225, "パン\nХлеб"), Cue(3, 3_723_125, 3_723_850, "日本語")),
                    SrtParser.parse(shifted),
                )
                assertEquals(original, Files.readString(source, Charsets.UTF_8))
            } finally {
                deleteTemporarySubtitleFile(shifted)
            }
        } finally {
            Files.deleteIfExists(source)
        }
    }

    @Test
    fun `reports a missing video asynchronously`() {
        val directory = Files.createTempDirectory("subtitles-player-test")
        try {
            ClipPlayer().use { player ->
                val result = CompletableFuture<LocalizedMessage?>()
                player.play(
                    InstalledPlayer(PlayerKind.MPV, directory.resolve("mpv.exe")),
                    directory.resolve("missing.mp4"),
                    Cue(1, 0L, 1000L, "pan"),
                ) { result.complete(it) }
                assertEquals(
                    LocalizedMessage("The video file is unavailable. Choose it again.", "Видеофайл недоступен. Выбери его заново."),
                    result.get(5, TimeUnit.SECONDS),
                )
            }
        } finally {
            Files.delete(directory)
        }
    }

    @Test
    fun `reports a missing subtitle track before launching a player`() {
        val video = Files.createTempFile("subtitle-study-video-", ".mp4")
        val executable = Files.createTempFile("subtitle-study-player-", ".exe")
        try {
            ClipPlayer().use { player ->
                val result = CompletableFuture<LocalizedMessage?>()
                player.play(
                    InstalledPlayer(PlayerKind.MPV, executable),
                    video,
                    Cue(1, 0L, 1000L, "pan"),
                    SubtitleTrack(video.resolveSibling("${video.fileName}.srt"), 0L),
                ) { result.complete(it) }
                assertEquals(
                    LocalizedMessage(
                        "The subtitle file is unavailable. Reopen the SRT file.",
                        "Файл субтитров недоступен. Открой SRT заново.",
                    ),
                    result.get(5, TimeUnit.SECONDS),
                )
            }
        } finally {
            Files.deleteIfExists(executable)
            Files.deleteIfExists(video)
        }
    }
}
