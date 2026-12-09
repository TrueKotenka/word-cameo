package study.subtitles

import com.worksap.nlp.sudachi.Config
import com.worksap.nlp.sudachi.DictionaryFactory
import com.worksap.nlp.sudachi.Morpheme
import com.worksap.nlp.sudachi.Tokenizer
import java.io.IOException
import java.nio.file.Path

internal class SudachiUnavailableException(cause: Exception? = null) :
    IllegalStateException("Не удалось загрузить словарь Sudachi. Проверьте сборку приложения.", cause) {
    val uiMessage = LocalizedMessage(
        "Could not load the Sudachi dictionary. Check the application build.",
        "Не удалось загрузить словарь Sudachi. Проверьте сборку приложения.",
    )
}

private object Sudachi {
    val dictionary by lazy {
        val resource = javaClass.getResource("/sudachi/system.dic") ?: throw SudachiUnavailableException()
        try {
            val config = Config.defaultConfig()
            if (resource.protocol == "file") {
                config.systemDictionary(Path.of(resource.toURI()))
            } else {
                config.systemDictionary(resource)
            }
            DictionaryFactory().create(config)
        } catch (error: IOException) {
            throw SudachiUnavailableException(error)
        } catch (error: IllegalArgumentException) {
            throw SudachiUnavailableException(error)
        }
    }
}

private data class JapaneseWord(val lemma: String, val span: MatchSpan)

internal class JapaneseCueIndex private constructor(private val wordsByText: Map<String, List<JapaneseWord>>) {
    internal fun match(text: String, lemma: String): List<MatchSpan>? = wordsByText[text]?.matching(lemma)

    companion object {
        fun create(cues: List<Cue>, checkCancelled: () -> Unit): JapaneseCueIndex {
            val tokenizer = Sudachi.dictionary.create()
            val wordsByText = buildMap {
                for (cue in cues) {
                    checkCancelled()
                    getOrPut(cue.text) { tokenizer.japaneseWords(cue.text) }
                }
            }
            return JapaneseCueIndex(wordsByText)
        }
    }
}

internal fun indexJapaneseCues(cues: List<Cue>, checkCancelled: () -> Unit = {}): JapaneseCueIndex =
    JapaneseCueIndex.create(cues, checkCancelled)

internal data class JapaneseDictionaryWord(
    val surface: String,
    val lemma: String,
    val reading: String,
    val span: MatchSpan,
)

internal fun japaneseDictionaryWords(text: String): List<JapaneseDictionaryWord> {
    val tokenizer = Sudachi.dictionary.create()
    val morphemes = tokenizer.tokenize(Tokenizer.SplitMode.A, text)
    val lemmaTokenizer by lazy(LazyThreadSafetyMode.NONE) { Sudachi.dictionary.create() }
    val lemmaReadings = mutableMapOf<String, String>()
    return buildList {
        var previousEnd = 0
        for ((position, morpheme) in morphemes.withIndex()) {
            val start = morpheme.begin()
            val end = conjugationEnd(morphemes, position)
            if (start < previousEnd || start >= end) continue
            val surface = text.substring(start, end)
            if (surface.codePoints().noneMatch(Character::isLetterOrDigit)) continue

            val lemma = morpheme.dictionaryForm()
            val reading = if (lemma == morpheme.surface()) {
                morpheme.readingForm()
            } else {
                lemmaReadings.getOrPut(lemma) {
                    lemmaTokenizer.tokenize(Tokenizer.SplitMode.A, lemma).singleOrNull()?.readingForm()
                        ?: morpheme.readingForm()
                }
            }
            add(JapaneseDictionaryWord(surface, lemma, reading, MatchSpan(start, end)))
            previousEnd = end
        }
    }
}

internal fun prepareJapaneseMorphology(query: String, index: JapaneseCueIndex?): ((String) -> List<MatchSpan>)? {
    val tokenizer = Sudachi.dictionary.create()
    val lemma = tokenizer.tokenize(Tokenizer.SplitMode.A, query)
        .singleOrNull()
        ?.takeUnless(Morpheme::isOOV)
        ?.dictionaryForm()
        ?: return null

    return { text -> index?.match(text, lemma) ?: tokenizer.japaneseWords(text).matching(lemma) }
}

private fun List<JapaneseWord>.matching(lemma: String): List<MatchSpan> =
    mapNotNull { if (it.lemma == lemma) it.span else null }

private fun Tokenizer.japaneseWords(text: String): List<JapaneseWord> {
    val morphemes = tokenize(Tokenizer.SplitMode.A, text)
    return morphemes.mapIndexedNotNull { position, morpheme ->
        if (morpheme.isOOV || morpheme.begin() >= morpheme.end()) return@mapIndexedNotNull null
        val end = conjugationEnd(morphemes, position)
        JapaneseWord(morpheme.dictionaryForm(), MatchSpan(morpheme.begin(), end))
    }
}

private fun conjugationEnd(morphemes: List<Morpheme>, position: Int): Int {
    val morpheme = morphemes[position]
    var end = morpheme.end()
    val partOfSpeech = morpheme.partOfSpeech().firstOrNull()
    if (partOfSpeech == "動詞" || partOfSpeech == "形容詞") {
        for (index in position + 1 until morphemes.size) {
            val next = morphemes[index]
            if (next.begin() != end || next.partOfSpeech().firstOrNull() != "助動詞") break
            end = next.end()
        }
    }
    return end
}
