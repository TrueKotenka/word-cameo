package study.subtitles

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.json.Json
import javax.json.JsonArray
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DictionaryRepositoryTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `selected dictionary and upgrades persist across repository instances`() {
        val workspace = temporaryFolder.root.toPath()
        val directory = workspace.resolve("data")
        val initial = DictionaryRepository(directory)
        assertEquals(listOf(DictionarySource.BuiltIn), initial.list())
        assertEquals(DictionarySource.BuiltIn.id, initial.activeId())
        val indexUrl = "https://example.com/dictionary/index.json"
        val first = initial.importYomitan(
            archive(workspace.resolve("first.zip"), "Dictionary [old]", "1", listOf(term("パン", "", "хлеб")), indexUrl),
        )
        val reopened = DictionaryRepository(directory)
        assertEquals(listOf(DictionarySource.BuiltIn, first), reopened.list())
        assertEquals(first.id, reopened.activeId())
        reopened.select(DictionarySource.BuiltIn.id)
        assertEquals(DictionarySource.BuiltIn.id, DictionaryRepository(directory).activeId())

        val updatedTerms = List(500) { term("石", "いし", "stone") } + listOf(term("パン", "", "булка"))
        val updated = reopened.importYomitan(archive(
            workspace.resolve("new.zip"), "Dictionary [new]", "2", updatedTerms, indexUrl,
        ))
        assertEquals(first.id, updated.id)
        assertEquals("2", updated.revision)
        assertEquals(listOf(DictionarySource.BuiltIn, updated), initial.list())
        assertEquals(updated.id, initial.activeId())
        assertEquals(listOf("булка"), initial.lookup(updated, word("パン")).single().meanings.single().glosses)
        assertFailsWith<IOException> { reopened.select("unknown") }
        assertEquals(updated.id, initial.activeId())
    }

    @Test
    fun `lookup folds kana and orders exact spelling and the preferred reading first`() {
        val workspace = temporaryFolder.root.toPath()
        val repository = DictionaryRepository(workspace.resolve("data"))
        val source = repository.importYomitan(archive(
            workspace.resolve("words.zip"),
            "Dictionary",
            "1",
            listOf(
                term("ぱん", "", "another spelling"),
                term("パン", "", "meaning, with commas", "first line\nsecond line"),
                term("生物", "なまもの", "perishable food"),
                term("生物", "せいぶつ", "living organism"),
                term("珈琲", "コーヒー", "coffee"),
            ),
        ))
        val bread = repository.lookup(source, word("パン", surface = "ﾊﾟﾝ", reading = "ぱん"))
        assertEquals(listOf("パン", "ぱん"), bread.map { it.headword })
        assertEquals(listOf(
            DictionaryMeaning("", listOf("meaning, with commas", "first line\nsecond line")),
        ), bread.first().meanings)
        assertEquals(setOf("パン", "ぱん"), repository.lookup(source, word("ﾊﾟﾝ")).map { it.headword }.toSet())
        val heteronyms = repository.lookup(source, word("生物", reading = "セイブツ"))
        assertEquals(listOf("せいぶつ", "なまもの"), heteronyms.map { it.reading })
        assertEquals("珈琲", repository.lookup(source, word("こーひー")).single().headword)
    }

    @Test
    fun `cancelled reimport rolls back written batches and leaves the prior selection`() {
        val workspace = temporaryFolder.root.toPath()
        val directory = workspace.resolve("data")
        val repository = DictionaryRepository(directory)
        val original = repository.importYomitan(archive(
            workspace.resolve("original.zip"), "Dictionary", "1", listOf(term("パン", "", "original")),
        ))
        val update = archive(
            workspace.resolve("update.zip"), "Dictionary", "2", List(501) { term("牛乳", "ぎゅうにゅう", "new") },
        )
        var checked = 0
        assertFailsWith<CancellationException> {
            repository.importYomitan(update) {
                if (++checked == 502) throw CancellationException()
            }
        }
        val reopened = DictionaryRepository(directory)
        assertEquals(original.id, reopened.activeId())
        assertEquals(listOf(DictionarySource.BuiltIn, original), reopened.list())
        assertEquals(listOf("original"), reopened.lookup(original, word("パン")).single().meanings.single().glosses)
        assertTrue(reopened.lookup(original, word("牛乳", reading = "ぎゅうにゅう")).isEmpty())
    }

    private fun word(lemma: String, surface: String = lemma, reading: String = lemma) =
        JapaneseDictionaryWord(surface, lemma, reading, MatchSpan(0, surface.length))

    private fun term(headword: String, reading: String, vararg definitions: String): JsonArray {
        val glossary = Json.createArrayBuilder().also { builder -> definitions.forEach { builder.add(it) } }.build()
        return Json.createArrayBuilder().add(headword).add(reading).add("").add("")
            .add(0).add(glossary).add(1).add("").build()
    }

    private fun archive(path: Path, title: String, revision: String, terms: List<JsonArray>, indexUrl: String? = null): Path {
        val metadata = Json.createObjectBuilder().add("title", title).add("format", 3).add("revision", revision)
        if (indexUrl != null) metadata.add("indexUrl", indexUrl)
        val bank = Json.createArrayBuilder().also { builder -> terms.forEach { builder.add(it) } }.build()
        ZipOutputStream(Files.newOutputStream(path)).use {
            it.putNextEntry(ZipEntry("index.json"))
            it.write(metadata.build().toString().toByteArray(Charsets.UTF_8))
            it.closeEntry()
            it.putNextEntry(ZipEntry("term_bank_1.json"))
            it.write(bank.toString().toByteArray(Charsets.UTF_8))
            it.closeEntry()
        }
        return path
    }
}
