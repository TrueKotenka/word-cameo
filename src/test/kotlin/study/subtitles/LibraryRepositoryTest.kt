package study.subtitles

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class LibraryRepositoryTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `saved episodes reopen with independent timelines and exact subtitle snapshots`() {
        val workspace = temporaryFolder.root.toPath()
        val directory = workspace.resolve("library")
        val repository = LibraryRepository(directory)
        val firstSource = writeTrack(workspace.resolve("01.srt"), "パンを食べた。")
        val secondSource = writeTrack(workspace.resolve("02.srt"), "おいしいパン。", start = "00:00:04,100")
        val firstSnapshot = Files.readAllBytes(firstSource)
        val first = repository.save(
            "クラナド", "Серия 1", workspace.resolve("01.mkv"), firstSource, -350, SearchLanguage.JAPANESE,
        )
        val second = repository.save(
            "クラナド", "Серия 2", workspace.resolve("02.mkv"), secondSource, 1500, SearchLanguage.JAPANESE,
        )
        Files.delete(firstSource)

        val reopened = LibraryRepository(directory)
        assertEquals(listOf(first, second), reopened.list())
        assertEquals(listOf(Cue(1, 1100, 9000, "パンを食べた。")), reopened.load(first.id)?.cues)
        assertEquals(listOf(Cue(1, 4100, 9000, "おいしいパン。")), reopened.load(second.id)?.cues)
        val playable = reopened.playbackSubtitles(first.id)
        assertContentEquals(firstSnapshot, Files.readAllBytes(playable))
        assertEquals(playable, reopened.playbackSubtitles(first.id))
    }

    @Test
    fun `resaving the same pair updates its snapshot atomically and retains the entry ID`() {
        val workspace = temporaryFolder.root.toPath()
        val repository = LibraryRepository(workspace.resolve("library"))
        val video = workspace.resolve("video.mkv")
        val subtitles = writeTrack(workspace.resolve("video.srt"), "Old.")
        val original = repository.save("Story", "Episode", video, subtitles, 100, SearchLanguage.ENGLISH)
        val oldPlayable = repository.playbackSubtitles(original.id, original.revision)

        Files.writeString(subtitles, "Invalid subtitle contents")
        assertFailsWith<SrtParseException> {
            repository.save("Story", "New title", video, subtitles, 200, SearchLanguage.ENGLISH)
        }
        assertEquals(listOf(original), repository.list())
        assertEquals("Old.", repository.load(original.id)?.cues?.single()?.text)

        writeTrack(subtitles, "New.")
        val updated = repository.save("Story", "New title", video, subtitles, 200, SearchLanguage.ENGLISH)
        assertEquals(original.id, updated.id)
        assertNotEquals(original.revision, updated.revision)
        assertEquals("New.", repository.load(updated.id)?.cues?.single()?.text)
        assertNotEquals(oldPlayable, repository.playbackSubtitles(updated.id, updated.revision))
        assertFailsWith<IOException> { repository.playbackSubtitles(original.id, original.revision) }
    }

    @Test
    fun `editing saved metadata and relinking a moved video reuse imported subtitles`() {
        val workspace = temporaryFolder.root.toPath()
        val repository = LibraryRepository(workspace.resolve("library"))
        val subtitles = writeTrack(workspace.resolve("episode.srt"), "パン")
        val video = workspace.resolve("episode.mkv")
        val original = repository.save("Story", "Episode", video, subtitles, 0, SearchLanguage.JAPANESE)
        val replacement = workspace.resolve("another-folder").resolve("episode.mkv")
        val relinked = repository.relinkVideo(original.id, replacement)
        assertEquals(replacement, relinked?.videoPath)
        assertEquals(original.subtitlePath, relinked?.subtitlePath)
        Files.delete(subtitles)

        val updated = repository.save(
            "New story", "Episode", replacement, subtitles, 775, SearchLanguage.JAPANESE, entryId = original.id,
        )
        assertEquals(original.id, updated.id)
        assertEquals(775L, updated.offsetMs)
        assertEquals("パン", repository.load(updated.id)?.cues?.single()?.text)
    }

    @Test
    fun `named groups survive reopening a legacy database and replace membership atomically`() {
        val workspace = temporaryFolder.root.toPath()
        val directory = workspace.resolve("library")
        val originalRepository = LibraryRepository(directory)
        val track = originalRepository.save(
            "First work", "Episode 1", workspace.resolve("first.mkv"),
            writeTrack(workspace.resolve("first.srt"), "パン"), 100, SearchLanguage.JAPANESE,
        )
        DriverManager.getConnection("jdbc:sqlite:${directory.resolve("library.sqlite")}").use { connection ->
            connection.createStatement().use {
                it.executeUpdate("DROP TABLE library_group_work")
                it.executeUpdate("DROP TABLE library_group")
            }
        }

        val repository = LibraryRepository(directory)
        assertEquals(listOf(track), repository.list())
        assertEquals(emptyList(), repository.listGroups())
        val favorites = repository.saveGroup(" Избранное ", setOf(track.workTitle, "Second work"))
        val studies = repository.saveGroup("Учёба", setOf("Second work"))
        assertFailsWith<IOException> {
            repository.saveGroup("избранное", setOf("Another work"))
        }
        assertFailsWith<IOException> {
            repository.saveGroup("учёба", setOf("Another work"), favorites.id)
        }
        assertEquals(setOf(favorites, studies), repository.listGroups().toSet())

        val edited = repository.saveGroup("Японские фильмы", setOf("Second work"), favorites.id)
        assertEquals(favorites.id, edited.id)
        val reopened = LibraryRepository(directory)
        assertEquals(setOf(edited, studies), reopened.listGroups().toSet())
        assertEquals(listOf(track), reopened.list())
    }

    @Test
    fun `moving an entry between works preserves its files and keeps group membership tied to the work`() {
        val workspace = temporaryFolder.root.toPath()
        val repository = LibraryRepository(workspace.resolve("library"))
        val subtitles = writeTrack(workspace.resolve("first.srt"), "パン")
        val original = repository.save(
            "Old work", "Episode 1", workspace.resolve("first.mkv"), subtitles, -250, SearchLanguage.JAPANESE,
        )
        val group = repository.saveGroup("Избранное", setOf(original.workTitle))
        val originalSnapshot = Files.readAllBytes(subtitles)
        Files.delete(subtitles)

        val edited = repository.editTitles(original.id, original.revision, " New work ", " Episode 2 ")
        assertEquals(original.copy(workTitle = "New work", title = "Episode 2", revision = original.revision + 1), edited)
        assertNull(repository.editTitles(original.id, original.revision, "Outdated work", "Outdated title"))
        assertEquals("パン", repository.load(original.id)?.cues?.single()?.text)
        assertContentEquals(originalSnapshot, Files.readAllBytes(repository.playbackSubtitles(original.id)))
        assertEquals(listOf(group), repository.listGroups())

        val nextEpisode = repository.save(
            "Old work", "Episode 3", workspace.resolve("third.mkv"),
            writeTrack(workspace.resolve("third.srt"), "パン"), 0, SearchLanguage.JAPANESE,
        )
        assertEquals(listOf(nextEpisode), repository.list().filter { it.workTitle in group.works })
    }

    private fun writeTrack(path: Path, text: String, start: String = "00:00:01,100"): Path =
        Files.writeString(path, "\uFEFF1\r\n$start --> 00:00:09,000\r\n$text\r\n")
}
