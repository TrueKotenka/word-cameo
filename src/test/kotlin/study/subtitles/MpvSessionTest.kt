package study.subtitles

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import java.nio.file.Path
import javax.json.Json
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class MpvSessionTest {
    @Test
    fun `watching starts a controllable idle process without a clip end`() {
        val executable = Path.of("C:/Video Tools/mpv.exe")
        val pipe = mpvPipePath("session-1")
        val command = mpvViewingCommand(executable, pipe)

        assertEquals("\\\\.\\pipe\\subtitle-study-session-1", pipe)
        assertEquals(executable.toString(), command.first())
        assertContains(command, "--input-ipc-server=$pipe")
        assertContains(command, "--idle=yes")
        assertContains(command, "--pause=yes")
        assertContains(command, "--keep-open=yes")
        assertFalse(command.any { it.startsWith("--end=") })
        assertFalse(command.any { it.startsWith("--wid=") })
    }

    @Test
    fun `embedded viewing passes the full unsigned Windows handle to mpv`() {
        val command = mpvViewingCommand(Path.of("mpv.exe"), mpvPipePath("embedded"), windowId = 0xF1234567L)

        assertContains(command, "--wid=4045620583")
    }

    @Test
    fun `observed position preserves milliseconds and ignores unavailable positions`() {
        val state = MpvSessionState().notifyProperty("time-pos", "7.2506")
        assertEquals(7_251L, state.positionMs)
        assertEquals(state, state.notifyProperty("time-pos", "null"))
        assertEquals(state, state.notifyProperty("time-pos", "-0.01"))
        assertEquals(state, state.notifyProperty("time-pos", "2.0", acceptPosition = false))
        assertEquals(state, state.notifyProperty("sub-delay", "1.4"))
    }

    @Test
    fun `observed pause accepts only boolean pause notifications`() {
        val playing = MpvSessionState()
        val paused = playing.notifyProperty("pause", "true")
        assertEquals(true, paused.paused)
        assertEquals(playing, paused.notifyProperty("pause", "false"))
        assertEquals(paused, paused.notifyProperty("pause", "null"))
        assertFalse(playing.notifyProperty("mute", "true").paused)
    }

    @Test
    fun `duration is observed independently from position during seeks`() {
        val state = MpvSessionState(positionMs = 7000).notifyProperty("duration", "25.7656", acceptPosition = false)
        assertEquals(25_766L, state.durationMs)
        assertEquals(7_000L, state.positionMs)
        assertNull(state.notifyProperty("duration", "null").durationMs)
    }

    @Test
    fun `observed volume and mute remain independent`() {
        val audible = MpvSessionState().notifyProperty("volume", "37.5").notifyProperty("mute", "false")
        val muted = audible.notifyProperty("mute", "true")
        assertEquals(37.5, muted.volume)
        assertEquals(true, muted.muted)
        assertEquals(audible, muted.notifyProperty("mute", "false"))
        assertNull(muted.notifyProperty("volume", "null").volume)
        assertNull(muted.notifyProperty("mute", "null").muted)
    }

    @Test
    fun `eof is observed separately from pause`() {
        val paused = MpvSessionState(paused = true)
        val ended = paused.notifyProperty("eof-reached", "true")
        assertEquals(true, ended.atEnd)
        assertEquals(paused, ended.notifyProperty("eof-reached", "false"))
        assertEquals(true, ended.notifyProperty("pause", "false").atEnd)
    }

    @Test
    fun `missing mpv clears the active session and reports an error`() = runBlocking {
        val fixture = Files.createTempDirectory("mpv-session-tests-")
        try {
            MpvSession().use { session ->
                session.watch(
                    fixture.resolve("mpv.exe"), fixture.resolve("video.mp4"),
                    SubtitleTrack(fixture.resolve("track.srt"), 0L), 1_000L,
                )
                val state = withTimeout(5_000L) { session.state.first { it.error != null } }
                assertFalse(state.active)
                assertNull(state.positionMs)
                assertNull(state.durationMs)
                assertNull(state.volume)
                assertNull(state.muted)
                assertContains(state.error?.russian.orEmpty(), "mpv недоступен")
                assertContains(state.error?.english.orEmpty(), "mpv is unavailable")
            }
        } finally {
            Files.deleteIfExists(fixture)
        }
    }

    private fun MpvSessionState.notifyProperty(name: String, data: String, acceptPosition: Boolean = true): MpvSessionState {
        val event = """{"event":"property-change","name":"$name","data":$data}"""
        return Json.createReader(event.reader()).use { withMpvProperty(it.readObject(), acceptPosition) }
    }
}
