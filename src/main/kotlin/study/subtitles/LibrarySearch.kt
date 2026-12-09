package study.subtitles

internal data class LibrarySearchHit(
    val entry: LibraryEntry,
    val cue: Cue,
    val spans: List<MatchSpan>,
    val cueIndex: Int,
)

internal class LibrarySearch(private val repository: LibraryRepository) {
    private data class CachedItem(val item: LibraryItem, val japaneseIndex: JapaneseCueIndex?) {
        // Count both text and per-cue overhead so neither long lines nor many short ones dominate the cache.
        val weight: Long = item.cues.sumOf { it.text.length.toLong() + 80 }
    }

    private val cache = LinkedHashMap<Long, CachedItem>(16, 0.75f, true)
    private var cacheWeight = 0L

    fun search(
        entries: List<LibraryEntry>,
        query: String,
        language: SearchLanguage,
        checkCancelled: () -> Unit = {},
    ): List<LibrarySearchHit> {
        val term = query.trim()
        if (term.isEmpty()) return emptyList()

        val japanese = language == SearchLanguage.JAPANESE
        val commonMatcher = if (japanese) null else language.prepare(term)
        return buildList {
            for (entry in entries) {
                checkCancelled()
                if (!language.includes(entry)) continue
                val source = load(entry, japanese, checkCancelled) ?: continue
                if (!language.includes(source.item.entry)) continue
                val findIn = commonMatcher ?: prepareCueMatcher(term, language, source.japaneseIndex)
                source.item.cues.forEachIndexed { cueIndex, cue ->
                    checkCancelled()
                    val spans = findIn(cue.text)
                    if (spans.isNotEmpty()) add(LibrarySearchHit(source.item.entry, cue, spans, cueIndex))
                }
            }
        }
    }

    private fun load(
        entry: LibraryEntry,
        needsJapaneseIndex: Boolean,
        checkCancelled: () -> Unit,
    ): CachedItem? {
        val existing = synchronized(cache) { cache[entry.id]?.takeIf { it.item.entry == entry } }
        if (existing != null && (!needsJapaneseIndex || existing.japaneseIndex != null)) return existing
        val item = existing?.item ?: repository.load(entry.id) ?: return null
        checkCancelled()
        val index = if (needsJapaneseIndex) indexJapaneseCues(item.cues, checkCancelled) else null
        checkCancelled()
        return CachedItem(item, index).also(::remember)
    }

    private fun remember(item: CachedItem) {
        if (item.weight > MaxCacheWeight) return
        synchronized(cache) {
            val entry = item.item.entry
            val existing = cache[entry.id]
            if (existing != null) {
                if (existing.item.entry.revision > entry.revision) return
                if (existing.item.entry == entry && (existing.japaneseIndex != null || item.japaneseIndex == null)) return
            }
            cache[entry.id] = item
            cacheWeight += item.weight - (existing?.weight ?: 0)
            val oldestFirst = cache.values.iterator()
            while (cacheWeight > MaxCacheWeight) {
                cacheWeight -= oldestFirst.next().weight
                oldestFirst.remove()
            }
        }
    }

    private fun SearchLanguage.includes(entry: LibraryEntry): Boolean =
        this == SearchLanguage.OTHER || this == entry.language

    private companion object {
        const val MaxCacheWeight = 2_000_000L
    }
}
