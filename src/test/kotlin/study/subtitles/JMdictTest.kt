package study.subtitles

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JMdictTest {
    @Test
    fun `matches the lemma and keeps Russian and English glosses`() {
        val result = dictionary().lookup(word("食べた", "食べる", "タベル")).single()

        assertEquals("食べる", result.headword)
        assertEquals("たべる", result.reading)
        assertEquals(listOf(DictionaryMeaning("ru", listOf("есть")), DictionaryMeaning("en", listOf("to eat"))), result.meanings)
    }

    @Test
    fun `checks spelling and reading restrictions before selecting glosses`() {
        val result = dictionary().lookup(word("空く", "空く", "アク")).single()
        assertEquals("あく", result.reading)
        assertEquals(listOf(DictionaryMeaning("en", listOf("to become vacant"))), result.meanings)
    }

    @Test
    fun `looks up kana variants and ignores an unknown word`() {
        val result = dictionary().lookup(word("パン", "パン", "パン")).single()
        assertEquals(listOf(DictionaryMeaning("en", listOf("bread"))), result.meanings)

        assertTrue(dictionary().lookup(word("未知語", "未知語", "ミチゴ")).isEmpty())
    }

    @Test
    fun `real Sudachi returns complete clickable conjugations in the original text`() {
        val text = "🍞 パンを食べた。"
        val words = japaneseDictionaryWords(text)
        val verb = words.single { it.lemma == "食べる" }

        assertEquals("食べた", verb.surface)
        assertEquals("タベル", verb.reading)
        assertEquals("食べた", text.substring(verb.span.start, verb.span.endExclusive))
        assertTrue(words.zipWithNext().all { (first, second) -> first.span.endExclusive <= second.span.start })
    }

    private fun word(surface: String, lemma: String, reading: String) =
        JapaneseDictionaryWord(surface, lemma, reading, MatchSpan(0, surface.length))

    private fun dictionary() = JMdict.read(
        """<?xml version="1.0" encoding="UTF-8"?>
        <!DOCTYPE JMdict [<!ENTITY v1 "ichidan verb">]>
        <JMdict>
          <entry>
            <k_ele><keb>食べる</keb></k_ele>
            <r_ele><reb>たべる</reb></r_ele>
            <sense><pos>&v1;</pos><gloss>to eat</gloss><gloss xml:lang="rus">есть</gloss><gloss xml:lang="fre">manger</gloss></sense>
          </entry>
          <entry>
            <k_ele><keb>空く</keb></k_ele><k_ele><keb>開く</keb></k_ele>
            <r_ele><reb>あく</reb></r_ele><r_ele><reb>ひらく</reb><re_restr>開く</re_restr></r_ele>
            <sense><stagk>開く</stagk><stagr>ひらく</stagr><gloss>to open</gloss></sense>
            <sense><stagk>空く</stagk><stagr>あく</stagr><gloss>to become vacant</gloss></sense>
          </entry>
          <entry><r_ele><reb>ぱん</reb></r_ele><sense><gloss>bread</gloss></sense></entry>
        </JMdict>""".trimIndent().byteInputStream(),
    )
}
