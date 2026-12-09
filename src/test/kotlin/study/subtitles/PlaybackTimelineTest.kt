package study.subtitles

import kotlin.test.Test
import kotlin.test.assertEquals

class PlaybackTimelineTest {
    @Test
    fun `finds the current subtitle using the same signed offset as playback`() {
        val cues = listOf(Cue(1, 1_000, 2_000, "パン"), Cue(2, 3_000, 4_000, "食べた"))

        assertEquals(0, cueIndexAtPosition(cues, 1_625, 625))
        assertEquals(-1, cueIndexAtPosition(cues, 2_625, 625))
        assertEquals(1, cueIndexAtPosition(cues, 2_500, -500))
        assertEquals(-1, cueIndexAtPosition(cues, 800, 625))
    }

    @Test
    fun `uses the last started cue when subtitles overlap`() {
        val cues = listOf(Cue(1, 0, 3_000, "パン"), Cue(2, 1_000, 2_000, "食べた"))

        assertEquals(1, cueIndexAtPosition(cues, 1_500, 0))
        assertEquals(0, cueIndexAtPosition(cues, 2_000, 0))
        assertEquals(-1, cueIndexAtPosition(cues, Long.MAX_VALUE, -1))
    }
}
