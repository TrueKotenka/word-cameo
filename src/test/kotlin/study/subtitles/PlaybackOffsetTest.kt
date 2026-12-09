package study.subtitles

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PlaybackOffsetTest {
    @Test
    fun `parses signed seconds exactly with a comma or dot`() {
        assertEquals(2_500L, parseSubtitleOffsetMs(" +2.5 "))
        assertEquals(-1_250L, parseSubtitleOffsetMs("−1,25"))
        assertEquals(1L, parseSubtitleOffsetMs("+,001"))
        assertEquals(-375L, parseSubtitleOffsetMs("-.375"))
        assertEquals(2_000L, parseSubtitleOffsetMs("2,"))
        assertEquals(0L, parseSubtitleOffsetMs("-0"))
    }

    @Test
    fun `rejects malformed offsets and values outside the millisecond range`() {
        for (input in listOf("", "−", "+", ".", "1e2", "1,2.3", "1.2345", "9223372036854775.808", "-9223372036854775.809")) {
            assertNull(parseSubtitleOffsetMs(input), input)
        }
    }

    @Test
    fun `formats offsets for editing and round trips at the numeric limits`() {
        assertEquals("0", formatSubtitleOffsetMs(0))
        assertEquals("+2,5", formatSubtitleOffsetMs(2_500))
        assertEquals("-1,25", formatSubtitleOffsetMs(-1_250))
        for (offsetMs in listOf(Long.MIN_VALUE, -1L, 0L, 1L, Long.MAX_VALUE)) {
            assertEquals(offsetMs, parseSubtitleOffsetMs(formatSubtitleOffsetMs(offsetMs)))
        }
    }

    @Test
    fun `shifts both cue boundaries forward and backward`() {
        val cue = Cue(1, 7_000, 10_000, "食べた")

        assertEquals(cue.copy(startMs = 9_500, endMs = 12_500), shiftCue(cue, 2_500))
        assertEquals(cue.copy(startMs = 5_750, endMs = 8_750), shiftCue(cue, -1_250))
        assertEquals(Cue(1, 7_000, 10_000, "食べた"), cue)
    }

    @Test
    fun `clips a partial overlap with the video start and skips an empty overlap`() {
        val cue = Cue(1, 1_000, 3_000, "パン")

        assertEquals(cue.copy(startMs = 0, endMs = 1_750), shiftCue(cue, -1_250))
        assertNull(shiftCue(cue, -3_000))
        assertNull(shiftCue(cue, -3_001))
    }

    @Test
    fun `skips shifts that overflow the millisecond range`() {
        assertNull(shiftCue(Cue(1, Long.MAX_VALUE - 1, Long.MAX_VALUE, "パン"), 1))
    }
}
