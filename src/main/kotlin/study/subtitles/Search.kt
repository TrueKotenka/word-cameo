package study.subtitles

import java.text.BreakIterator
import java.util.Locale

data class MatchSpan(val start: Int, val endExclusive: Int)

data class SearchHit(val cue: Cue, val spans: List<MatchSpan>)

private fun interface TextMatcher {
    fun prepare(query: String): (String) -> List<MatchSpan>
}

private val literalMatcher = TextMatcher { query ->
    { text -> findMatches(text, query, ignoreCase = false) { _, _ -> true } }
}

private val japaneseMatcher = TextMatcher { query -> prepareJapaneseMatcher(query, null) }

private val englishMatcher = TextMatcher { query ->
    val boundaries = BreakIterator.getWordInstance(Locale.ENGLISH)
    val findIn: (String) -> List<MatchSpan> = { text ->
        boundaries.setText(text)
        findMatches(text, query, ignoreCase = true) { start, end ->
            boundaries.isBoundary(start) && boundaries.isBoundary(end)
        }
    }
    findIn
}

enum class SearchLanguage(private val matcher: TextMatcher) {
    JAPANESE(japaneseMatcher),
    ENGLISH(englishMatcher),
    OTHER(literalMatcher);

    internal fun prepare(query: String): (String) -> List<MatchSpan> = matcher.prepare(query)
}

fun searchCues(cues: List<Cue>, query: String, language: SearchLanguage): List<SearchHit> =
    searchCues(cues, query, language, japaneseIndex = null)

internal fun searchCues(
    cues: List<Cue>,
    query: String,
    language: SearchLanguage,
    japaneseIndex: JapaneseCueIndex?,
): List<SearchHit> {
    val term = query.trim()
    if (term.isEmpty() || cues.isEmpty()) return emptyList()

    val findIn = prepareCueMatcher(term, language, japaneseIndex)
    return cues.mapNotNull { cue ->
        val spans = findIn(cue.text)
        if (spans.isEmpty()) null else SearchHit(cue, spans)
    }
}

internal fun prepareCueMatcher(
    term: String,
    language: SearchLanguage,
    japaneseIndex: JapaneseCueIndex?,
): (String) -> List<MatchSpan> =
    if (language == SearchLanguage.JAPANESE && japaneseIndex != null) {
        prepareJapaneseMatcher(term, japaneseIndex)
    } else {
        language.prepare(term)
    }

private fun prepareJapaneseMatcher(query: String, index: JapaneseCueIndex?): (String) -> List<MatchSpan> {
    val findLiteral = literalMatcher.prepare(query)
    val findMorphology = prepareJapaneseMorphology(query, index) ?: return findLiteral
    return { text -> mergeOverlappingMatches(findLiteral(text) + findMorphology(text)) }
}

private fun mergeOverlappingMatches(matches: List<MatchSpan>): List<MatchSpan> = buildList {
    for (match in matches.sortedBy(MatchSpan::start)) {
        val previous = lastOrNull()
        if (previous != null && match.start < previous.endExclusive) {
            this[lastIndex] = MatchSpan(previous.start, maxOf(previous.endExclusive, match.endExclusive))
        } else {
            add(match)
        }
    }
}

private inline fun findMatches(
    text: String,
    query: String,
    ignoreCase: Boolean,
    accepts: (start: Int, endExclusive: Int) -> Boolean,
): List<MatchSpan> = buildList {
    var fromIndex = 0
    while (fromIndex <= text.length - query.length) {
        val start = text.indexOf(query, fromIndex, ignoreCase)
        if (start < 0) break

        val end = start + query.length
        if (accepts(start, end)) {
            add(MatchSpan(start, end))
            fromIndex = end
        } else {
            fromIndex = start + 1
        }
    }
}
