package study.subtitles

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SrtSearchTest {
    @Test
    fun `imports BOM and CRLF multiline cues in playback order`() {
        val subtitle = "\uFEFF8\r\n00:01:14,350 --> 00:01:16,810\r\nパン屋\r\nには行かない。\r\n" +
            "\r\n3\r\n00:00:02,000 --> 00:00:03,050\r\nおはよう。"
        withSrt(subtitle.toByteArray(Charsets.UTF_8)) { path ->
            assertEquals(
                listOf(
                    Cue(3, 2_000, 3_050, "おはよう。"),
                    Cue(8, 74_350, 76_810, "パン屋\nには行かない。"),
                ),
                SrtParser.parse(path),
            )
        }
    }

    @Test
    fun `reports the invalid block`() {
        val subtitle = "1\n00:00:00,000 --> 00:00:01,000\nGood morning.\n\n" +
            "2\n00:02:14,810 --> 00:02:12,350\nPlease pass the pan."
        withSrt(subtitle.toByteArray(Charsets.UTF_8)) { path ->
            val failure = assertFailsWith<SrtParseException> { SrtParser.parse(path) }
            assertContains(failure.message.orEmpty(), "в блоке 2")
        }
    }

    @Test
    fun `reports invalid UTF-8`() {
        withSrt(byteArrayOf(0xFF.toByte())) { path ->
            val failure = assertFailsWith<SrtParseException> { SrtParser.parse(path) }
            assertContains(failure.message.orEmpty(), "UTF-8")
        }
    }

    @Test
    fun `Japanese search finds compounds and returns original offsets`() {
        val cue = Cue(1, 0, 1_000, "🍞パン屋でパンを買った。")
        val otherCue = Cue(2, 1_000, 2_000, "おはよう。")

        assertEquals(
            listOf(SearchHit(cue, listOf(MatchSpan(2, 4), MatchSpan(6, 8)))),
            searchCues(listOf(cue, otherCue), " パン ", SearchLanguage.JAPANESE),
        )
        assertTrue(searchCues(listOf(cue), " \t ", SearchLanguage.JAPANESE).isEmpty())
    }

    @Test
    fun `Japanese dictionary form finds and highlights verb inflections`() {
        val past = Cue(1, 0, 1_000, "🍎を食べた。")
        val negative = Cue(2, 1_000, 2_000, "今日は食べない。")
        val dictionaryForm = Cue(3, 2_000, 3_000, "夕食は家で食べる。")
        val otherVerb = Cue(4, 3_000, 4_000, "あとで調べた。")
        val cues = listOf(past, negative, dictionaryForm, otherVerb)
        val expected = listOf(
            SearchHit(past, listOf(MatchSpan(3, 6))),
            SearchHit(negative, listOf(MatchSpan(3, 7))),
            SearchHit(dictionaryForm, listOf(MatchSpan(5, 8))),
        )

        assertEquals(expected, searchCues(cues, "食べる", SearchLanguage.JAPANESE))
        assertEquals(
            expected,
            searchCues(cues, "食べる", SearchLanguage.JAPANESE, japaneseIndex = indexJapaneseCues(cues)),
        )
    }

    @Test
    fun `English search selects whole words case insensitively`() {
        val cue = Cue(1, 0, 1_000, "A pancake in a PAN, then a pan.")
        val otherCue = Cue(2, 1_000, 2_000, "A pancake over a saucepan.")

        assertEquals(
            listOf(SearchHit(cue, listOf(MatchSpan(15, 18), MatchSpan(27, 30)))),
            searchCues(listOf(cue, otherCue), "pan", SearchLanguage.ENGLISH),
        )
        assertEquals(listOf(otherCue), searchCues(listOf(otherCue), "pan", SearchLanguage.OTHER).map(SearchHit::cue))
    }

    private fun withSrt(contents: ByteArray, check: (Path) -> Unit) {
        val file = Files.createTempFile("subtitle-", ".srt")
        try {
            Files.write(file, contents)
            check(file)
        } finally {
            Files.deleteIfExists(file)
        }
    }
}
