package study.subtitles

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LibrarySearchTest {
    @Test
    fun `search spans works and respects language and source selection`() = withLibrary { dir, repository ->
        val first = addSource(dir, repository, "Фильм", SearchLanguage.JAPANESE, "駅前のパン屋。", "りんごを食べた。")
        val second = addSource(dir, repository, "Сериал", SearchLanguage.JAPANESE, "パンを食べない。")
        val english = addSource(dir, repository, "Статья", SearchLanguage.ENGLISH, "Pancakes in a PAN. パン")
        val entries = listOf(first, second, english)
        val search = LibrarySearch(repository)

        val verbs = search.search(entries, "食べる", SearchLanguage.JAPANESE)
        assertEquals(listOf(first.id, second.id), verbs.map { it.entry.id })
        assertEquals(listOf(1, 0), verbs.map { it.cueIndex })
        assertEquals(listOf("食べた", "食べない"), verbs.map { hit ->
            val span = hit.spans.single()
            hit.cue.text.substring(span.start, span.endExclusive)
        })
        assertEquals(listOf(first.id, second.id), search.search(entries, "パン", SearchLanguage.JAPANESE).map { it.entry.id })
        assertEquals(listOf(second.id), search.search(listOf(second), "パン", SearchLanguage.JAPANESE).map { it.entry.id })
        assertEquals(entries.map { it.id }, search.search(entries, "パン", SearchLanguage.OTHER).map { it.entry.id })

        val pan = search.search(entries, "pan", SearchLanguage.ENGLISH).single()
        assertEquals(english.id, pan.entry.id)
        val span = pan.spans.single()
        assertEquals("PAN", pan.cue.text.substring(span.start, span.endExclusive))
    }

    @Test
    fun `saving changed subtitles refreshes cached search results`() = withLibrary { dir, repository ->
        val first = addSource(dir, repository, "Эпизод", SearchLanguage.JAPANESE, "パンを食べた。")
        val search = LibrarySearch(repository)
        assertEquals(1, search.search(listOf(first), "パン", SearchLanguage.JAPANESE).size)

        writeSubtitle(first.subtitlePath, "お茶を飲んだ。")
        val revised = repository.save(
            first.workTitle, first.title, first.videoPath, first.subtitlePath, first.offsetMs, first.language,
        )
        assertEquals(first.id, revised.id)
        assertTrue(search.search(listOf(revised), "パン", SearchLanguage.JAPANESE).isEmpty())
        assertEquals("お茶を飲んだ。", search.search(listOf(revised), "飲む", SearchLanguage.JAPANESE).single().cue.text)
    }

    private fun addSource(
        dir: Path,
        repository: LibraryRepository,
        title: String,
        language: SearchLanguage,
        vararg lines: String,
    ): LibraryEntry {
        val video = Files.createFile(dir.resolve("$title.mp4"))
        val subtitles = dir.resolve("$title.srt")
        writeSubtitle(subtitles, *lines)
        return repository.save(title, title, video, subtitles, 0L, language)
    }

    private fun writeSubtitle(path: Path, vararg lines: String) {
        val srt = lines.mapIndexed { index, text ->
            "1\n00:00:0$index,000 --> 00:00:0${index + 1},000\n$text"
        }.joinToString("\n\n")
        Files.writeString(path, srt)
    }

    private fun withLibrary(test: (Path, LibraryRepository) -> Unit) {
        val dir = Files.createTempDirectory("library-search-test-")
        try {
            test(dir, LibraryRepository(dir.resolve("library")))
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
